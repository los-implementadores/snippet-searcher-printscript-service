package org.snippetsearcher.printscript.feature.formatting.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.InvalidSnippetException;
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

/**
 * {@code snippet-saved} and {@code snippet-needs-format} through the dispatcher, as the consumer
 * hands them over, with doubles of the engine and of the asset service ({@link SourceStore}) and
 * the real rules of each owner. The result is read from the outbox (the relay is off in tests).
 * Linting also handles {@code snippet-saved}; its {@code lint-finished} is not looked at here.
 */
@SpringBootTest
@ActiveProfiles("test")
class FormatHandlersTest {

  private static final String RULE = "spaceAroundEquals";

  @Autowired private MessageDispatcher dispatcher;
  @Autowired private RulesService rules;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;

  @MockitoBean private LanguageEngine engine;
  @MockitoBean private SourceStore sources;

  /** Each test has its own owner and snippet: the in-memory database is shared by the run. */
  private final String owner = "auth0|" + UUID.randomUUID();

  private final String snippetId = UUID.randomUUID().toString();
  private final ContentKey contentKey = new ContentKey("snippets", snippetId);
  private final ContentKey formattedKey = new ContentKey("snippets", snippetId + ".formatted.3");

  /** What the asset service double holds: the original code, and what was written. */
  private final Map<ContentKey, String> bucket = new ConcurrentHashMap<>();

  /** The temporary files handed to the asset service, to check they are gone afterwards. */
  private final List<Path> uploaded = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setUp() {
    when(engine.formatRuleSpecs()).thenReturn(List.of(RuleSpec.flag(RULE)));
    when(engine.defaultFormatRules()).thenReturn(Map.of());
    when(engine.lintRuleSpecs()).thenReturn(List.of());
    when(engine.defaultLintRules()).thenReturn(Map.of());
    // The formatter of the double upper-cases the code
    doAnswer(
            invocation -> {
              Writer target = invocation.getArgument(3);
              target.write(readAll(invocation.getArgument(0)).toUpperCase(Locale.ROOT));
              return null;
            })
        .when(engine)
        .format(any(Reader.class), anyString(), anyMap(), any(Writer.class));
    when(sources.open(any()))
        .thenAnswer(
            invocation -> {
              ContentKey key = invocation.getArgument(0);
              String code = bucket.get(key);
              if (code == null) {
                throw new SourceNotFoundException(key);
              }
              return new StringReader(code);
            });
    doAnswer(
            invocation -> {
              Path file = invocation.getArgument(1);
              uploaded.add(file);
              bucket.put(invocation.getArgument(0), Files.readString(file));
              return null;
            })
        .when(sources)
        .write(any(), any());
    bucket.put(contentKey, "let x:number=1;");
  }

  @Test
  void snippetSavedWritesTheFormattedCodeAndAnswersWithItsFormatRevision() {
    dispatch("snippet-saved", saved(7, 3));

    assertThat(bucket).containsEntry(formattedKey, "LET X:NUMBER=1;");
    JsonNode result = formatFinished();
    assertThat(result.get("snippetId").asString()).isEqualTo(snippetId);
    assertThat(result.get("revision").asLong()).isEqualTo(3);
    assertThat(result.get("formattedKey").get("container").asString()).isEqualTo("snippets");
    assertThat(result.get("formattedKey").get("key").asString())
        .isEqualTo(snippetId + ".formatted.3");
    assertThat(result.has("content")).isFalse();
  }

  @Test
  void snippetNeedsFormatAnswersWithItsRevision() {
    dispatch("snippet-needs-format", needsFormat(contentKey, formattedKey, null, "1.1", 12L));

    assertThat(formatFinished().get("revision").asLong()).isEqualTo(12);
    assertThat(bucket).containsEntry(formattedKey, "LET X:NUMBER=1;");
  }

  @Test
  void formatsWithTheRulesOfTheOwner() {
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(RULE, null, true, null)));

    dispatch("snippet-needs-format", needsFormat(contentKey, formattedKey, null, "1.1", 2L));

    verify(engine).format(any(Reader.class), eq("1.1"), eq(Map.of(RULE, true)), any(Writer.class));
  }

  @Test
  void anOwnerWithoutSavedRulesGetsTheEngineDefaults() {
    dispatch("snippet-needs-format", needsFormat(contentKey, formattedKey, null, "1.1", 2L));

    verify(engine).format(any(Reader.class), eq("1.1"), eq(Map.of()), any(Writer.class));
  }

  @Test
  void theTemporaryFileIsDeletedAfterTheUpload() {
    dispatch("snippet-needs-format", needsFormat(contentKey, formattedKey, null, "1.1", 2L));

    assertThat(uploaded).hasSize(1);
    assertThat(uploaded.get(0)).doesNotExist();
  }

  @Test
  void aContentFieldThatStillArrivesIsIgnored() {
    dispatch(
        "snippet-needs-format", needsFormat(contentKey, formattedKey, "println(1);", "1.1", 5L));

    assertThat(bucket).containsEntry(formattedKey, "LET X:NUMBER=1;");
    JsonNode result = formatFinished();
    assertThat(result.get("formattedKey").get("key").asString())
        .isEqualTo(snippetId + ".formatted.3");
    assertThat(result.has("content")).isFalse();
  }

  /** What is not a result: skipped, retried or sent to the dead letter stream. */
  @Nested
  class Failures {

    @Test
    void aSnippetThatDoesNotParseIsNotFormattedNorRetried() {
      doThrow(new InvalidSnippetException(new Violation(LanguageEngine.SYNTAX_ERROR, "Bad", 1, 6)))
          .when(engine)
          .format(any(Reader.class), anyString(), anyMap(), any(Writer.class));
      String messageId = UUID.randomUUID().toString();

      dispatch(
          messageId,
          "snippet-needs-format",
          needsFormat(contentKey, formattedKey, null, "1.1", 2L));

      assertThat(formatFinishedEvents()).isEmpty();
      verify(sources, never()).write(any(), any());
      assertThat(processed(messageId)).isTrue();
    }

    @Test
    void aDeletedSnippetIsSkippedWithoutRetries() {
      bucket.clear();
      String messageId = UUID.randomUUID().toString();

      dispatch(
          messageId,
          "snippet-needs-format",
          needsFormat(contentKey, formattedKey, null, "1.1", 2L));

      assertThat(formatFinishedEvents()).isEmpty();
      verify(sources, never()).write(any(), any());
      assertThat(processed(messageId)).isTrue();
    }

    @Test
    void aWriteThatFailsIsRetriedAndRollsBackTheLintToo() {
      doThrow(new SourceUnavailableException("Asset service answered 503"))
          .when(sources)
          .write(any(), any());
      String messageId = UUID.randomUUID().toString();
      String payload = saved(4, 4);

      assertThatThrownBy(() -> dispatch(messageId, "snippet-saved", payload))
          .isInstanceOf(SourceUnavailableException.class)
          .isNotInstanceOf(UnprocessableMessageException.class);
      assertThat(outbox()).isEmpty();
      assertThat(processed(messageId)).isFalse();
    }

    @Test
    void aReadThatFailsIsRetried() {
      when(sources.open(contentKey))
          .thenThrow(new SourceUnavailableException("Asset service answered 503"));
      String payload = needsFormat(contentKey, formattedKey, null, "1.1", 2L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(SourceUnavailableException.class);
      assertThat(outbox()).isEmpty();
      verify(sources, never()).write(any(), any());
    }

    @Test
    void aReadThatFailsHalfwayIsRetried() {
      doThrow(new UncheckedIOException(new IOException("Read timed out")))
          .when(engine)
          .format(any(Reader.class), anyString(), anyMap(), any(Writer.class));
      String payload = needsFormat(contentKey, formattedKey, null, "1.1", 2L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UncheckedIOException.class);
      assertThat(outbox()).isEmpty();
      verify(sources, never()).write(any(), any());
    }

    @Test
    void anUnknownVersionIsNotRetried() {
      doThrow(new UnsupportedVersionException("Unknown version 9.9"))
          .when(engine)
          .format(any(Reader.class), eq("9.9"), anyMap(), any(Writer.class));
      String payload = needsFormat(contentKey, formattedKey, null, "9.9", 1L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UnprocessableMessageException.class);
      assertThat(outbox()).isEmpty();
    }

    @Test
    void aPayloadWithoutRevisionIsUnprocessable() {
      String payload = needsFormat(contentKey, formattedKey, null, "1.1", null);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("revision");
    }

    @Test
    void aSnippetNeedsFormatWithoutContentKeyIsUnprocessable() {
      String payload = needsFormat(null, formattedKey, "println(1);", "1.1", 1L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("contentKey");
      assertThat(outbox()).isEmpty();
      verify(sources, never()).open(any());
    }

    @Test
    void aSnippetNeedsFormatWithoutFormattedKeyIsUnprocessable() {
      String payload = needsFormat(contentKey, null, null, "1.1", 1L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("formattedKey");
      assertThat(outbox()).isEmpty();
      verify(sources, never()).open(any());
    }

    @Test
    void aSnippetSavedWithoutFormattedKeyIsUnprocessableForLintToo() {
      Map<String, Object> saved = new HashMap<>(json.readValue(saved(4, 4), Map.class));
      saved.remove("formattedKey");
      String payload = json.writeValueAsString(saved);

      assertThatThrownBy(() -> dispatch("snippet-saved", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("formattedKey");
      assertThat(outbox()).isEmpty();
    }

    @Test
    void aFormattedKeyWithoutKeyIsUnprocessable() {
      String payload = needsFormat(contentKey, new ContentKey("snippets", ""), null, "1.1", 1L);

      assertThatThrownBy(() -> dispatch("snippet-needs-format", payload))
          .isInstanceOf(UnprocessableMessageException.class)
          .hasMessageContaining("formattedKey.key");
    }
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

  private JsonNode formatFinished() {
    List<Map<String, Object>> published = formatFinishedEvents();
    assertThat(published).hasSize(1);
    return json.readTree((String) published.get(0).get("payload"));
  }

  private List<Map<String, Object>> formatFinishedEvents() {
    return outbox().stream().filter(row -> FormatFinished.TYPE.equals(row.get("type"))).toList();
  }

  private List<Map<String, Object>> outbox() {
    return jdbc.queryForList(
        "SELECT type, payload FROM outbox_message WHERE payload LIKE ?", "%" + snippetId + "%");
  }

  private String saved(long lintRevision, long formatRevision) {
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
            key(contentKey),
            "formattedKey",
            key(formattedKey),
            "lintRevision",
            lintRevision,
            "formatRevision",
            formatRevision));
  }

  private String needsFormat(
      ContentKey content, ContentKey formatted, String code, String version, Long revision) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("snippetId", snippetId);
    payload.put("ownerId", owner);
    payload.put("language", "printscript");
    payload.put("version", version);
    if (content != null) {
      payload.put("contentKey", key(content));
    }
    if (formatted != null) {
      payload.put("formattedKey", key(formatted));
    }
    if (code != null) {
      payload.put("content", code);
    }
    if (revision != null) {
      payload.put("revision", revision);
    }
    return json.writeValueAsString(payload);
  }

  private static Map<String, String> key(ContentKey key) {
    return Map.of("container", key.container(), "key", key.key());
  }
}
