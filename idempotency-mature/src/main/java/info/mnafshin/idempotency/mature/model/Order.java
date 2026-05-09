package info.mnafshin.idempotency.mature.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Order(
        UUID id,
        UUID tenantId,
        String idempotencyKey,
        UUID customerId,
        BigDecimal amount,
        Instant createdAt
) {
}

