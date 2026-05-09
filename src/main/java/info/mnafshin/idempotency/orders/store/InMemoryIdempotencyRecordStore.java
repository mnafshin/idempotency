package info.mnafshin.idempotency.orders.store;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(prefix = "idempotency.store", name = "type", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryIdempotencyRecordStore implements IdempotencyRecordStore {

    private final ConcurrentHashMap<String, ExpiringStoredOrder> store = new ConcurrentHashMap<>();

    @Override
    public StoredOrder get(String dedupKey) {
        ExpiringStoredOrder value = store.get(dedupKey);
        if (value == null) {
            return null;
        }
        if (value.expiresAt().isBefore(Instant.now())) {
            store.remove(dedupKey, value);
            return null;
        }
        return value.storedOrder();
    }

    @Override
    public boolean putIfAbsent(String dedupKey, StoredOrder value, Duration ttl) {
        Instant expiresAt = Instant.now().plus(ttl);
        ExpiringStoredOrder candidate = new ExpiringStoredOrder(value, expiresAt);
        ExpiringStoredOrder winner = store.compute(dedupKey, (key, existing) -> {
            if (existing == null || existing.expiresAt().isBefore(Instant.now())) {
                return candidate;
            }
            return existing;
        });
        return winner == candidate;
    }

    private record ExpiringStoredOrder(StoredOrder storedOrder, Instant expiresAt) {
    }
}

