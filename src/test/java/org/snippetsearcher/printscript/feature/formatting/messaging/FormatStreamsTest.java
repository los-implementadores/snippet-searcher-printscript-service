package org.snippetsearcher.printscript.feature.formatting.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.FakeAssetService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Formatting end to end against a real Redis, the real PrintScript engine and a local asset service
 * ({@link FakeAssetService}): a message is written to snippets.out as the snippets service would,
 * the formatted code is read from the asset service, and the events from printscript.out. Skipped
 * without Docker.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:format-streams;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
          + "DB_CLOSE_DELAY=-1",
      "events.enabled=true",
      "events.poll-interval-ms=100",
      "events.consumer-name=format-test",
      "events.retry-after=200ms",
      "events.max-deliveries=2"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class FormatStreamsTest {

  private static final String IN = "snippets.out";
  private static final String OUT = "printscript.out";
  private static final String DEAD = "printscript.dead";
  private static final String CONTAINER = "snippets";
  private static final String LINT_FINISHED = "lint-finished";

  private static final FakeAssetService ASSET_SERVICE = FakeAssetService.start(CONTAINER);
  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  @Autowired private StringRedisTemplate redis;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void redis(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.host", Redis.CONTAINER::getHost);
    registry.add("spring.data.redis.port", () -> Redis.CONTAINER.getMappedPort(6379));
    registry.add("asset-service.url", ASSET_SERVICE::url);
  }

  /**
   * Its own container, started on first use and removed when the JVM exits: the cached contexts of
   * the other stream tests keep polling their Redis with the same consumer group.
   */
  private static final class Redis {

    static final GenericContainer<?> CONTAINER = start();

    private static GenericContainer<?> start() {
      GenericContainer<?> redis =
          new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
      redis.start();
      return redis;
    }
  }

  @Test
  void aSavedSnippetIsLintedAndFormatted() {
    String snippetId = UUID.randomUUID().toString();
    String formattedKey = snippetId + ".formatted.9";
    String correlationId = "corr-" + UUID.randomUUID();
    ASSET_SERVICE.store(snippetId, "let x:number=5;\nprintln(x);\n");

    send(
        "snippet-saved",
        Map.of(
            "snippetId",
            snippetId,
            "ownerId",
            "auth0|" + UUID.randomUUID(),
            "language",
            "printscript",
            "version",
            "1.0",
            "contentKey",
            key(snippetId),
            "formattedKey",
            key(formattedKey),
            "lintRevision",
            4,
            "formatRevision",
            9),
        correlationId);

    Map<String, String> lint = awaitEvent(LINT_FINISHED, snippetId);
    assertThat(lint.get("correlationId")).isEqualTo(correlationId);
    assertThat(json.readTree(lint.get("payload")).get("revision").asLong()).isEqualTo(4);

    Map<String, String> format = awaitEvent(FormatFinished.TYPE, snippetId);
    assertThat(format.get("correlationId")).isEqualTo(correlationId);
    JsonNode payload = json.readTree(format.get("payload"));
    assertThat(payload.get("revision").asLong()).isEqualTo(9);
    assertThat(payload.get("formattedKey").get("container").asString()).isEqualTo(CONTAINER);
    assertThat(payload.get("formattedKey").get("key").asString()).isEqualTo(formattedKey);
    assertThat(ASSET_SERVICE.stored(formattedKey))
        .contains("let x")
        .contains("println(x);")
        .isNotEqualTo("let x:number=5;\nprintln(x);\n");
  }

  @Test
  void aSnippetThatDoesNotParseIsAcknowledgedWithoutResult() {
    String snippetId = UUID.randomUUID().toString();
    String formattedKey = snippetId + ".formatted.2";
    ASSET_SERVICE.store(snippetId, "let x: number = ;\n");

    String id = send("snippet-needs-format", needsFormat(snippetId, formattedKey, 2), null);

    await().atMost(TIMEOUT).until(() -> processed(id) && acknowledged(id));
    assertThat(entries(OUT)).noneMatch(entry -> entry.get("payload").contains(snippetId));
    assertThat(entries(DEAD)).noneMatch(entry -> id.equals(entry.get("id")));
    assertThat(ASSET_SERVICE.stored(formattedKey)).isNull();
  }

  @Test
  void aWriteThatFailsIsRetriedAndThenDeadLettered() {
    String snippetId = UUID.randomUUID().toString();
    String formattedKey = snippetId + ".formatted.1";
    ASSET_SERVICE.store(snippetId, "println(1);\n");
    ASSET_SERVICE.fail(formattedKey, 503);

    String id = send("snippet-needs-format", needsFormat(snippetId, formattedKey, 1), null);

    await()
        .atMost(TIMEOUT)
        .until(
            () ->
                entries(DEAD).stream().anyMatch(entry -> id.equals(entry.get("id")))
                    && acknowledged(id));
    assertThat(entries(OUT)).noneMatch(entry -> entry.get("payload").contains(snippetId));
  }

  private static Map<String, Object> needsFormat(
      String snippetId, String formattedKey, int revision) {
    return Map.of(
        "snippetId",
        snippetId,
        "ownerId",
        "auth0|" + UUID.randomUUID(),
        "language",
        "printscript",
        "version",
        "1.0",
        "contentKey",
        key(snippetId),
        "formattedKey",
        key(formattedKey),
        "revision",
        revision);
  }

  private static Map<String, String> key(String key) {
    return Map.of("container", CONTAINER, "key", key);
  }

  private boolean processed(String messageId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?",
            Integer.class,
            messageId);
    return count != null && count > 0;
  }

  /** Whether no consumer of the group has the message pending. */
  private boolean acknowledged(String messageId) {
    PendingMessages pending =
        redis.opsForStream().pending(IN, "printscript", Range.unbounded(), 1000);
    List<String> streamIds =
        redis.opsForStream().range(IN, Range.unbounded()).stream()
            .filter(record -> messageId.equals(String.valueOf(record.getValue().get("id"))))
            .map(record -> record.getId().getValue())
            .toList();
    return !streamIds.isEmpty()
        && pending.stream().noneMatch(p -> streamIds.contains(p.getIdAsString()));
  }

  private Map<String, String> awaitEvent(String type, String snippetId) {
    return await()
        .atMost(TIMEOUT)
        .until(
            () ->
                entries(OUT).stream()
                    .filter(entry -> type.equals(entry.get("type")))
                    .filter(entry -> entry.get("payload").contains(snippetId))
                    .findFirst()
                    .orElse(null),
            entry -> entry != null);
  }

  private String send(String type, Map<String, Object> payload, String correlationId) {
    String id = UUID.randomUUID().toString();
    Map<String, String> fields =
        new HashMap<>(Map.of("id", id, "type", type, "payload", json.writeValueAsString(payload)));
    if (correlationId != null) {
      fields.put("correlationId", correlationId);
    }
    redis.opsForStream().add(StreamRecords.newRecord().in(IN).ofMap(fields));
    return id;
  }

  private List<Map<String, String>> entries(String stream) {
    return redis.opsForStream().range(stream, Range.unbounded()).stream()
        .map(MapRecord::getValue)
        .map(FormatStreamsTest::asText)
        .toList();
  }

  private static Map<String, String> asText(Map<Object, Object> fields) {
    Map<String, String> text = new HashMap<>();
    fields.forEach((name, value) -> text.put(name.toString(), value.toString()));
    return text;
  }
}
