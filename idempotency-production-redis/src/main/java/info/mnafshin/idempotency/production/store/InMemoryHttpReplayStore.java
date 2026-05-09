package info.mnafshin.idempotency.production.store;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(prefix = "idempotency.store", name = "type", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryHttpReplayStore implements HttpReplayStore {

    private final ConcurrentHashMap<String, Expiring> store = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> locks = new ConcurrentHashMap<>();

    @Override
    public HttpReplayRecord get(String cacheKey) {
        Expiring entry = store.get(cacheKey);
        if (entry == null) return null;
        if (entry.expiresAt().isBefore(Instant.now())) {
            store.remove(cacheKey, entry);
            return null;
        }
        return entry.record();
    }

    @Override
    public boolean putIfAbsent(String cacheKey, HttpReplayRecord record, Duration ttl) {
        Expiring candidate = new Expiring(record, Instant.now().plus(ttl));
        Expiring winner = store.compute(cacheKey, (key, existing) -> {
            if (existing == null || existing.expiresAt().isBefore(Instant.now())) {
                return candidate;
            }
            return existing;
        });
        return winner == candidate;
    }

    @Override
    public boolean acquireLock(String lockKey, Duration ttl) {
        Instant expiry = Instant.now().plus(ttl);
        Instant existing = locks.compute(lockKey, (k, v) -> {
            if (v == null || v.isBefore(Instant.now())) {
                return expiry;
            }
            return v;
        });
        return existing == expiry;
    }

    @Override
    public void releaseLock(String lockKey) {
        locks.remove(lockKey);
    }

    @Override
    public void extendLockTtl(String lockKey, Duration ttl) {
        locks.put(lockKey, Instant.now().plus(ttl));
    }

    private record Expiring(HttpReplayRecord record, Instant expiresAt) {
    }
}

