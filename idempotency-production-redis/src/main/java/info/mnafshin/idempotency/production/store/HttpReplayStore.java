package info.mnafshin.idempotency.production.store;

import java.time.Duration;

public interface HttpReplayStore {

    HttpReplayRecord get(String dedupKey);

    boolean putIfAbsent(String dedupKey, HttpReplayRecord record, Duration ttl);

    boolean acquireLock(String lockKey, Duration ttl);

    void releaseLock(String lockKey);

    void extendLockTtl(String lockKey, Duration ttl);

    record HttpReplayRecord(
            int    statusCode,
            String contentType,
            String body,
            String requestFingerprint
    ) {}
}
