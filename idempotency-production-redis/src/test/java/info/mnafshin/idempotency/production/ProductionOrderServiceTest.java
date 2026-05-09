package info.mnafshin.idempotency.production;

import info.mnafshin.idempotency.production.api.CreateOrderRequest;
import info.mnafshin.idempotency.production.model.Order;
import info.mnafshin.idempotency.production.service.ProductionOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit-level tests for ProductionOrderService.
 * Idempotency is owned by IdempotencyFilter; the service is a plain order factory.
 */
@SpringBootTest
class ProductionOrderServiceTest {

    @Autowired
    private ProductionOrderService productionOrderService;

    @Test
    void createsOrderWithCorrectFields() {
        String tenantId       = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        UUID   customerId     = UUID.randomUUID();
        CreateOrderRequest request = new CreateOrderRequest(customerId, BigDecimal.valueOf(49.99));

        Order order = productionOrderService.createOrder(tenantId, idempotencyKey, request);

        assertThat(order.id()).isNotNull();
        assertThat(order.tenantId()).isEqualTo(UUID.fromString(tenantId));
        assertThat(order.idempotencyKey()).isEqualTo(idempotencyKey);
        assertThat(order.customerId()).isEqualTo(customerId);
        assertThat(order.amount()).isEqualByComparingTo(BigDecimal.valueOf(49.99));
        assertThat(order.status()).isEqualTo("pending");
        assertThat(order.createdAt()).isNotNull();
    }

    @Test
    void eachCallProducesDistinctOrderId() {
        String tenantId       = UUID.randomUUID().toString();
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(9.99));

        Order a = productionOrderService.createOrder(tenantId, idempotencyKey, request);
        Order b = productionOrderService.createOrder(tenantId, idempotencyKey, request);

        // Service has no dedup logic — filter prevents this from happening in practice
        assertThat(a.id()).isNotEqualTo(b.id());
    }
}
