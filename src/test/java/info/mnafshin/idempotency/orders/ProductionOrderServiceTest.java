package info.mnafshin.idempotency.orders;

import info.mnafshin.idempotency.orders.api.CreateOrderRequest;
import info.mnafshin.idempotency.orders.service.IdempotencyConflictException;
import info.mnafshin.idempotency.orders.service.IdempotentOrderService;
import info.mnafshin.idempotency.orders.service.ProductionOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class ProductionOrderServiceTest {

    @Autowired
    private ProductionOrderService productionOrderService;

    @Test
    void productionModeReplaysSameTenantKeyAndPayload() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(19.99));

        IdempotentOrderService.OrderResult first = productionOrderService.createOrReplay(tenantId, idempotencyKey, request);
        IdempotentOrderService.OrderResult second = productionOrderService.createOrReplay(tenantId, idempotencyKey, request);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.order().id()).isEqualTo(first.order().id());
    }

    @Test
    void productionModeRejectsPayloadChangeForSameTenantAndKey() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest firstRequest = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(20.00));
        CreateOrderRequest changedRequest = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(20.00));

        productionOrderService.createOrReplay(tenantId, idempotencyKey, firstRequest);

        assertThatThrownBy(() -> productionOrderService.createOrReplay(tenantId, idempotencyKey, changedRequest))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void productionModeIsTenantScopedForSameIdempotencyKey() {
        String idempotencyKey = "shared-key";
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(12.34));

        IdempotentOrderService.OrderResult tenantA = productionOrderService.createOrReplay(UUID.randomUUID().toString(), idempotencyKey, request);
        IdempotentOrderService.OrderResult tenantB = productionOrderService.createOrReplay(UUID.randomUUID().toString(), idempotencyKey, request);

        assertThat(tenantA.order().id()).isNotEqualTo(tenantB.order().id());
    }
}

