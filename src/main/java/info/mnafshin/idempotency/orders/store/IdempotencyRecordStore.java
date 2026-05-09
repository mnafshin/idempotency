package info.mnafshin.idempotency.orders.store;

import info.mnafshin.idempotency.orders.model.Order;

import java.time.Duration;

public interface IdempotencyRecordStore {

    StoredOrder get(String dedupKey);

    boolean putIfAbsent(String dedupKey, StoredOrder value, Duration ttl);

    record StoredOrder(Order order, String requestFingerprint) {
    }
}

