package info.mnafshin.idempotency.mature.service;

import info.mnafshin.idempotency.mature.api.CreateOrderRequest;
import info.mnafshin.idempotency.mature.model.Order;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MatureOrderService {

    private final ConcurrentHashMap<String, StoredOrder> ordersByDedupKey = new ConcurrentHashMap<>();

    public OrderResult createOrReplay(String tenantId, String idempotencyKey, CreateOrderRequest request) {
        UUID tenantUuid = UUID.fromString(tenantId);
        String dedupKey = tenantUuid + ":" + idempotencyKey;
        String requestFingerprint = buildFingerprint(request);

        StoredOrder existing = ordersByDedupKey.get(dedupKey);
        if (existing != null) {
            verifyFingerprint(existing.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
            return new OrderResult(existing.order(), true);
        }

        Order candidate = new Order(
                UUID.randomUUID(),
                tenantUuid,
                idempotencyKey,
                request.customerId(),
                request.amount(),
                Instant.now()
        );
        StoredOrder candidateStored = new StoredOrder(candidate, requestFingerprint);

        StoredOrder winner = ordersByDedupKey.putIfAbsent(dedupKey, candidateStored);
        if (winner != null) {
            verifyFingerprint(winner.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
            return new OrderResult(winner.order(), true);
        }
        return new OrderResult(candidate, false);
    }

    private String buildFingerprint(CreateOrderRequest request) {
        BigDecimal normalizedAmount = request.amount().stripTrailingZeros();
        return request.customerId() + "|" + normalizedAmount.toPlainString();
    }

    //todo needs to be caught, or using Advice to handle it
    private void verifyFingerprint(String stored, String incoming, String tenantId, String idempotencyKey) {
        if (!stored.equals(incoming)) {
            throw new IdempotencyConflictException(
                    "Idempotency key '%s' for tenant '%s' was already used with a different payload"
                            .formatted(idempotencyKey, tenantId)
            );
        }
    }

    private record StoredOrder(Order order, String requestFingerprint) {
    }

    public record OrderResult(Order order, boolean replayed) {
    }
}

