package org.snippetsearcher.printscript.feature.linting.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.RuleSpec;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.language.Violation;
import org.snippetsearcher.printscript.core.rules.Rule;
import org.snippetsearcher.printscript.core.rules.RuleKind;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.core.storage.SourceUnavailableException;
import org.snippetsearcher.printscript.messaging.EventMessage;
import org.snippetsearcher.printscript.messaging.MessageDispatcher;
import org.snippetsearcher.printscript.messaging.UnprocessableMessageException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code snippet-saved} and {@code snippet-needs-lint} through the dispatcher, as the consumer
 * hands them over, with doubles of the engine and of the asset service ({@link SourceStore}) and
 * the real rules of each owner. The result is read from the outbox (the relay is off in tests).
 */
@SpringBootTest
@ActiveProfiles("test")
class LintHandlersTest {

  private static final String RULE = "noPrintlnExpressions";

  @Autowired private MessageDispatcher dispatcher;
  @Autowired private RulesService rules;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;

  @MockitoBean private LanguageEngine engine;
  @MockitoBean private SourceStore sources;

  /** The code the engine was given, read from its reader. */
  private final List<String> linted = new ArrayList<>();

  /** Each test has its own owner and snippet: the in-memory database is shared by the run. */
  private final String owner = "auth0|" + UUID.randomUUID();

  private final String snippetId = UUID.randomUUID().toString();

  /** Where snippets says the code is; {@link #bucket} puts code there. */
  private final ContentKey key = new ContentKey("snippets", snippetId);

  @BeforeEach
  void engineKnowsOneLintRule() {
    when(engine.lintRuleSpecs()).thenReturn(List.of(RuleSpec.flag(RULE)));
    when(engine.defaultLintRules()).thenReturn(Map.of());
    lints(code -> List.of());
  }

  @Test
  void snippetSavedAnswersWithItsLintRevision() {
    lints(
        code ->
            code.equals("println(1 + 1);")
                ? List.of(new Violation(RULE, "No expressions in println", 1, 9))
                : List.of());

    dispatch("snippet-saved", saved("println(1 + 1);", 7, 3));

    JsonNode result = lintFinished();
    assertThat(result.get("snippetId").asString()).isEqualTo(snippetId);
    assertThat(result.get("revision").asLong()).isEqualTo(7);
    JsonNode violation = result.get("violations").get(0);
    assertThat(violation.get("rule").asString()).isEqualTo(RULE);
    assertThat(violation.get("message").asString()).isEqualTo("No expressions in println");
    assertThat(violation.get("line").asInt()).isEqualTo(1);
    assertThat(violation.get("column").asInt()).isEqualTo(9);
  }

  @Test
  void snippetNeedsLintAnswersWithItsRevision() {
    dispatch("snippet-needs-lint", needsLint("println(1);", "1.1", 12L));

    JsonNode result = lintFinished();
    assertThat(result.get("revision").asLong()).isEqualTo(12);
    assertThat(result.get("violations")).isEmpty();
  }

  @Test
  void aSnippetThatDoesNotParseFinishesWithTheSyntaxError() {
    lints(code -> List.of(new Violation(LanguageEngine.SYNTAX_ERROR, "Unexpected ';'", 1, 17)));

    dispatch("snippet-saved", saved("let x: number = ;", 1, 1));

    JsonNode violations = lintFinished().get("violations");
    assertThat(violations).hasSize(1);
    assertThat(violations.get(0).get("rule").asString()).isEqualTo(LanguageEngine.SYNTAX_ERROR);
    assertThat(violations.get(0).get("line").asInt()).isEqualTo(1);
  }

  @Test
  void lintsWithTheRulesOfTheOwner() {
    rules.replace(owner, RuleKind.LINT, List.of(new Rule(RULE, null, true, null)));

    dispatch("snippet-needs-lint", needsLint("println(1);", "1.1", 2L));

    verify(engine).lint(any(Reader.class), eq("1.1"), eq(Map.of(RULE, true)));
    assertThat(linted).containsExactly("println(1);");
  }

  @Test
  void anOwnerWithoutSavedRulesGetsTheEngineDefaults() {
    dispatch("snippet-saved", saved("println(1);", 1, 1));

    verify(engine).lint(any(Reader.class), eq("1.1"), eq(Map.of()));
  }

  @Test
  void anUnknownVersionIsNotRetried() {
    doThrow(new UnsupportedVersionException("Unknown version 9.9"))
        .when(engine)
        .lint(any(Reader.class), eq("9.9"), any());
    String payload = needsLint("println(1);", "9.9", 1L);

    assertThatThrownBy(() -> dispatch("snippet-needs-lint", payload))
        .isInstanceOf(UnprocessableMessageException.class);
    assertThat(outbox()).isEmpty();
  }

  @Test
  void aPayloadWithoutRevisionIsUnprocessable() {
    String payload = needsLint("println(1);", "1.1", null);

    assertThatThrownBy(() -> dispatch("snippet-needs-lint", payload))
        .isInstanceOf(UnprocessableMessageException.class)
        .hasMessageContaining("revision");
    assertThat(outbox()).isEmpty();
  }

  /** Claim check (#27, #32): the code always comes by key from the asset service. */
  @Nested
  class ClaimCheck {

    @Test
    void withAContentKeyTheCodeIsReadFromTheAssetService() {
      bucket("println(\"from the bucket\");");

      dispatch("snippet-needs-lint", needsLint(key, "1.1", 5L));

      verify(sources).open(key);
      assertThat(linted).containsExactly("println(\"from the bucket\");");
      assertThat(lintFinished().get("revision").asLong()).isEqualTo(5);
    }

    @Test
    void aContentFieldThatStillArrivesIsIgnored() {
      bucket("println(2);");

      dispatch(
          "snippet-needs-lint", withField(needsLint(key, "1.1", 5L), "content", "println(1);"));

      assertThat(linted).containsExactly("println(2);");
    }

    @Test
    void unknownFieldsDoNotBreakTheDeserialization() {
      dispatch("snippet-saved", withField(saved("println(1);", 3, 1), "someNewField", "x"));

      assertThat(lintFinished().get("revision").asLong()).isEqualTo(3);
    }

    @Test
    void aSnippetNeedsLintWithoutContentKeyIsUnprocessable() {
      String payload = withField(needsLint((ContentKey) null, "1.1", 5L), "content", "println(1);");

      assertThatThrownBy(() -> dispatch("snippet-needs-lint", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("contentKey");
      verify(sources, never()).open(any());
      assertThat(outbox()).isEmpty();
    }

    @Test
    void aSnippetSavedWithoutContentKeyIsUnprocessable() {
      String payload = withField(saved("println(1);", 3, 1), "contentKey", null);

      assertThatThrownBy(() -> dispatch("snippet-saved", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("contentKey");
      assertThat(outbox()).isEmpty();
    }

    @Test
    void aDeletedSnippetIsSkippedWithoutRetries() {
      when(sources.open(key)).thenThrow(new SourceNotFoundException(key));
      String messageId = UUID.randomUUID().toString();

      dispatch(messageId, "snippet-needs-lint", needsLint(key, "1.1", 5L));

      assertThat(outbox()).isEmpty();
      assertThat(processed(messageId)).isTrue();
    }

    @Test
    void anAssetServiceThatFailsIsRetried() {
      when(sources.open(key))
          .thenThrow(new SourceUnavailableException("Asset service answered 503"));
      String messageId = UUID.randomUUID().toString();
      String payload = needsLint(key, "1.1", 5L);

      assertThatThrownBy(() -> dispatch(messageId, "snippet-needs-lint", payload))
          .isInstanceOf(SourceUnavailableException.class)
          .isNotInstanceOf(UnprocessableMessageException.class);
      assertThat(outbox()).isEmpty();
      assertThat(processed(messageId)).isFalse();
    }

    @Test
    void aReadThatFailsHalfwayIsRetried() {
      bucket("println(1);");
      doThrow(new UncheckedIOException(new IOException("Read timed out")))
          .when(engine)
          .lint(any(Reader.class), anyString(), anyMap());
      String payload = needsLint(key, "1.1", 5L);

      assertThatThrownBy(() -> dispatch("snippet-needs-lint", payload))
          .isInstanceOf(UncheckedIOException.class);
      assertThat(outbox()).isEmpty();
    }

    @Test
    void aContentKeyWithoutKeyIsUnprocessable() {
      String payload = needsLint(new ContentKey("snippets", ""), "1.1", 5L);

      assertThatThrownBy(() -> dispatch("snippet-needs-lint", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("contentKey.key");
    }
  }

  /** The engine reads the whole reader, keeps the code and answers with {@code violations}. */
  private void lints(Function<String, List<Violation>> violations) {
    when(engine.lint(any(Reader.class), anyString(), anyMap()))
        .thenAnswer(
            invocation -> {
              String code = readAll(invocation.getArgument(0));
              linted.add(code);
              return violations.apply(code);
            });
  }

  private static String readAll(Reader reader) throws IOException {
    StringBuilder code = new StringBuilder();
    char[] buffer = new char[64];
    for (int read = reader.read(buffer); read >= 0; read = reader.read(buffer)) {
      code.append(buffer, 0, read);
    }
    return code.toString();
  }

  private boolean processed(String messageId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?",
            Integer.class,
            messageId);
    return count != null && count > 0;
  }

  private void dispatch(String type, String payload) {
    dispatch(UUID.randomUUID().toString(), type, payload);
  }

  private void dispatch(String messageId, String type, String payload) {
    dispatcher.dispatch(new EventMessage(messageId, type, "corr-" + snippetId, payload));
  }

  /** Formatting also answers {@code snippet-saved}; only the {@code lint-finished} is read here. */
  private JsonNode lintFinished() {
    List<Map<String, Object>> published =
        outbox().stream().filter(row -> LintFinished.TYPE.equals(row.get("type"))).toList();
    assertThat(published).hasSize(1);
    return json.readTree((String) published.get(0).get("payload"));
  }

  private List<Map<String, Object>> outbox() {
    return jdbc.queryForList(
        "SELECT type, payload FROM outbox_message WHERE payload LIKE ?", "%" + snippetId + "%");
  }

  /** The asset service has {@code code} under {@link #key}, as many times as it is read. */
  private void bucket(String code) {
    when(sources.open(key)).thenAnswer(invocation -> new StringReader(code));
  }

  /** {@code snippet-saved} as snippets sends it, with {@code code} in the bucket. */
  private String saved(String code, long lintRevision, long formatRevision) {
    bucket(code);
    return json.writeValueAsString(
        Map.of(
            "snippetId",
            snippetId,
            "ownerId",
            owner,
            "language",
            "printscript",
            "version",
            "1.1",
            "contentKey",
            Map.of("container", "snippets", "key", snippetId),
            "formattedKey",
            Map.of("container", "snippets", "key", snippetId + ".formatted." + formatRevision),
            "lintRevision",
            lintRevision,
            "formatRevision",
            formatRevision));
  }

  /** {@code snippet-needs-lint} as snippets sends it, with {@code code} in the bucket. */
  private String needsLint(String code, String version, Long revision) {
    bucket(code);
    return needsLint(key, version, revision);
  }

  private String needsLint(ContentKey contentKey, String version, Long revision) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("snippetId", snippetId);
    payload.put("ownerId", owner);
    payload.put("language", "printscript");
    payload.put("version", version);
    if (contentKey != null) {
      payload.put(
          "contentKey", Map.of("container", contentKey.container(), "key", contentKey.key()));
    }
    if (revision != null) {
      payload.put("revision", revision);
    }
    return json.writeValueAsString(payload);
  }

  /** {@code payload} with {@code field} set to {@code value}, or removed if it is {@code null}. */
  private String withField(String payload, String field, String value) {
    ObjectNode node = (ObjectNode) json.readTree(payload);
    if (value == null) {
      node.remove(field);
    } else {
      node.put(field, value);
    }
    return json.writeValueAsString(node);
  }
}
