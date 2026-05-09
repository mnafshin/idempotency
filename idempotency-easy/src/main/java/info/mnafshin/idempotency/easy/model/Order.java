package info.mnafshin.idempotency.easy.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Order(
        UUID id,
        String idempotencyKey,
        UUID customerId,
        BigDecimal amount,
        Instant createdAt
) {
}

