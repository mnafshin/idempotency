package info.mnafshin.idempotency.orders.service;

import info.mnafshin.idempotency.orders.api.CreateOrderRequest;
import info.mnafshin.idempotency.orders.model.Order;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class IdempotentOrderService {

    private static final UUID EASY_MODE_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final ConcurrentHashMap<String, Order> easyOrdersByIdempotencyKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, StoredOrder> matureOrdersByDedupKey = new ConcurrentHashMap<>();

    public OrderResult createOrReplay(String tenantId, String idempotencyKey, CreateOrderRequest request) {
        return createOrReplayMature(tenantId, idempotencyKey, request);
    }

    public OrderResult createOrReplayEasy(String idempotencyKey, CreateOrderRequest request) {
        Order existing = easyOrdersByIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            return new OrderResult(existing, true);
        }

        Order candidate = buildOrder(EASY_MODE_TENANT_ID, idempotencyKey, request);
        Order winner = easyOrdersByIdempotencyKey.putIfAbsent(idempotencyKey, candidate);
        if (winner != null) {
            return new OrderResult(winner, true);
        }
        return new OrderResult(candidate, false);
    }

    public OrderResult createOrReplayMature(String tenantId, String idempotencyKey, CreateOrderRequest request) {
        UUID tenantUuid = UUID.fromString(tenantId);
        String dedupKey = buildDedupKey(tenantUuid, idempotencyKey);
        String requestFingerprint = buildRequestFingerprint(request);

        StoredOrder existing = matureOrdersByDedupKey.get(dedupKey);
        if (existing != null) {
            verifySamePayload(existing.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
            return new OrderResult(existing.order(), true);
        }

        Order candidate = buildOrder(tenantUuid, idempotencyKey, request);
        StoredOrder candidateStored = new StoredOrder(candidate, requestFingerprint);

        StoredOrder winner = matureOrdersByDedupKey.putIfAbsent(dedupKey, candidateStored);
        if (winner != null) {
            verifySamePayload(winner.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
            return new OrderResult(winner.order(), true);
        }
        return new OrderResult(candidate, false);
    }

    private Order buildOrder(UUID tenantId, String idempotencyKey, CreateOrderRequest request) {
        return new Order(
                UUID.randomUUID(),
                tenantId,
                idempotencyKey,
                request.customerId(),
                request.amount(),
                "pending",
                Instant.now()
        );
    }

    private String buildDedupKey(UUID tenantId, String idempotencyKey) {
        return tenantId + ":" + idempotencyKey;
    }

    private String buildRequestFingerprint(CreateOrderRequest request) {
        BigDecimal normalizedAmount = request.amount().stripTrailingZeros();
        return request.customerId() + "|" + normalizedAmount.toPlainString();
    }

    private void verifySamePayload(String storedFingerprint, String incomingFingerprint, String tenantId, String idempotencyKey) {
        if (!storedFingerprint.equals(incomingFingerprint)) {
            throw new IdempotencyConflictException(
                    "Idempotency key '%s' for tenant '%s' was already used with a different payload"
                            .formatted(idempotencyKey, tenantId)
            );
        }
    }

    public record OrderResult(Order order, boolean replayed) {
    }

    private record StoredOrder(Order order, String requestFingerprint) {
    }

}

