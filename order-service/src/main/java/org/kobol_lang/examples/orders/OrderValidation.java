package org.kobol_lang.examples.orders;

import java.util.ArrayList;
import java.util.List;

/** Field validation for an order request. */
public final class OrderValidation {
    private static final int MAX_QUANTITY = 1_000;
    private static final String CUSTOMER_ID_PATTERN = "[A-Za-z0-9_-]{1,64}";
    private static final String SKU_PATTERN = "[A-Za-z0-9._-]{1,64}";

    private OrderValidation() {
    }

    /**
     * Validates one request.
     *
     * @throws InvalidOrderException when at least one field is invalid
     */
    public static void validate(OrderRequest request) {
        if (request != null) {
            try {
                KobolOrderBridge.validate(request);
                KobolOrderBridge.totalCents(request.quantity(), request.unitPriceCents());
            } catch (org.kobol_lang.runtime.KobolValidationError |
                     org.kobol_lang.runtime.KobolException.ApplicationException failure) {
                throw new InvalidOrderException(List.of(failure.getMessage()));
            }
            return;
        }
        List<String> details = new ArrayList<>();
        if (request == null) {
            throw new InvalidOrderException(List.of("Request body is required."));
        }
        if (request.customerId() == null || !request.customerId().matches(CUSTOMER_ID_PATTERN)) {
            details.add("customerId must match " + CUSTOMER_ID_PATTERN + ".");
        }
        if (request.sku() == null || !request.sku().matches(SKU_PATTERN)) {
            details.add("sku must match " + SKU_PATTERN + ".");
        }
        if (request.quantity() < 1 || request.quantity() > MAX_QUANTITY) {
            details.add("quantity must be between 1 and " + MAX_QUANTITY + ".");
        }
        if (request.unitPriceCents() < 0) {
            details.add("unitPriceCents must not be negative.");
        }
        if (!details.isEmpty()) {
            throw new InvalidOrderException(details);
        }
        try {
            Math.multiplyExact(request.unitPriceCents(), (long) request.quantity());
        } catch (ArithmeticException overflow) {
            throw new InvalidOrderException(List.of("Order total exceeds the supported range."));
        }
    }

    /** Total price in cents. Call after {@link #validate(OrderRequest)}. */
    public static long totalCents(OrderRequest request) {
        return KobolOrderBridge.totalCents(request.quantity(), request.unitPriceCents());
    }
}
