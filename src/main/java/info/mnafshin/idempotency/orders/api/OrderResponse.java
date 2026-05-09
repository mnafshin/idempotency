package info.mnafshin.idempotency.orders.api;

import info.mnafshin.idempotency.orders.model.Order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID tenantId,
        String idempotencyKey,
        UUID customerId,
        BigDecimal amount,
        String status,
        Instant createdAt
) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.id(),
                order.tenantId(),
                order.idempotencyKey(),
                order.customerId(),
                order.amount(),
                order.status(),
                order.createdAt()
        );
    }
}

