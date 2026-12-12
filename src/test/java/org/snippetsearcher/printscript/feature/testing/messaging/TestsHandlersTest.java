package org.snippetsearcher.printscript.feature.testing.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.ExecutionResult;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.language.Violation;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.core.storage.SourceUnavailableException;
import org.snippetsearcher.printscript.feature.testing.SnippetTests;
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
 * {@code snippet-needs-tests} through the dispatcher (US 16), with doubles of the engine and of the
 * asset service ({@link SourceStore}). The result is read from the outbox (the relay is off in
 * tests).
 */
@SpringBootTest
@ActiveProfiles("test")
class TestsHandlersTest {

  private static final String CODE = "println(readInput(\"name\"));";

  @Autowired private MessageDispatcher dispatcher;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;

  @MockitoBean private LanguageEngine engine;
  @MockitoBean private SourceStore sources;

  /** Each test has its own snippet: the in-memory database is shared by the run. */
  private final String snippetId = UUID.randomUUID().toString();

  private final ContentKey key = new ContentKey("snippets", snippetId);

  @BeforeEach
  void theBucketHasTheCodeAndTheSnippetEchoesItsInput() {
    when(sources.open(key)).thenAnswer(invocation -> new StringReader(CODE));
    when(engine.run(eq(CODE), eq("1.1"), anyList(), anyMap()))
        .thenAnswer(
            invocation -> {
              List<String> inputs = invocation.getArgument(2);
              return inputs.isEmpty()
                  ? new ExecutionResult(
                      List.of("name"),
                      List.of(new Violation(LanguageEngine.RUNTIME_ERROR, "No more inputs", 1, 9)))
                  : new ExecutionResult(List.of("name", inputs.getFirst()), List.of());
            });
  }

  @Test
  void runsEveryTestAndAnswersWithTheRevision() {
    dispatch(
        needsTests(
            7L,
            List.of(
                test("t1", List.of("Ana"), List.of("name", "Ana")),
                test("t2", List.of("Beto"), List.of("name", "Carla")),
                test("t3", List.of(), List.of("name")))));

    JsonNode result = testsFinished();
    assertThat(result.get("snippetId").asString()).isEqualTo(snippetId);
    assertThat(result.get("revision").asLong()).isEqualTo(7);
    JsonNode results = result.get("results");
    assertThat(results).hasSize(3);

    assertThat(results.get(0).get("testId").asString()).isEqualTo("t1");
    assertThat(results.get(0).get("result").asString()).isEqualTo("success");
    assertThat(results.get(0).has("error")).isFalse();

    assertThat(results.get(1).get("result").asString()).isEqualTo("fail");
    assertThat(results.get(1).get("outputs").get(1).asString()).isEqualTo("Beto");
    assertThat(results.get(1).get("error").asString()).contains("Carla");

    assertThat(results.get(2).get("result").asString()).isEqualTo("fail");
    assertThat(results.get(2).get("error").asString()).startsWith(LanguageEngine.RUNTIME_ERROR);
  }

  @Test
  void theCodeIsDownloadedOnceForAllTheTests() {
    dispatch(needsTests(1L, List.of(test("t1", List.of("a"), List.of()), test("t2", null, null))));

    verify(sources).open(key);
    assertThat(testsFinished().get("results")).hasSize(2);
  }

  @Test
  void aSnippetWithoutTestsPublishesNothingAndTheMessageIsConfirmed() {
    String messageId = UUID.randomUUID().toString();

    dispatch(messageId, needsTests(1L, List.of()));

    assertThat(outbox()).isEmpty();
    assertThat(processed(messageId)).isTrue();
    verify(sources, never()).open(key);
    verify(engine, never()).run(anyString(), anyString(), anyList(), anyMap());
  }

  @Test
  void aDeletedSnippetIsSkippedWithoutRetries() {
    when(sources.open(key)).thenThrow(new SourceNotFoundException(key));
    String messageId = UUID.randomUUID().toString();

    dispatch(messageId, needsTests(1L, List.of(test("t1", List.of(), List.of()))));

    assertThat(outbox()).isEmpty();
    assertThat(processed(messageId)).isTrue();
    verify(engine, never()).run(anyString(), anyString(), anyList(), anyMap());
  }

  @Test
  void anAssetServiceThatFailsIsRetried() {
    when(sources.open(key)).thenThrow(new SourceUnavailableException("Asset service answered 503"));
    String messageId = UUID.randomUUID().toString();
    String payload = needsTests(1L, List.of(test("t1", List.of(), List.of())));

    assertThatThrownBy(() -> dispatch(messageId, payload))
        .isInstanceOf(SourceUnavailableException.class);
    assertThat(outbox()).isEmpty();
    assertThat(processed(messageId)).isFalse();
  }

  @Test
  void aReadThatFailsHalfwayIsRetriedAndNothingRuns() {
    when(sources.open(key)).thenReturn(failingReader());
    String payload = needsTests(1L, List.of(test("t1", List.of(), List.of())));

    assertThatThrownBy(() -> dispatch(payload))
        .isInstanceOf(UncheckedIOException.class)
        .isNotInstanceOf(UnprocessableMessageException.class);
    assertThat(outbox()).isEmpty();
    verify(engine, never()).run(anyString(), anyString(), anyList(), anyMap());
  }

  @Test
  void anUnknownVersionIsNotRetried() {
    when(engine.run(eq(CODE), eq("9.9"), anyList(), anyMap()))
        .thenThrow(new UnsupportedVersionException("Unknown version 9.9"));
    Map<String, Object> payload = basePayload(1L, List.of(test("t1", List.of(), List.of())));
    payload.put("version", "9.9");

    assertThatThrownBy(() -> dispatch(json.writeValueAsString(payload)))
        .isInstanceOf(UnprocessableMessageException.class);
    assertThat(outbox()).isEmpty();
  }

  @Test
  void codeOverTheLimitIsNotRun() {
    when(sources.open(key))
        .thenAnswer(invocation -> new StringReader("x".repeat(SnippetTests.MAX_SOURCE_CHARS + 1)));
    String payload = needsTests(1L, List.of(test("t1", List.of(), List.of())));

    assertThatThrownBy(() -> dispatch(payload))
        .isInstanceOf(UnprocessableMessageException.class)
        .hasMessageContaining("longer than");
    verify(engine, never()).run(anyString(), anyString(), anyList(), anyMap());
  }

  @Test
  void aPayloadWithoutContentKeyIsUnprocessable() {
    Map<String, Object> payload = basePayload(1L, List.of());
    payload.remove("contentKey");

    assertThatThrownBy(() -> dispatch(json.writeValueAsString(payload)))
        .isInstanceOf(UnprocessableMessageException.class)
        .hasMessageContaining("contentKey");
  }

  @Test
  void aTestWithoutIdIsUnprocessable() {
    String payload = needsTests(1L, List.of(test("", List.of(), List.of())));

    assertThatThrownBy(() -> dispatch(payload))
        .isInstanceOf(UnprocessableMessageException.class)
        .hasMessageContaining("testId");
  }

  private static Reader failingReader() {
    return new Reader() {
      @Override
      public int read(char[] buffer, int offset, int length) throws IOException {
        throw new IOException("Read timed out");
      }

      @Override
      public void close() {
        // Nothing to release.
      }
    };
  }

  private boolean processed(String messageId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?",
            Integer.class,
            messageId);
    return count != null && count > 0;
  }

  private void dispatch(String payload) {
    dispatch(UUID.randomUUID().toString(), payload);
  }

  private void dispatch(String messageId, String payload) {
    dispatcher.dispatch(
        new EventMessage(messageId, SnippetNeedsTestsHandler.TYPE, "corr-" + snippetId, payload));
  }

  private JsonNode testsFinished() {
    List<Map<String, Object>> published =
        outbox().stream().filter(row -> TestsFinished.TYPE.equals(row.get("type"))).toList();
    assertThat(published).hasSize(1);
    return json.readTree((String) published.get(0).get("payload"));
  }

  private List<Map<String, Object>> outbox() {
    return jdbc.queryForList(
        "SELECT type, payload FROM outbox_message WHERE payload LIKE ?", "%" + snippetId + "%");
  }

  private String needsTests(Long revision, List<Map<String, Object>> tests) {
    return json.writeValueAsString(basePayload(revision, tests));
  }

  private Map<String, Object> basePayload(Long revision, List<Map<String, Object>> tests) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("snippetId", snippetId);
    payload.put("ownerId", "auth0|" + UUID.randomUUID());
    payload.put("language", "printscript");
    payload.put("version", "1.1");
    payload.put("contentKey", Map.of("container", key.container(), "key", key.key()));
    payload.put("revision", revision);
    payload.put("tests", tests);
    return payload;
  }

  private static Map<String, Object> test(
      String testId, List<String> inputs, List<String> expectedOutputs) {
    Map<String, Object> test = new HashMap<>();
    test.put("testId", testId);
    if (inputs != null) {
      test.put("inputs", inputs);
    }
    if (expectedOutputs != null) {
      test.put("expectedOutputs", expectedOutputs);
    }
    return test;
  }
}
