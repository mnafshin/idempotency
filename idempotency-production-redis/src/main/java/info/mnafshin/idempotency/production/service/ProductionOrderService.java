package info.mnafshin.idempotency.production.service;

import info.mnafshin.idempotency.production.api.CreateOrderRequest;
import info.mnafshin.idempotency.production.model.Order;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Plain order factory. Idempotency is fully owned by {@link info.mnafshin.idempotency.production.filter.IdempotencyFilter}.
 * This service always creates a new order — the filter ensures it is only ever called once per idempotency key.
 */
@Service
public class ProductionOrderService {

    public Order createOrder(String tenantId, String idempotencyKey, CreateOrderRequest request) {
        return new Order(
                UUID.randomUUID(),
                UUID.fromString(tenantId),
                idempotencyKey,
                request.customerId(),
                request.amount(),
                "pending",
                Instant.now()
        );
    }
}


