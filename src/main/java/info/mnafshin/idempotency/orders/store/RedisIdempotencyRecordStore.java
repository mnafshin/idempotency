package info.mnafshin.idempotency.orders.store;

import info.mnafshin.idempotency.orders.model.Order;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "idempotency.store", name = "type", havingValue = "redis")
public class RedisIdempotencyRecordStore implements IdempotencyRecordStore {

    private final StringRedisTemplate redisTemplate;

    public RedisIdempotencyRecordStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public StoredOrder get(String dedupKey) {
        String encoded = redisTemplate.opsForValue().get(dedupKey);
        if (encoded == null) {
            return null;
        }
        return decode(encoded);
    }

    @Override
    public boolean putIfAbsent(String dedupKey, StoredOrder value, Duration ttl) {
        Boolean created = redisTemplate.opsForValue().setIfAbsent(dedupKey, encode(value), ttl);
        return Boolean.TRUE.equals(created);
    }

    private String encode(StoredOrder value) {
        Order order = value.order();
        return String.join("|",
                b64(order.id().toString()),
                b64(order.tenantId().toString()),
                b64(order.idempotencyKey()),
                b64(order.customerId().toString()),
                b64(order.amount().toPlainString()),
                b64(order.status()),
                b64(order.createdAt().toString()),
                b64(value.requestFingerprint())
        );
    }

    private StoredOrder decode(String value) {
        String[] parts = value.split("\\|", -1);
        if (parts.length != 8) {
            throw new IllegalStateException("Malformed idempotency record in Redis");
        }

        Order order = new Order(
                UUID.fromString(unb64(parts[0])),
                UUID.fromString(unb64(parts[1])),
                unb64(parts[2]),
                UUID.fromString(unb64(parts[3])),
                new BigDecimal(unb64(parts[4])),
                unb64(parts[5]),
                Instant.parse(unb64(parts[6]))
        );

        return new StoredOrder(order, unb64(parts[7]));
    }

    private String b64(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private String unb64(String value) {
        byte[] decoded = Base64.getUrlDecoder().decode(value);
        return new String(decoded, StandardCharsets.UTF_8);
    }
}

