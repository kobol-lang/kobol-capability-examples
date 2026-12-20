package org.kobol_lang.examples.orders;

import org.kobol_lang.data.UnitOfWork;
import org.kobol_lang.data.jdbc.JdbcOperations;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** JDBC reads and writes for orders and the projection table. */
public final class OrderRepository {
    private final JdbcOperations jdbc = new JdbcOperations();

    /** Inserts one order inside the caller's transaction. */
    public void insert(UnitOfWork unitOfWork, Order order) {
        jdbc.update(
            unitOfWork,
            "INSERT INTO orders ("
                + "id, customer_id, sku, quantity, unit_price_cents, total_cents, created_at"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?)",
            order.id(),
            order.customerId(),
            order.sku(),
            order.quantity(),
            order.unitPriceCents(),
            order.totalCents(),
            Timestamp.from(order.createdAt())
        );
    }

    /** Finds one order inside the caller's transaction. */
    public Optional<Order> find(UnitOfWork unitOfWork, UUID id) {
        return jdbc.queryOptional(
            unitOfWork,
            "SELECT id, customer_id, sku, quantity, unit_price_cents, total_cents, created_at"
                + " FROM orders WHERE id = ?",
            OrderRepository::mapOrder,
            id
        );
    }

    /** Writes the idempotent consumer projection inside the inbox transaction. */
    public void insertProjection(UnitOfWork unitOfWork, OrderEvent event, Instant processedAt) {
        jdbc.update(
            unitOfWork,
            "INSERT INTO processed_orders ("
                + "order_id, customer_id, sku, quantity, total_cents, processed_at"
                + ") VALUES (?, ?, ?, ?, ?, ?)",
            event.orderId(),
            event.customerId(),
            event.sku(),
            event.quantity(),
            event.totalCents(),
            Timestamp.from(processedAt)
        );
    }

    /** Returns {@code true} when the database answers a trivial query. */
    public boolean ping(UnitOfWork unitOfWork) {
        return jdbc.count(unitOfWork, "SELECT 1") == 1L;
    }

    private static Order mapOrder(ResultSet resultSet) throws SQLException {
        return new Order(
            resultSet.getObject("id", UUID.class),
            resultSet.getString("customer_id"),
            resultSet.getString("sku"),
            resultSet.getInt("quantity"),
            resultSet.getLong("unit_price_cents"),
            resultSet.getLong("total_cents"),
            resultSet.getTimestamp("created_at").toInstant()
        );
    }
}
