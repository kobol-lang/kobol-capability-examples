package org.kobol_lang.examples.orders;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderValidationTest {

    @Test
    void acceptsAValidRequest() {
        OrderRequest request = new OrderRequest("customer-1", "SKU-1", 2, 1_250L);
        assertDoesNotThrow(() -> OrderValidation.validate(request));
        assertEquals(2_500L, OrderValidation.totalCents(request));
    }

    @Test
    void rejectsAMissingCustomer() {
        InvalidOrderException failure = assertThrows(
            InvalidOrderException.class,
            () -> OrderValidation.validate(new OrderRequest(null, "SKU-1", 1, 10L))
        );
        assertTrue(failure.details().get(0).contains("customerId"));
    }

    @Test
    void rejectsAZeroQuantity() {
        InvalidOrderException failure = assertThrows(
            InvalidOrderException.class,
            () -> OrderValidation.validate(new OrderRequest("customer-1", "SKU-1", 0, 10L))
        );
        assertTrue(failure.details().get(0).contains("quantity"));
    }

    @Test
    void rejectsANegativePrice() {
        InvalidOrderException failure = assertThrows(
            InvalidOrderException.class,
            () -> OrderValidation.validate(new OrderRequest("customer-1", "SKU-1", 1, -1L))
        );
        assertTrue(failure.details().get(0).contains("unitPriceCents"));
    }

    @Test
    void rejectsATotalThatOverflows() {
        InvalidOrderException failure = assertThrows(
            InvalidOrderException.class,
            () -> OrderValidation.validate(new OrderRequest("customer-1", "SKU-1", 2, Long.MAX_VALUE))
        );
        assertEquals(1, failure.details().size());
    }
}
