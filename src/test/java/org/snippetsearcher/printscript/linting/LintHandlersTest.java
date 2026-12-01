package org.snippetsearcher.printscript.linting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.events.EventMessage;
import org.snippetsearcher.printscript.events.MessageDispatcher;
import org.snippetsearcher.printscript.events.UnprocessableMessageException;
import org.snippetsearcher.printscript.language.LanguageEngine;
import org.snippetsearcher.printscript.language.RuleSpec;
import org.snippetsearcher.printscript.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.language.Violation;
import org.snippetsearcher.printscript.rules.Rule;
import org.snippetsearcher.printscript.rules.RuleKind;
import org.snippetsearcher.printscript.rules.RulesService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code snippet-saved} and {@code snippet-needs-lint} through the dispatcher, as the consumer
 * hands them over, with a double of the engine and the real rules of each owner. The result is read
 * from the outbox (the relay is off in tests).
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

  /** Each test has its own owner and snippet: the in-memory database is shared by the run. */
  private final String owner = "auth0|" + UUID.randomUUID();

  private final String snippetId = UUID.randomUUID().toString();

  @BeforeEach
  void engineKnowsOneLintRule() {
    when(engine.lintRuleSpecs()).thenReturn(List.of(RuleSpec.flag(RULE)));
    when(engine.defaultLintRules()).thenReturn(Map.of());
    when(engine.lint(anyString(), anyString(), anyMap())).thenReturn(List.of());
  }

  @Test
  void snippetSavedAnswersWithItsLintRevision() {
    when(engine.lint(eq("println(1 + 1);"), eq("1.1"), anyMap()))
        .thenReturn(List.of(new Violation(RULE, "No expressions in println", 1, 9)));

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
    when(engine.lint(eq("let x: number = ;"), anyString(), anyMap()))
        .thenReturn(List.of(new Violation(LanguageEngine.SYNTAX_ERROR, "Unexpected ';'", 1, 17)));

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

    verify(engine).lint("println(1);", "1.1", Map.of(RULE, true));
  }

  @Test
  void anOwnerWithoutSavedRulesGetsTheEngineDefaults() {
    dispatch("snippet-saved", saved("println(1);", 1, 1));

    verify(engine).lint("println(1);", "1.1", Map.of());
  }

  @Test
  void anUnknownVersionIsNotRetried() {
    when(engine.lint(anyString(), eq("9.9"), any()))
        .thenThrow(new UnsupportedVersionException("Unknown version 9.9"));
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

  private void dispatch(String type, String payload) {
    dispatcher.dispatch(
        new EventMessage(UUID.randomUUID().toString(), type, "corr-" + snippetId, payload));
  }

  private JsonNode lintFinished() {
    List<Map<String, Object>> published = outbox();
    assertThat(published).hasSize(1);
    assertThat(published.get(0).get("type")).isEqualTo(LintFinished.TYPE);
    return json.readTree((String) published.get(0).get("payload"));
  }

  private List<Map<String, Object>> outbox() {
    return jdbc.queryForList(
        "SELECT type, payload FROM outbox_message WHERE payload LIKE ?", "%" + snippetId + "%");
  }

  private String saved(String content, long lintRevision, long formatRevision) {
    return json.writeValueAsString(
        Map.of(
            "snippetId", snippetId,
            "ownerId", owner,
            "language", "printscript",
            "version", "1.1",
            "content", content,
            "lintRevision", lintRevision,
            "formatRevision", formatRevision));
  }

  private String needsLint(String content, String version, Long revision) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("snippetId", snippetId);
    payload.put("ownerId", owner);
    payload.put("language", "printscript");
    payload.put("version", version);
    payload.put("content", content);
    if (revision != null) {
      payload.put("revision", revision);
    }
    return json.writeValueAsString(payload);
  }
}
