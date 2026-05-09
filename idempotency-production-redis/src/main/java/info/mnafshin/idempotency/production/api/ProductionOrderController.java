package info.mnafshin.idempotency.production.api;

import info.mnafshin.idempotency.production.model.Order;
import info.mnafshin.idempotency.production.service.ProductionOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives only first-time requests — the IdempotencyFilter
 * intercepts replays and conflicts before this controller is reached.
 */
@RestController
@RequestMapping("/api/orders")
@Validated
public class ProductionOrderController {

    private final ProductionOrderService productionOrderService;

    public ProductionOrderController(ProductionOrderService productionOrderService) {
        this.productionOrderService = productionOrderService;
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
        Order order = productionOrderService.createOrder(tenantId, idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(order);
    }
}
