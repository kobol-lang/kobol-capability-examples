package org.kobol_lang.examples.orders;

import org.kobol_lang.data.UnitOfWork;
import org.kobol_lang.messaging.Acknowledgement;
import org.kobol_lang.messaging.MessageEnvelope;
import org.kobol_lang.messaging.MessageWork;
import org.kobol_lang.observe.Correlation;
import org.kobol_lang.observe.CorrelationId;
import org.kobol_lang.observe.Span;
import org.kobol_lang.observe.SpanKind;
import org.kobol_lang.observe.SpanStatus;
import org.kobol_lang.observe.Tracer;

import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Projects one order event into the read model inside the inbox transaction.
 *
 * <p>The surrounding {@code InboxMessageHandler} records the message id and runs
 * this work in one transaction, so a redelivered message never duplicates the
 * projection.
 */
public final class OrderEventConsumer implements MessageWork {
    private final OrderRepository repository;
    private final JsonCodec json;
    private final Tracer tracer;
    private final Supplier<Instant> clock;

    public OrderEventConsumer(
        OrderRepository repository,
        JsonCodec json,
        Tracer tracer,
        Supplier<Instant> clock
    ) {
        this.repository = Objects.requireNonNull(repository, "Order repository is required");
        this.json = Objects.requireNonNull(json, "JSON codec is required");
        this.tracer = Objects.requireNonNull(tracer, "Tracer is required");
        this.clock = Objects.requireNonNull(clock, "Clock is required");
    }

    @Override
    @SuppressWarnings("try")
    public Acknowledgement handle(MessageEnvelope message, UnitOfWork unitOfWork) {
        CorrelationId correlationId = message.getCorrelationId() == null
            ? CorrelationId.random()
            : CorrelationId.of(message.getCorrelationId());
        try (Correlation.Scope scope = Correlation.open(correlationId)) {
            Span span = tracer.startSpan("orders.project", SpanKind.CONSUMER);
            try {
                OrderEvent event = json.read(message.getPayload(), OrderEvent.class);
                repository.insertProjection(unitOfWork, event, clock.get());
                span.setAttribute("order.id", event.orderId().toString());
                span.setAttribute("messaging.message_id", message.getId());
                span.setStatus(SpanStatus.OK);
                return Acknowledgement.ACK;
            } catch (RuntimeException failure) {
                span.setStatus(SpanStatus.ERROR);
                span.recordException(failure);
                throw failure;
            } finally {
                span.end();
            }
        }
    }
}
