package org.snippetsearcher.printscript.feature.parserrelease;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.Application;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.snippetsearcher.printscript.messaging.OutboxEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code parser-released} (#12). The context starts with the announcement on and its own database,
 * so starting it is the first start of the real engine version. The other cases call {@link
 * ParserReleases} with made-up versions, unique per test, and read the outbox (the relay is off).
 */
@SpringBootTest(properties = {ParserReleaseTest.DATABASE, "parser-release.enabled=true"})
@ActiveProfiles("test")
@Import(ParserReleaseTest.Outbox.class)
class ParserReleaseTest {

  static final String DATABASE =
      "spring.datasource.url=jdbc:h2:mem:parser-release;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
          + "DB_CLOSE_DELAY=-1";

  private static final String LANGUAGE = "printscript";

  @Autowired private ParserReleases releases;
  @Autowired private LanguageEngine engine;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;

  @Autowired private FailingPublisher events;

  private final String version = "9.9.9-" + UUID.randomUUID();

  @AfterEach
  void outboxWorksAgain() {
    events.failing = false;
  }

  @Test
  void theFirstStartWithAnEngineVersionPublishesIt() {
    assertThat(versions()).contains(engine.engineVersion());
    JsonNode event = onlyEvent(engine.engineVersion());
    assertThat(event.get("language").asString()).isEqualTo(LANGUAGE);
  }

  @Test
  void startingAgainWithTheSameVersionPublishesNothing() {
    try (ConfigurableApplicationContext second = startAgain()) {
      assertThat(second.getBean(LanguageEngine.class).engineVersion())
          .isEqualTo(engine.engineVersion());
    }

    assertThat(events(engine.engineVersion())).hasSize(1);
  }

  @Test
  void aNewVersionIsPublished() {
    assertThat(releases.announce(LANGUAGE, version)).isTrue();

    JsonNode event = onlyEvent(version);
    assertThat(event.get("language").asString()).isEqualTo(LANGUAGE);
    assertThat(event.get("version").asString()).isEqualTo(version);
  }

  @Test
  void theSameVersionTwiceIsPublishedOnce() {
    assertThat(releases.announce(LANGUAGE, version)).isTrue();
    assertThat(releases.announce(LANGUAGE, version)).isFalse();

    assertThat(events(version)).hasSize(1);
  }

  @Test
  void theSameVersionOfAnotherLanguageIsAnotherRelease() {
    releases.announce(LANGUAGE, version);

    assertThat(releases.announce("other", version)).isTrue();
  }

  @Test
  void ifPublishingFailsTheVersionIsNotStoredAndTheNextStartTriesAgain() {
    events.failing = true;

    assertThatThrownBy(() -> releases.announce(LANGUAGE, version))
        .isInstanceOf(IllegalStateException.class);
    assertThat(versions()).doesNotContain(version);

    events.failing = false;
    assertThat(releases.announce(LANGUAGE, version)).isTrue();
    assertThat(events(version)).hasSize(1);
  }

  @Test
  void replicasStartingTogetherPublishOnce() throws Exception {
    int replicas = 8;
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Boolean>> results = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(replicas)) {
      Callable<Boolean> replica =
          () -> {
            start.await();
            return releases.announce(LANGUAGE, version);
          };
      for (int i = 0; i < replicas; i++) {
        results.add(pool.submit(replica));
      }
      start.countDown();
      List<Boolean> announced = new ArrayList<>();
      for (Future<Boolean> result : results) {
        announced.add(result.get());
      }
      assertThat(announced).containsOnlyOnce(true);
    }

    assertThat(events(version)).hasSize(1);
  }

  /** The real outbox, unless a test makes it fail. */
  static final class FailingPublisher implements EventPublisher {

    private final EventPublisher outbox;
    volatile boolean failing;

    FailingPublisher(EventPublisher outbox) {
      this.outbox = outbox;
    }

    @Override
    public void publish(String type, Object payload) {
      if (failing) {
        throw new IllegalStateException("outbox down");
      }
      outbox.publish(type, payload);
    }
  }

  @TestConfiguration
  static class Outbox {

    @Bean
    @Primary
    FailingPublisher failingPublisher(OutboxEventPublisher outbox) {
      return new FailingPublisher(outbox);
    }
  }

  /** Another start of the service against the same database, as a restart or another replica. */
  private static ConfigurableApplicationContext startAgain() {
    return new SpringApplicationBuilder(Application.class)
        .profiles("test")
        .properties(DATABASE, "parser-release.enabled=true", "server.port=0")
        .run();
  }

  private List<String> versions() {
    return jdbc.queryForList(
        "SELECT version FROM parser_release WHERE language = ?", String.class, LANGUAGE);
  }

  private JsonNode onlyEvent(String version) {
    List<String> payloads = events(version);
    assertThat(payloads).hasSize(1);
    return json.readTree(payloads.getFirst());
  }

  private List<String> events(String version) {
    return jdbc
        .queryForList(
            "SELECT payload FROM outbox_message WHERE type = ?", String.class, ParserReleased.TYPE)
        .stream()
        .filter(payload -> version.equals(json.readTree(payload).get("version").asString()))
        .toList();
  }
}
