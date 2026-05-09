package info.mnafshin.idempotency.orders;

import info.mnafshin.idempotency.orders.api.CreateOrderRequest;
import info.mnafshin.idempotency.orders.service.IdempotentOrderService;
import info.mnafshin.idempotency.orders.service.IdempotencyConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class OrderControllerIdempotencyTest {

    @Autowired
    private IdempotentOrderService orderService;

    @Test
    void easyModeSameIdempotencyKeyReturnsSameOrderAndSecondCallIsReplay() {
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(99.99));

        IdempotentOrderService.OrderResult first = orderService.createOrReplayEasy(idempotencyKey, request);
        IdempotentOrderService.OrderResult second = orderService.createOrReplayEasy(idempotencyKey, request);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(first.order().id()).isEqualTo(second.order().id());
        assertThat(first.order().createdAt()).isEqualTo(second.order().createdAt());
    }

    @Test
    void matureModeSameTenantAndKeyReturnsSameOrderAndSecondCallIsReplay() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(99.99));

        IdempotentOrderService.OrderResult first = orderService.createOrReplayMature(tenantId, idempotencyKey, request);
        IdempotentOrderService.OrderResult second = orderService.createOrReplayMature(tenantId, idempotencyKey, request);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(first.order().id()).isEqualTo(second.order().id());
        assertThat(first.order().createdAt()).isEqualTo(second.order().createdAt());
    }

    @Test
    void matureModeRejectsSameTenantAndKeyWithDifferentPayload() {
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest firstRequest = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(10.50));
        CreateOrderRequest changedRequest = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(10.50));

        orderService.createOrReplayMature(tenantId, idempotencyKey, firstRequest);

        assertThatThrownBy(() -> orderService.createOrReplayMature(tenantId, idempotencyKey, changedRequest))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different payload");
    }
}

