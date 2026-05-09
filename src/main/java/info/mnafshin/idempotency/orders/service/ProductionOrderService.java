package info.mnafshin.idempotency.orders.service;

import info.mnafshin.idempotency.orders.api.CreateOrderRequest;
import info.mnafshin.idempotency.orders.model.Order;
import info.mnafshin.idempotency.orders.store.IdempotencyRecordStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class ProductionOrderService {

    private final IdempotencyRecordStore recordStore;
    private final Duration recordTtl;
    private final String keyPrefix;

    public ProductionOrderService(
            IdempotencyRecordStore recordStore,
            @Value("${idempotency.store.ttl:PT24H}") Duration recordTtl,
            @Value("${idempotency.store.key-prefix:order:idempotency:}") String keyPrefix
    ) {
        this.recordStore = recordStore;
        this.recordTtl = recordTtl;
        this.keyPrefix = keyPrefix;
    }

    public IdempotentOrderService.OrderResult createOrReplay(String tenantId, String idempotencyKey, CreateOrderRequest request) {
        UUID tenantUuid = UUID.fromString(tenantId);
        String dedupKey = keyPrefix + tenantUuid + ":" + idempotencyKey;
        String requestFingerprint = buildRequestFingerprint(request);

        IdempotencyRecordStore.StoredOrder existing = recordStore.get(dedupKey);
        if (existing != null) {
            verifySamePayload(existing.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
            return new IdempotentOrderService.OrderResult(existing.order(), true);
        }

        Order candidate = new Order(
                UUID.randomUUID(),
                tenantUuid,
                idempotencyKey,
                request.customerId(),
                request.amount(),
                "pending",
                Instant.now()
        );
        IdempotencyRecordStore.StoredOrder candidateStored = new IdempotencyRecordStore.StoredOrder(candidate, requestFingerprint);

        boolean inserted = recordStore.putIfAbsent(dedupKey, candidateStored, recordTtl);
        if (inserted) {
            return new IdempotentOrderService.OrderResult(candidate, false);
        }

        IdempotencyRecordStore.StoredOrder winner = recordStore.get(dedupKey);
        if (winner == null) {
            throw new IllegalStateException("Idempotency record missing after putIfAbsent collision");
        }

        verifySamePayload(winner.requestFingerprint(), requestFingerprint, tenantId, idempotencyKey);
        return new IdempotentOrderService.OrderResult(winner.order(), true);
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
}

