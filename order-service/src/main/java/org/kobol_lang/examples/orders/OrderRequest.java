package org.kobol_lang.examples.orders;

/** Inbound order request. Validation runs before any database work. */
public record OrderRequest(
    String customerId,
    String sku,
    int quantity,
    long unitPriceCents
) {
}
