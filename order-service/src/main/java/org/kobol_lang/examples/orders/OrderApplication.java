package org.kobol_lang.examples.orders;

import org.kobol_lang.api.security.AuthenticationMethod;
import org.kobol_lang.api.security.SecurityPrincipal;
import org.kobol_lang.api.security.TokenValidator;
import org.kobol_lang.data.PoolConfig;
import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcInboxStore;
import org.kobol_lang.data.jdbc.JdbcOutboxRelay;
import org.kobol_lang.data.jdbc.JdbcOutboxStore;
import org.kobol_lang.data.jdbc.JdbcTransactionManager;
import org.kobol_lang.data.jdbc.OutboxRelaySettings;
import org.kobol_lang.data.pool.HikariDataSourceProvider;
import org.kobol_lang.messaging.InboxMessageHandler;
import org.kobol_lang.messaging.MessageHandler;
import org.kobol_lang.messaging.MessageConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConnectionSettings;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqOutboxDispatcher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqPublisher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqSettings;
import org.kobol_lang.observe.otel.OtelObserve;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.exporter.logging.LoggingSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;

/**
 * Reference application for the enterprise capability slice.
 *
 * <p>Wiring order: database migration, one transaction owner, outbox store,
 * RabbitMQ publisher, outbox relay, idempotent consumer, and the HTTP API. No
 * Spring, no container runtime, and no hidden transaction.
 */
public final class OrderApplication implements AutoCloseable {
    private final HikariDataSourceProvider dataSource;
    private final JdbcOutboxRelay relay;
    private final MessageConsumer consumer;
    private final RabbitMqPublisher publisher;
    private final OrderHttpApi http;
    private final OpenTelemetrySdk openTelemetry;

    private OrderApplication(
        HikariDataSourceProvider dataSource,
        JdbcOutboxRelay relay,
        MessageConsumer consumer,
        RabbitMqPublisher publisher,
        OrderHttpApi http,
        OpenTelemetrySdk openTelemetry
    ) {
        this.dataSource = dataSource;
        this.relay = relay;
        this.consumer = consumer;
        this.publisher = publisher;
        this.http = http;
        this.openTelemetry = openTelemetry;
    }

    public static void main(String[] args) throws Exception {
        OrderConfiguration configuration = OrderConfiguration.fromEnvironment(System.getenv());
        OrderApplication application = start(configuration);
        Runtime.getRuntime().addShutdownHook(new Thread(application::close, "orders-shutdown"));
        System.out.println("Order service listening on port " + application.http.port());
        new CountDownLatch(1).await();
    }

    /** Builds the whole slice from explicit configuration. */
    public static OrderApplication start(OrderConfiguration configuration) throws Exception {
        HikariDataSourceProvider dataSource = KobolAdapterBridge.pool(configuration);
        DatabaseMigrator.migrate(dataSource.dataSource());

        TransactionRuntime transactions = KobolAdapterBridge.transactions(dataSource);
        JdbcOutboxStore outbox = KobolAdapterBridge.outbox();

        RabbitMqSettings messaging = KobolAdapterBridge.rabbit(configuration);
        RabbitMqPublisher publisher = KobolAdapterBridge.publisher(messaging);
        JdbcOutboxRelay relay = KobolAdapterBridge.relay(transactions, outbox, publisher);

        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(LoggingSpanExporter.create()))
            .build();
        SdkMeterProvider meterProvider = SdkMeterProvider.builder().build();
        OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setTracerProvider(tracerProvider)
            .setMeterProvider(meterProvider)
            .build();
        OtelObserve observe = OtelObserve.from(openTelemetry, "orders-service");

        JsonCodec json = new JsonCodec();
        OrderRepository repository = new OrderRepository();
        OrderService service = new OrderService(
            transactions,
            repository,
            outbox,
            json,
            observe.tracer(),
            Instant::now
        );
        OrderEventConsumer projection = new OrderEventConsumer(
            repository,
            json,
            observe.tracer(),
            Instant::now
        );
        MessageHandler handler = new InboxMessageHandler(transactions, KobolAdapterBridge.inbox(), projection);
        MessageConsumer consumer = KobolAdapterBridge.consumer(messaging);

        TokenValidator tokenValidator = OrderHttpApi.tokenValidator(configuration);
        OrderApiDocumentation openApi = new OrderApiDocumentation();
        relay.start();
        consumer.start(handler);
        OrderHttpApi http = OrderHttpApi.start(
            configuration.httpPort(),
            service,
            json,
            tokenValidator,
            OrderHttpApi.corsPolicy(configuration),
            openApi
        );
        return new OrderApplication(dataSource, relay, consumer, publisher, http, openTelemetry);
    }

    public int port() {
        return http.port();
    }

    /** Stops resources in reverse dependency order. Safe to call twice. */
    @Override
    public void close() {
        http.close();
        consumer.close();
        relay.close();
        publisher.close();
        openTelemetry.close();
        dataSource.close();
    }

    /** Exposed for tests that need direct access to the OpenTelemetry instance. */
    public OpenTelemetry openTelemetry() {
        return openTelemetry;
    }
}
