package info.mnafshin.idempotency.easy.service;

import info.mnafshin.idempotency.easy.api.CreateOrderRequest;
import info.mnafshin.idempotency.easy.model.Order;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class EasyOrderService {

    private final ConcurrentHashMap<String, Order> ordersByIdempotencyKey = new ConcurrentHashMap<>();

    public OrderResult createOrReplay(String idempotencyKey, CreateOrderRequest request) {
        Order existing = ordersByIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            return new OrderResult(existing, true);
        }

        Order candidate = new Order(
                UUID.randomUUID(),
                idempotencyKey,
                request.customerId(),
                request.amount(),
                Instant.now()
        );

        Order winner = ordersByIdempotencyKey.putIfAbsent(idempotencyKey, candidate);
        if (winner != null) {
            return new OrderResult(winner, true);
        }
        return new OrderResult(candidate, false);
    }

    public record OrderResult(Order order, boolean replayed) {
    }
}

