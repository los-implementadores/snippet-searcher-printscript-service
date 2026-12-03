package org.snippetsearcher.printscript.messaging;

/**
 * Publishes to this service's outbound stream ({@code printscript.out}). It doesn't know who
 * consumes each event: every interested service reads the stream with its own consumer group.
 */
public interface EventPublisher {

  /**
   * Publishes the event when the current transaction commits, with the correlation id of the flow
   * being handled. If the transaction rolls back, the event is never published.
   *
   * @param type event type, e.g. {@code lint-finished}
   * @param payload serialized as JSON
   */
  void publish(String type, Object payload);
}
