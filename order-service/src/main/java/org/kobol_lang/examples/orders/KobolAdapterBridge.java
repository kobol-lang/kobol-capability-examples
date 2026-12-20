package org.kobol_lang.examples.orders;

import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcInboxStore;
import org.kobol_lang.data.jdbc.JdbcOutboxRelay;
import org.kobol_lang.data.jdbc.JdbcOutboxStore;
import org.kobol_lang.data.pool.HikariDataSourceProvider;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqPublisher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqSettings;

import java.lang.reflect.InvocationTargetException;

/** Thin JVM boundary for adapter construction compiled from Kobol. */
final class KobolAdapterBridge {
    private static final String CLASS_NAME = "AdapterFactory";

    private KobolAdapterBridge() {
    }

    static HikariDataSourceProvider pool(OrderConfiguration configuration) {
        return invoke(
            "createpool",
            HikariDataSourceProvider.class,
            configuration.jdbcUrl(),
            configuration.jdbcUser(),
            configuration.jdbcPassword(),
            "orders-service",
            10L
        );
    }

    static TransactionRuntime transactions(HikariDataSourceProvider provider) {
        return invoke("createtransactions", TransactionRuntime.class, provider);
    }

    static JdbcOutboxStore outbox() {
        return invoke("createoutbox", JdbcOutboxStore.class);
    }

    static JdbcInboxStore inbox() {
        return invoke("createinbox", JdbcInboxStore.class);
    }

    static RabbitMqSettings rabbit(OrderConfiguration configuration) {
        return invoke(
            "createrabbitsettings",
            RabbitMqSettings.class,
            configuration.amqpUri(),
            OrderMessaging.QUEUE,
            OrderMessaging.EXCHANGE,
            OrderMessaging.ROUTING_KEY,
            20L,
            2L
        );
    }

    static RabbitMqPublisher publisher(RabbitMqSettings settings) {
        return invoke("createrabbitpublisher", RabbitMqPublisher.class, settings);
    }

    static RabbitMqConsumer consumer(RabbitMqSettings settings) {
        return invoke("createrabbitconsumer", RabbitMqConsumer.class, settings);
    }

    static JdbcOutboxRelay relay(
        TransactionRuntime transactions,
        JdbcOutboxStore outbox,
        RabbitMqPublisher publisher
    ) {
        return invoke("createoutboxrelay", JdbcOutboxRelay.class, transactions, outbox, publisher);
    }

    @SuppressWarnings("unchecked")
    private static <T> T invoke(String methodName, Class<T> resultType, Object... arguments) {
        try {
            Class<?> factory = Class.forName(CLASS_NAME);
            Object value = java.util.Arrays.stream(factory.getMethods())
                .filter(method -> method.getName().equals(methodName))
                .filter(method -> method.getParameterCount() == arguments.length)
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException(methodName + "/" + arguments.length))
                .invoke(null, arguments);
            return (T) value;
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException failure) {
            throw new IllegalStateException("Kobol adapter factory is not linked: " + methodName, failure);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Kobol adapter creation failed.", cause);
        }
    }
}
