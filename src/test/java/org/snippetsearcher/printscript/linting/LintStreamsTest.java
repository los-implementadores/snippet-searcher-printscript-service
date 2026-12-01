package org.snippetsearcher.printscript.linting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.language.LanguageEngine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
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
 * Skipped without Docker.
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:lint-streams;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
          + "DB_CLOSE_DELAY=-1",
      "events.enabled=true",
      "events.poll-interval-ms=100",
      "events.consumer-name=lint-test"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class LintStreamsTest {

  private static final String IN = "snippets.out";
  private static final String OUT = "printscript.out";
  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  @Autowired private StringRedisTemplate redis;
  @Autowired private ObjectMapper json;

  @DynamicPropertySource
  static void redis(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.host", Redis.CONTAINER::getHost);
    registry.add("spring.data.redis.port", () -> Redis.CONTAINER.getMappedPort(6379));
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

  private void send(String type, Map<String, Object> payload, String correlationId) {
    Map<String, String> fields =
        new HashMap<>(
            Map.of(
                "id",
                UUID.randomUUID().toString(),
                "type",
                type,
                "payload",
                json.writeValueAsString(payload)));
    if (correlationId != null) {
      fields.put("correlationId", correlationId);
    }
    redis.opsForStream().add(StreamRecords.newRecord().in(IN).ofMap(fields));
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
