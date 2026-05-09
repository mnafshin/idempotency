package info.mnafshin.idempotency.easy;

import info.mnafshin.idempotency.easy.api.CreateOrderRequest;
import info.mnafshin.idempotency.easy.service.EasyOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class EasyOrderServiceTest {

    @Autowired
    private EasyOrderService easyOrderService;

    @Test
    void sameIdempotencyKeyReplaysSameOrder() {
        String idempotencyKey = UUID.randomUUID().toString();
        CreateOrderRequest request = new CreateOrderRequest(UUID.randomUUID(), BigDecimal.valueOf(45.10));

        EasyOrderService.OrderResult first = easyOrderService.createOrReplay(idempotencyKey, request);
        EasyOrderService.OrderResult second = easyOrderService.createOrReplay(idempotencyKey, request);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(first.order().id()).isEqualTo(second.order().id());
    }
}

