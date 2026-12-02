package org.snippetsearcher.printscript.messaging;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Redis Streams this service talks through. There is no mediator: this service reads the snippets
 * service's stream with its own consumer group, so other services (permissions) read the same
 * stream without taking messages away from it, and publishes what it did to its own stream.
 *
 * @param enabled whether the outbox relay and the inbound consumer run (off in most tests)
 * @param inboundStream where the snippets service publishes what happened to its snippets
 * @param outboundStream where this service publishes its results ({@code lint-finished}, ...)
 * @param deadLetterStream where inbound messages that could not be processed end up
 * @param consumerGroup consumer group shared by every replica of this service
 * @param consumerName name of this replica inside the group
 * @param language the {@code language} of the events this service handles: the inbound stream
 *     carries the events of every language
 * @param batchSize messages read, retried or relayed per poll
 * @param retryAfter how long a failed message waits before it is retried
 * @param maxDeliveries attempts before a message is moved to the dead letter stream
 */
@ConfigurationProperties("events")
public record EventProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("snippets.out") String inboundStream,
    @DefaultValue("printscript.out") String outboundStream,
    @DefaultValue("printscript.dead") String deadLetterStream,
    @DefaultValue("printscript") String consumerGroup,
    @DefaultValue("printscript") String consumerName,
    @DefaultValue("printscript") String language,
    @DefaultValue("100") int batchSize,
    @DefaultValue("30s") Duration retryAfter,
    @DefaultValue("5") int maxDeliveries) {}
