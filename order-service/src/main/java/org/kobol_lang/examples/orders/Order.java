package org.kobol_lang.examples.orders;

import java.time.Instant;
import java.util.UUID;

/** Durable order row after a successful transaction. */
public record Order(
    UUID id,
    String customerId,
    String sku,
    int quantity,
    long unitPriceCents,
    long totalCents,
    Instant createdAt
) {
}
