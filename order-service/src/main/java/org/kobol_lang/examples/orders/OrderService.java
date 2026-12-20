package org.kobol_lang.examples.orders;

import org.kobol_lang.data.OutboxMessage;
import org.kobol_lang.data.OutboxStore;
import org.kobol_lang.data.TransactionOptions;
import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcOperations;
import org.kobol_lang.observe.Correlation;
import org.kobol_lang.observe.CorrelationId;
import org.kobol_lang.observe.Span;
import org.kobol_lang.observe.SpanKind;
import org.kobol_lang.observe.SpanStatus;
import org.kobol_lang.observe.Tracer;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Creates orders and their outbox events in one transaction.
 *
 * <p>{@link TransactionRuntime} is the only transaction owner. The order row and
 * the outbox row commit together or not at all. Delivery happens later through
 * the outbox relay.
 */
public final class OrderService {
    private final TransactionRuntime transactions;
    private final OrderRepository repository;
    private final OutboxStore outbox;
    private final JsonCodec json;
    private final Tracer tracer;
    private final Supplier<Instant> clock;
    private final JdbcOperations operations;

    public OrderService(
        TransactionRuntime transactions,
        OrderRepository repository,
        OutboxStore outbox,
        JsonCodec json,
        Tracer tracer,
        Supplier<Instant> clock
    ) {
        this.transactions = Objects.requireNonNull(transactions, "Transaction runtime is required");
        this.repository = Objects.requireNonNull(repository, "Order repository is required");
        this.outbox = Objects.requireNonNull(outbox, "Outbox store is required");
        this.json = Objects.requireNonNull(json, "JSON codec is required");
        this.tracer = Objects.requireNonNull(tracer, "Tracer is required");
        this.clock = Objects.requireNonNull(clock, "Clock is required");
        this.operations = new JdbcOperations();
    }

    /**
     * Validates, inserts the order, and appends the outbox event in one transaction.
     *
     * @throws InvalidOrderException when the request is invalid
     */
    @SuppressWarnings("try")
    public Order create(OrderRequest request, CorrelationId correlationId) {
        Objects.requireNonNull(correlationId, "Correlation id is required");
        try (Correlation.Scope scope = Correlation.open(correlationId)) {
            Span span = tracer.startSpan("orders.create", SpanKind.SERVER);
            try {
                OrderValidation.validate(request);
                span.setAttribute("order.customer_id", request.customerId());
                span.setAttribute("order.sku", request.sku());
                Order order = new Order(
                    UUID.randomUUID(),
                    request.customerId(),
                    request.sku(),
                    request.quantity(),
                    request.unitPriceCents(),
                    OrderValidation.totalCents(request),
                    clock.get()
                );
                KobolOrderBridge.persist(transactions, operations, outbox, order, message(order, correlationId));
                span.setAttribute("order.id", order.id().toString());
                span.setStatus(SpanStatus.OK);
                return order;
            } catch (RuntimeException failure) {
                span.setStatus(SpanStatus.ERROR);
                span.recordException(failure);
                throw failure;
            } finally {
                span.end();
            }
        }
    }

    /** Reads one order in a read-only transaction. */
    public Optional<Order> find(UUID id) {
        Objects.requireNonNull(id, "Order id is required");
        return transactions.execute(
            TransactionOptions.builder().name("orders.find").readOnly(true).build(),
            unitOfWork -> repository.find(unitOfWork, id)
        );
    }

    /** Returns {@code true} when the application can reach its database. */
    public boolean healthy() {
        try {
            return transactions.execute(
                TransactionOptions.builder().name("orders.health").readOnly(true).build(),
                repository::ping
            );
        } catch (RuntimeException failure) {
            return false;
        }
    }

    private OutboxMessage message(Order order, CorrelationId correlationId) {
        OrderEvent event = OrderEvent.from(order);
        return OutboxMessage.builder(
                order.id().toString(),
                OrderMessaging.EXCHANGE,
                json.bytes(event),
                order.createdAt()
            )
            .key(OrderMessaging.ROUTING_KEY)
            .contentType(OrderMessaging.CONTENT_TYPE)
            .headers(Map.of(OrderMessaging.EVENT_TYPE_HEADER, OrderMessaging.EVENT_TYPE))
            .correlationId(correlationId.value())
            .aggregate("order", order.id().toString(), 1L)
            .build();
    }
}
