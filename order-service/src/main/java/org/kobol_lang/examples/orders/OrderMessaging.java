package org.kobol_lang.examples.orders;

import org.kobol_lang.messaging.rabbitmq.RabbitMqTopology;

import java.time.Duration;

/** One place for the exchange, queue, and routing key used by the slice. */
public final class OrderMessaging {
    public static final String EXCHANGE = "orders.events";
    public static final String QUEUE = "orders.projections";
    public static final String ROUTING_KEY = "order.created";
    public static final String CONTENT_TYPE = "application/json";
    public static final String EVENT_TYPE_HEADER = "event-type";
    public static final String EVENT_TYPE = "order.created";

    private OrderMessaging() {
    }

    /** Topology for the projection consumer, including retry and dead-letter queues. */
    public static RabbitMqTopology topology() {
        return RabbitMqTopology.builder(QUEUE, EXCHANGE, ROUTING_KEY)
            .retryDelay(Duration.ofSeconds(2L))
            .maxAttempts(5)
            .build();
    }
}
