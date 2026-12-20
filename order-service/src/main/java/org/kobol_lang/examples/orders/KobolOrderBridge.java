package org.kobol_lang.examples.orders;

import org.kobol_lang.data.OutboxMessage;
import org.kobol_lang.data.OutboxStore;
import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcOperations;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;

/** JVM boundary for calling order logic compiled from Kobol. */
final class KobolOrderBridge {
    private static final String CAPABILITY_CLASS = "OrderCapabilities";
    private static final String BUSINESS_CLASS = "OrderBusiness";

    private KobolOrderBridge() {
    }

    static void validate(OrderRequest request) {
        invoke(
            BUSINESS_CLASS,
            "validateorder",
            new Object[] {
                request.customerId(),
                request.sku(),
                request.quantity(),
                request.unitPriceCents()
            }
        );
    }

    static long totalCents(int quantity, long unitPriceCents) {
        Object result = invoke(
            BUSINESS_CLASS,
            "ordertotal",
            new Object[] { (long) quantity, unitPriceCents }
        );
        return ((Number) result).longValue();
    }

    static void persist(
        TransactionRuntime transactions,
        JdbcOperations operations,
        OutboxStore outbox,
        Order order,
        OutboxMessage message
    ) {
        invoke(
            CAPABILITY_CLASS,
            "persistorder",
            new Object[] {
                transactions,
                operations,
                outbox,
                order.id(),
                order.customerId(),
                order.sku(),
                (long) order.quantity(),
                order.unitPriceCents(),
                order.totalCents(),
                order.createdAt(),
                message
            }
        );
    }

    private static Object invoke(
        String className,
        String methodName,
        Object[] arguments
    ) {
        try {
            Class<?> type = Class.forName(className);
            Method method = java.util.Arrays.stream(type.getMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .filter(candidate -> candidate.getParameterCount() == arguments.length)
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException(
                    className + "." + methodName + "/" + arguments.length
                ));
            return method.invoke(null, arguments);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException failure) {
            throw new IllegalStateException(
                "Kobol order logic is not linked: " + className + "." + methodName,
                failure
            );
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Kobol order logic failed.", cause);
        }
    }
}
