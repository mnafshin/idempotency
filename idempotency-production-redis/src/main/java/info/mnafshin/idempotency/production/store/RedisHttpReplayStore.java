package info.mnafshin.idempotency.production.store;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import java.time.Duration;
/**
 * Redis-backed HTTP replay store.
 * Values are stored as plain JSON — readable in redis-cli without decoding.
 */
@Component
@ConditionalOnProperty(prefix = "idempotency.store", name = "type", havingValue = "redis")
public class RedisHttpReplayStore implements HttpReplayStore {

    // No key suffixes here — the filter builds fully qualified, namespaced keys:
    //   cache: order:idempotency:<tenantId>:<idempotencyKey>
    //   lock:  order:idempotency:lock:<tenantId>:<idempotencyKey>

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisHttpReplayStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper  = objectMapper;
    }

    @Override
    public HttpReplayRecord get(String cacheKey) {
        String raw = redisTemplate.opsForValue().get(cacheKey);
        if (raw == null) return null;
        try {
            return objectMapper.readValue(raw, HttpReplayRecord.class);
        } catch (Exception e) {
            throw new IllegalStateException("Malformed HTTP replay record in Redis for key: " + cacheKey, e);
        }
    }

    @Override
    public boolean putIfAbsent(String cacheKey, HttpReplayRecord record, Duration ttl) {
        try {
            String json = objectMapper.writeValueAsString(record);
            Boolean inserted = redisTemplate.opsForValue().setIfAbsent(cacheKey, json, ttl);
            return Boolean.TRUE.equals(inserted);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize HTTP replay record for key: " + cacheKey, e);
        }
    }

    @Override
    public boolean acquireLock(String lockKey, Duration ttl) {
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", ttl);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public void releaseLock(String lockKey) {
        try { redisTemplate.delete(lockKey); } catch (Exception ignored) {}
    }

    @Override
    public void extendLockTtl(String lockKey, Duration ttl) {
        try { redisTemplate.expire(lockKey, ttl); } catch (Exception ignored) {}
    }
}
