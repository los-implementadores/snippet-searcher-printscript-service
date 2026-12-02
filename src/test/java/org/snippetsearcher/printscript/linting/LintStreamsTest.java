package org.snippetsearcher.printscript.linting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.language.LanguageEngine;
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
 * Linting end to end against a real Redis and the real PrintScript engine: a message is written to
 * snippets.out as the snippets service would, and its lint-finished is read from printscript.out.
 * The asset service is a local HTTP server that answers what each test puts in {@link #BLOBS}.
 * Skipped without Docker.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:lint-streams;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
          + "DB_CLOSE_DELAY=-1",
      "events.enabled=true",
      "events.poll-interval-ms=100",
      "events.consumer-name=lint-test",
      "events.retry-after=200ms",
      "events.max-deliveries=2"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class LintStreamsTest {

  private static final String IN = "snippets.out";
  private static final String OUT = "printscript.out";
  private static final String DEAD = "printscript.dead";
  private static final String CONTAINER = "snippets";

  /** What the asset service answers for each key: a body, or a status without one. */
  private static final Map<String, Object> BLOBS = new ConcurrentHashMap<>();

  private static final HttpServer ASSET_SERVICE = startAssetService();
  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  @Autowired private StringRedisTemplate redis;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void redis(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.host", Redis.CONTAINER::getHost);
    registry.add("spring.data.redis.port", () -> Redis.CONTAINER.getMappedPort(6379));
    registry.add(
        "asset-service.url", () -> "http://localhost:" + ASSET_SERVICE.getAddress().getPort());
  }

  private static HttpServer startAssetService() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      server.createContext(
          "/v1/asset/" + CONTAINER + "/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            Object blob = BLOBS.get(path.substring(path.lastIndexOf('/') + 1));
            if (blob instanceof String code) {
              byte[] body = code.getBytes(StandardCharsets.UTF_8);
              exchange.sendResponseHeaders(200, body.length);
              exchange.getResponseBody().write(body);
            } else {
              exchange.sendResponseHeaders(blob == null ? 404 : (Integer) blob, -1);
            }
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Its own container, started on first use and removed when the JVM exits: the context of
   * events/RedisStreamsTest stays cached and keeps polling its Redis with the same consumer group.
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
  void aSavedSnippetIsLintedAndAnsweredWithItsLintRevision() {
    String snippetId = UUID.randomUUID().toString();
    String correlationId = "corr-" + UUID.randomUUID();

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
            "content",
            "let x: number = 5;\nprintln(x);\n",
            "lintRevision",
            4,
            "formatRevision",
            9),
        correlationId);

    Map<String, String> entry = awaitLintFinished(snippetId);
    assertThat(entry.get("correlationId")).isEqualTo(correlationId);
    JsonNode payload = json.readTree(entry.get("payload"));
    assertThat(payload.get("revision").asLong()).isEqualTo(4);
    assertThat(payload.get("violations").isArray()).isTrue();
  }

  @Test
  void aSnippetThatDoesNotParseIsAnsweredWithTheSyntaxError() {
    String snippetId = UUID.randomUUID().toString();

    send(
        "snippet-needs-lint",
        Map.of(
            "snippetId",
            snippetId,
            "ownerId",
            "auth0|" + UUID.randomUUID(),
            "language",
            "printscript",
            "version",
            "1.0",
            "content",
            "let x: number = ;\n",
            "revision",
            2),
        null);

    JsonNode payload = json.readTree(awaitLintFinished(snippetId).get("payload"));
    assertThat(payload.get("revision").asLong()).isEqualTo(2);
    assertThat(payload.get("violations")).hasSize(1);
    assertThat(payload.get("violations").get(0).get("rule").asString())
        .isEqualTo(LanguageEngine.SYNTAX_ERROR);
  }

  @Test
  void theCodeIsReadFromTheAssetServiceByItsKey() {
    String snippetId = UUID.randomUUID().toString();
    BLOBS.put(snippetId, "let x: number = ;\n");

    send("snippet-needs-lint", needsLint(snippetId, 6), null);

    JsonNode payload = json.readTree(awaitLintFinished(snippetId).get("payload"));
    assertThat(payload.get("revision").asLong()).isEqualTo(6);
    assertThat(payload.get("violations").get(0).get("rule").asString())
        .isEqualTo(LanguageEngine.SYNTAX_ERROR);
  }

  @Test
  void aDeletedSnippetIsAcknowledgedWithoutDeadLetter() {
    String snippetId = UUID.randomUUID().toString();
    String id = send("snippet-needs-lint", needsLint(snippetId, 1), null);

    // Handled (recorded as processed, so it is not retried) and then acknowledged
    await().atMost(TIMEOUT).until(() -> processed(id) && acknowledged(id));
    assertThat(entries(OUT)).noneMatch(entry -> entry.get("payload").contains(snippetId));
    assertThat(entries(DEAD)).noneMatch(entry -> id.equals(entry.get("id")));
  }

  @Test
  void anAssetServiceThatFailsIsRetriedAndThenDeadLettered() {
    String snippetId = UUID.randomUUID().toString();
    BLOBS.put(snippetId, 503);

    String id = send("snippet-needs-lint", needsLint(snippetId, 1), null);

    await()
        .atMost(TIMEOUT)
        .until(
            () ->
                entries(DEAD).stream().anyMatch(entry -> id.equals(entry.get("id")))
                    && acknowledged(id));
    assertThat(entries(OUT)).noneMatch(entry -> entry.get("payload").contains(snippetId));
  }

  private static Map<String, Object> needsLint(String snippetId, int revision) {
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
        Map.of("container", CONTAINER, "key", snippetId),
        "revision",
        revision);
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

  private Map<String, String> awaitLintFinished(String snippetId) {
    return await()
        .atMost(TIMEOUT)
        .until(
            () ->
                entries(OUT).stream()
                    .filter(entry -> LintFinished.TYPE.equals(entry.get("type")))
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
        .map(LintStreamsTest::asText)
        .toList();
  }

  private static Map<String, String> asText(Map<Object, Object> fields) {
    Map<String, String> text = new HashMap<>();
    fields.forEach((name, value) -> text.put(name.toString(), value.toString()));
    return text;
  }
}
