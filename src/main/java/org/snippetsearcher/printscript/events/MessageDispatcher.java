package org.snippetsearcher.printscript.events;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Routes an inbound message to the handler of its type, at most once per message id. The id is
 * recorded in the same transaction as the handler's changes (and the events it publishes), so a
 * redelivered message (the producer or this service crashed before acknowledging it) is skipped.
 *
 * <p>The inbound stream belongs to the snippets service and carries every language, so messages of
 * a type nobody here handles, or of another language, are ignored: they are acknowledged and never
 * reach the dead letter stream.
 */
@Component
public class MessageDispatcher {

  private static final Logger LOGGER = LoggerFactory.getLogger(MessageDispatcher.class);
  private static final String LANGUAGE = "language";

  private final Map<String, MessageHandler<?>> handlers;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final Validator validator;
  private final String language;

  public MessageDispatcher(
      ObjectProvider<MessageHandler<?>> handlers,
      JdbcTemplate jdbc,
      ObjectMapper json,
      Validator validator,
      EventProperties properties) {
    // Two handlers for the same type fail here, at startup.
    this.handlers =
        handlers
            .orderedStream()
            .collect(Collectors.toUnmodifiableMap(MessageHandler::type, Function.identity()));
    this.jdbc = jdbc;
    this.json = json;
    this.validator = validator;
    this.language = properties.language();
  }

  /**
   * Handles the message, or ignores it if no handler knows its type or it is of another language.
   *
   * @throws UnprocessableMessageException if the payload is invalid
   */
  @Transactional
  public void dispatch(EventMessage message) {
    MessageHandler<?> handler = handlers.get(message.type());
    if (handler == null) {
      LOGGER.debug("Ignoring {} {}: no handler", message.type(), message.id());
      return;
    }
    JsonNode payload = parse(message);
    if (!isOfThisLanguage(payload)) {
      LOGGER.debug(
          "Ignoring {} {}: language {}", message.type(), message.id(), payload.get(LANGUAGE));
      return;
    }
    if (alreadyProcessed(message.id())) {
      LOGGER.info("Skipping {} {}: already processed", message.type(), message.id());
      return;
    }
    LOGGER.info("Handling {} {}", message.type(), message.id());
    handle(handler, message, payload);
    jdbc.update(
        "INSERT INTO processed_message (message_id, processed_at) VALUES (?, ?)",
        message.id(),
        OffsetDateTime.now(ZoneOffset.UTC));
  }

  /**
   * A message without a {@code language} is not ignored: every message of a type handled here has
   * one, so its absence is a broken payload, which validation sends to the dead letter stream.
   */
  private boolean isOfThisLanguage(JsonNode payload) {
    JsonNode value = payload.get(LANGUAGE);
    return value == null || value.isNull() || language.equalsIgnoreCase(value.asString());
  }

  private boolean alreadyProcessed(String messageId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?",
            Integer.class,
            messageId);
    return count != null && count > 0;
  }

  private JsonNode parse(EventMessage message) {
    if (message.payload() == null) {
      throw new UnprocessableMessageException("Message " + message.id() + " has no payload");
    }
    try {
      JsonNode payload = json.readTree(message.payload());
      if (!payload.isObject()) {
        throw new UnprocessableMessageException(
            "Payload of message " + message.id() + " is not a JSON object");
      }
      return payload;
    } catch (JacksonException e) {
      throw new UnprocessableMessageException(
          "Payload of message " + message.id() + " is not valid JSON", e);
    }
  }

  private <T> void handle(MessageHandler<T> handler, EventMessage message, JsonNode payload) {
    handler.handle(read(message, payload, handler.payloadType()));
  }

  private <T> T read(EventMessage message, JsonNode node, Class<T> payloadType) {
    T payload;
    try {
      payload = json.treeToValue(node, payloadType);
    } catch (JacksonException e) {
      throw new UnprocessableMessageException(
          "Payload of message " + message.id() + " is not a valid " + message.type(), e);
    }
    Set<ConstraintViolation<T>> violations = validator.validate(payload);
    if (!violations.isEmpty()) {
      throw new UnprocessableMessageException(
          "Payload of message "
              + message.id()
              + " is invalid: "
              + violations.stream()
                  .map(v -> v.getPropertyPath() + " " + v.getMessage())
                  .sorted()
                  .collect(Collectors.joining(", ")));
    }
    return payload;
  }
}
