package org.kobol_lang.examples.orders;

import org.kobol_lang.data.DataAccessException;
import org.kobol_lang.data.ErrorCategory;
import org.kobol_lang.data.OutboxMessage;
import org.kobol_lang.data.PoolConfig;
import org.kobol_lang.data.jdbc.JdbcInboxStore;
import org.kobol_lang.data.jdbc.JdbcOutboxRelay;
import org.kobol_lang.data.jdbc.JdbcOutboxStore;
import org.kobol_lang.data.jdbc.JdbcTransactionManager;
import org.kobol_lang.data.jdbc.OutboxRelaySettings;
import org.kobol_lang.data.pool.HikariDataSourceProvider;
import org.kobol_lang.messaging.Acknowledgement;
import org.kobol_lang.messaging.InboxMessageHandler;
import org.kobol_lang.messaging.MessageEnvelope;
import org.kobol_lang.messaging.MessageHandler;
import org.kobol_lang.messaging.MessageWork;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConnectionSettings;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqOutboxDispatcher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqPublisher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqSettings;
import org.kobol_lang.observe.otel.OtelObserve;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end slice test on real PostgreSQL and RabbitMQ containers.
 *
 * <p>This test is the acceptance evidence for the first reference slice: one
 * transaction owner, outbox delivery, idempotent consumption, rollback, retry,
 * and correlation-aware traces.
 */
@Testcontainers(disabledWithoutDocker = true)
class OrderSliceIntegrationTest {
    private static final String EVENT_TYPE = OrderMessaging.EVENT_TYPE;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
        DockerImageName.parse("postgres:17-alpine")
    )
        .withDatabaseName("orders")
        .withUsername("orders")
        .withPassword("orders");

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer(
        DockerImageName.parse("rabbitmq:4.4.1")
    );

    private static HikariDataSourceProvider dataSourceProvider;
    private static DataSource dataSource;
    private static JdbcTransactionManager transactions;
    private static JdbcOutboxRelay relay;
    private static RabbitMqPublisher publisher;
    private static RabbitMqConsumer consumer;
    private static OrderHttpApi http;
    private static OrderRepository repository;
    private static JsonCodec json;
    private static OrderEventConsumer projection;
    private static InMemorySpanExporter exporter;
    private static SdkTracerProvider tracerProvider;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeAll
    static void startSlice() throws Exception {
        dataSourceProvider = new HikariDataSourceProvider(
            PoolConfig.builder(POSTGRES.getJdbcUrl())
                .username(POSTGRES.getUsername())
                .password(POSTGRES.getPassword())
                .poolName("orders-it")
                .maximumPoolSize(6)
                .build()
        );
        dataSource = dataSourceProvider.dataSource();
        DatabaseMigrator.migrate(dataSource);
        transactions = new JdbcTransactionManager(dataSource);
        repository = new OrderRepository();
        json = new JsonCodec();

        exporter = InMemorySpanExporter.create();
        tracerProvider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build();
        OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setTracerProvider(tracerProvider)
            .build();
        OtelObserve observe = OtelObserve.from(openTelemetry, "orders-it");

        RabbitMqSettings rabbit = RabbitMqSettings.builder(
                RabbitMqConnectionSettings.fromUri(RABBIT.getAmqpUrl()),
                OrderMessaging.topology()
            )
            .prefetch(5)
            .concurrency(1)
            .build();
        publisher = new RabbitMqPublisher(rabbit);
        relay = new JdbcOutboxRelay(
            transactions,
            new JdbcOutboxStore(),
            new RabbitMqOutboxDispatcher(publisher),
            OutboxRelaySettings.defaults()
        );

        projection = new OrderEventConsumer(repository, json, observe.tracer(), Instant::now);
        MessageHandler handler = new InboxMessageHandler(transactions, new JdbcInboxStore(), projection);
        consumer = new RabbitMqConsumer(rabbit, handler);

        OrderService service = new OrderService(
            transactions,
            repository,
            new JdbcOutboxStore(),
            json,
            observe.tracer(),
            Instant::now
        );
        http = OrderHttpApi.start(0, service, json);
        consumer.start();
    }

    @AfterAll
    static void stopSlice() {
        if (http != null) {
            http.close();
        }
        if (consumer != null) {
            consumer.close();
        }
        if (relay != null) {
            relay.close();
        }
        if (publisher != null) {
            publisher.close();
        }
        if (tracerProvider != null) {
            tracerProvider.close();
        }
        if (dataSourceProvider != null) {
            dataSourceProvider.close();
        }
    }

    @BeforeEach
    void cleanDatabase() {
        execute("TRUNCATE TABLE orders, processed_orders, kobol_outbox, kobol_inbox RESTART IDENTITY");
        exporter.reset();
    }

    @Test
    void requestCommitsOrderPublishesEventAndProjectsIt() throws Exception {
        String correlationId = "corr-" + UUID.randomUUID();
        HttpResponse<String> response = post(
            """
            {"customerId":"customer-1","sku":"SKU-1","quantity":3,"unitPriceCents":1250}
            """,
            correlationId
        );

        assertEquals(201, response.statusCode());
        assertEquals(correlationId, response.headers().firstValue(OrderHttpApi.CORRELATION_HEADER).orElse(""));
        UUID orderId = UUID.fromString(
            json.mapper().readTree(response.body()).get("id").asText()
        );
        assertEquals(1L, count("orders"));
        assertEquals("PENDING", string("SELECT status FROM kobol_outbox"));

        assertEquals(1, relay.relayOnce());
        await(Duration.ofSeconds(20), () -> count("processed_orders") == 1L);

        assertEquals("COMPLETED", string("SELECT status FROM kobol_outbox"));
        assertEquals(1L, count("kobol_inbox"));
        assertEquals(orderId, UUID.fromString(string("SELECT order_id FROM processed_orders")));
        assertEquals(200, get("/orders/" + orderId).statusCode());

        List<SpanData> spans = exporter.getFinishedSpanItems();
        SpanData create = span(spans, "orders.create");
        assertEquals(StatusCode.OK, create.getStatus().getStatusCode());
        assertEquals(
            correlationId,
            create.getAttributes().get(AttributeKey.stringKey("kobol.correlation_id"))
        );
        SpanData consumed = span(spans, "orders.project");
        assertEquals(StatusCode.OK, consumed.getStatus().getStatusCode());
        assertEquals(
            correlationId,
            consumed.getAttributes().get(AttributeKey.stringKey("kobol.correlation_id"))
        );
    }

    @Test
    void outboxFailureRollsBackTheOrder() throws Exception {
        OrderService failing = new OrderService(
            transactions,
            repository,
            new org.kobol_lang.data.OutboxStore() {
                @Override
                public void append(org.kobol_lang.data.UnitOfWork unitOfWork, OutboxMessage message) {
                    throw new IllegalStateException("Outbox is unavailable.");
                }

                @Override
                public List<org.kobol_lang.data.OutboxLease> lease(
                    org.kobol_lang.data.UnitOfWork unitOfWork,
                    int limit,
                    Duration leaseTime
                ) {
                    throw new UnsupportedOperationException("Not used.");
                }

                @Override
                public boolean heartbeat(
                    org.kobol_lang.data.UnitOfWork unitOfWork,
                    org.kobol_lang.data.OutboxLease lease,
                    Duration leaseTime
                ) {
                    throw new UnsupportedOperationException("Not used.");
                }

                @Override
                public boolean complete(org.kobol_lang.data.UnitOfWork unitOfWork, org.kobol_lang.data.OutboxLease lease) {
                    throw new UnsupportedOperationException("Not used.");
                }

                @Override
                public boolean fail(
                    org.kobol_lang.data.UnitOfWork unitOfWork,
                    org.kobol_lang.data.OutboxLease lease,
                    org.kobol_lang.data.Failure failure
                ) {
                    throw new UnsupportedOperationException("Not used.");
                }

                @Override
                public boolean replay(org.kobol_lang.data.UnitOfWork unitOfWork, String messageId) {
                    throw new UnsupportedOperationException("Not used.");
                }
            },
            json,
            OtelObserve.from(
                OpenTelemetrySdk.builder().setTracerProvider(tracerProvider).build(),
                "orders-it-failure"
            ).tracer(),
            Instant::now
        );
        assertThrows(
            IllegalStateException.class,
            () -> failing.create(new OrderRequest("customer-2", "SKU-2", 1, 100L), org.kobol_lang.observe.CorrelationId.random())
        );

        assertEquals(0L, count("orders"));
        assertEquals(0L, count("kobol_outbox"));
        SpanData create = span(exporter.getFinishedSpanItems(), "orders.create");
        assertEquals(StatusCode.ERROR, create.getStatus().getStatusCode());
    }

    @Test
    void duplicateDeliveryRunsProjectionOnce() throws Exception {
        MessageEnvelope envelope = envelopeFor(UUID.randomUUID(), "corr-dupe");
        MessageHandler handler = new InboxMessageHandler(transactions, new JdbcInboxStore(), projection);

        assertEquals(Acknowledgement.ACK, handler.handle(envelope));
        assertEquals(Acknowledgement.ACK, handler.handle(envelope));

        assertEquals(1L, count("processed_orders"));
        assertEquals(1L, count("kobol_inbox"));
    }

    @Test
    void retryableFailureRollsBackAndRedeliverySucceeds() throws Exception {
        MessageEnvelope envelope = envelopeFor(UUID.randomUUID(), "corr-retry");
        AtomicInteger attempts = new AtomicInteger();
        MessageWork flaky = (message, unitOfWork) -> {
            if (attempts.getAndIncrement() == 0) {
                throw new DataAccessException(
                    "Transient projection failure",
                    "project",
                    "test",
                    ErrorCategory.RETRYABLE,
                    "Redeliver the message.",
                    null
                );
            }
            return projection.handle(message, unitOfWork);
        };
        MessageHandler handler = new InboxMessageHandler(transactions, new JdbcInboxStore(), flaky);

        assertThrows(DataAccessException.class, () -> handler.handle(envelope));
        assertEquals(0L, count("processed_orders"));
        assertEquals(0L, count("kobol_inbox"));

        assertEquals(Acknowledgement.ACK, handler.handle(envelope));
        assertEquals(1L, count("processed_orders"));
        assertEquals(1L, count("kobol_inbox"));
    }

    private MessageEnvelope envelopeFor(UUID id, String correlationId) {
        OrderEvent event = new OrderEvent(id, "customer-dupe", "SKU-9", 1, 100L, 100L, Instant.now());
        OutboxMessage message = OutboxMessage.builder(id.toString(), OrderMessaging.EXCHANGE, json.bytes(event), Instant.now())
            .key(OrderMessaging.ROUTING_KEY)
            .contentType(OrderMessaging.CONTENT_TYPE)
            .headers(java.util.Map.of(OrderMessaging.EVENT_TYPE_HEADER, EVENT_TYPE))
            .correlationId(correlationId)
            .build();
        return MessageEnvelope.from(message);
    }

    private HttpResponse<String> post(String body, String correlationId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri("/orders"))
            .header("Content-Type", "application/json")
            .header(OrderHttpApi.CORRELATION_HEADER, correlationId)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return client.send(
            HttpRequest.newBuilder(uri(path)).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + http.port() + path);
    }

    private static SpanData span(List<SpanData> spans, String name) {
        return spans.stream()
            .filter(span -> span.getName().equals(name))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing span " + name + " in " + spans));
    }

    private static void await(Duration timeout, java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting.", interrupted);
            }
        }
        assertTrue(condition.getAsBoolean(), "Condition was not met within " + timeout);
    }

    private static long count(String table) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            resultSet.next();
            return resultSet.getLong(1);
        } catch (SQLException failure) {
            throw new IllegalStateException("Count failed for " + table, failure);
        }
    }

    private static String string(String sql) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getString(1);
        } catch (SQLException failure) {
            throw new IllegalStateException("Query failed: " + sql, failure);
        }
    }

    private static void execute(String sql) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException failure) {
            throw new IllegalStateException("Statement failed: " + sql, failure);
        }
    }
}
