package info.mnafshin.idempotency.orders;

import info.mnafshin.idempotency.orders.api.CreateOrderRequest;
import info.mnafshin.idempotency.orders.service.IdempotentOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class IdempotentOrderServiceConcurrencyTest {

    @Autowired
    private IdempotentOrderService orderService;

    @Test
    void concurrentCallsWithSameKeyCreateExactlyOneOrder() throws InterruptedException {
        int concurrency = 100;
        String tenantId = UUID.randomUUID().toString();
        String idempotencyKey = "concurrent-order";
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(42.75));

        Set<UUID> orderIds = ConcurrentHashMap.newKeySet();
        CountDownLatch latch = new CountDownLatch(concurrency);
        ExecutorService executor = Executors.newFixedThreadPool(16);

        try {
            for (int i = 0; i < concurrency; i++) {
                executor.submit(() -> {
                    try {
                        IdempotentOrderService.OrderResult result = orderService.createOrReplayMature(tenantId, idempotencyKey, request);
                        orderIds.add(result.order().id());
                    } finally {
                        latch.countDown();
                    }
                });
            }

            boolean completed = latch.await(10, TimeUnit.SECONDS);
            assertThat(completed).isTrue();
            assertThat(orderIds).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }
}

