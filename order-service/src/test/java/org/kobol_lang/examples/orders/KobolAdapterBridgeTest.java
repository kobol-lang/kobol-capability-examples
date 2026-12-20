package org.kobol_lang.examples.orders;

import org.junit.jupiter.api.Test;
import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcOutboxRelay;
import org.kobol_lang.data.jdbc.JdbcOutboxStore;
import org.kobol_lang.data.pool.HikariDataSourceProvider;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqPublisher;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class KobolAdapterBridgeTest {

    @Test
    void constructsLibraryAdaptersFromKobol() {
        OrderConfiguration configuration = new OrderConfiguration(
            "jdbc:h2:mem:kobol-adapters;DB_CLOSE_DELAY=-1",
            "sa",
            "",
            "amqp://guest:guest@localhost:5672/%2f",
            8080,
            null,
            null,
            null,
            null
        );

        try (HikariDataSourceProvider pool = KobolAdapterBridge.pool(configuration);
             RabbitMqPublisher publisher = KobolAdapterBridge.publisher(
                 KobolAdapterBridge.rabbit(configuration)
             );
             RabbitMqConsumer consumer = KobolAdapterBridge.consumer(
                 KobolAdapterBridge.rabbit(configuration)
             )) {
            TransactionRuntime transactions = KobolAdapterBridge.transactions(pool);
            JdbcOutboxStore outbox = KobolAdapterBridge.outbox();
            JdbcOutboxRelay relay = KobolAdapterBridge.relay(transactions, outbox, publisher);
            assertNotNull(transactions);
            assertNotNull(outbox);
            assertNotNull(KobolAdapterBridge.inbox());
            assertNotNull(relay);
            assertNotNull(consumer);
        }
    }
}
