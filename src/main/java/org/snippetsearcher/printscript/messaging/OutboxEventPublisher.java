package org.snippetsearcher.printscript.messaging;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Transactional outbox: the event is stored in the same transaction as the change that caused it
 * (marking the inbound message as processed, saving a user's rules), and {@link OutboxRelay}
 * publishes it to Redis afterwards. Handling a message never depends on Redis being up, and a
 * change is never committed without its event (or the other way around).
 */
@Component
public class OutboxEventPublisher implements EventPublisher {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  public OutboxEventPublisher(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void publish(String type, Object payload) {
    jdbc.update(
        "INSERT INTO outbox_message (message_id, type, correlation_id, payload, created_at)"
            + " VALUES (?, ?, ?, ?, ?)",
        UUID.randomUUID().toString(),
        type,
        CorrelationIds.currentOrNew(),
        toJson(payload),
        OffsetDateTime.now(ZoneOffset.UTC));
  }

  private String toJson(Object payload) {
    try {
      return json.writeValueAsString(payload);
    } catch (JacksonException e) {
      throw new IllegalArgumentException("Event payload cannot be serialized", e);
    }
  }
}
