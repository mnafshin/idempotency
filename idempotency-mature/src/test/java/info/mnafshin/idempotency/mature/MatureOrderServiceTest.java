package info.mnafshin.idempotency.mature;

import info.mnafshin.idempotency.mature.api.CreateOrderRequest;
import info.mnafshin.idempotency.mature.service.IdempotencyConflictException;
import info.mnafshin.idempotency.mature.service.MatureOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class MatureOrderServiceTest {

    @Autowired
    private MatureOrderService matureOrderService;

    @Test
    void sameTenantAndKeyReplaysSameOrder() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(51.00));

        MatureOrderService.OrderResult first = matureOrderService.createOrReplay(tenantId, idempotencyKey, request);
        MatureOrderService.OrderResult second = matureOrderService.createOrReplay(tenantId, idempotencyKey, request);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(first.order().id()).isEqualTo(second.order().id());
    }

    @Test
    void sameTenantAndKeyWithDifferentPayloadThrowsConflict() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();

        matureOrderService.createOrReplay(
                tenantId,
                idempotencyKey,
                new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(10.00))
        );

        assertThatThrownBy(() -> matureOrderService.createOrReplay(
                tenantId,
                idempotencyKey,
                new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(10.00))
        )).isInstanceOf(IdempotencyConflictException.class);
    }
}

