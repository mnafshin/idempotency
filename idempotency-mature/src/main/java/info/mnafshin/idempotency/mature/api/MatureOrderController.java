package info.mnafshin.idempotency.mature.api;

import info.mnafshin.idempotency.mature.model.Order;
import info.mnafshin.idempotency.mature.service.MatureOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
@Validated
public class MatureOrderController {

    private final MatureOrderService matureOrderService;

    public MatureOrderController(MatureOrderService matureOrderService) {
        this.matureOrderService = matureOrderService;
    }

    @PostMapping
    public ResponseEntity<Order> createOrder(
            @RequestHeader("X-Tenant-ID")
            @NotBlank
            @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "X-Tenant-ID must be a UUID")
            String tenantId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        MatureOrderService.OrderResult result = matureOrderService.createOrReplay(tenantId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.order());
    }
}

