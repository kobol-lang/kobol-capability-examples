package org.kobol_lang.examples.orders;

import java.time.Instant;
import java.util.UUID;

/** Payload published when an order commits. */
public record OrderEvent(
    UUID orderId,
    String customerId,
    String sku,
    int quantity,
    long unitPriceCents,
    long totalCents,
    Instant occurredAt
) {

    /** Builds the event from a committed order. */
    public static OrderEvent from(Order order) {
        return new OrderEvent(
            order.id(),
            order.customerId(),
            order.sku(),
            order.quantity(),
            order.unitPriceCents(),
            order.totalCents(),
            order.createdAt()
        );
    }
}
