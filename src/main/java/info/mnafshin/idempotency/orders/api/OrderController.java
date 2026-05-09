package info.mnafshin.idempotency.orders.api;

import info.mnafshin.idempotency.orders.service.IdempotentOrderService;
import info.mnafshin.idempotency.orders.service.IdempotencyConflictException;
import info.mnafshin.idempotency.orders.service.ProductionOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@Validated
public class OrderController {

    private final IdempotentOrderService orderService;
    private final ProductionOrderService productionOrderService;

    public OrderController(IdempotentOrderService orderService, ProductionOrderService productionOrderService) {
        this.orderService = orderService;
        this.productionOrderService = productionOrderService;
    }

    @PostMapping("/easy")
    public ResponseEntity<OrderResponse> createOrderEasy(
            @RequestHeader("Idempotency-Key")
            @NotBlank
            @Size(max = 255)
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        IdempotentOrderService.OrderResult result = orderService.createOrReplayEasy(idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(OrderResponse.from(result.order()));
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader("X-Tenant-ID")
            @NotBlank
            @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "X-Tenant-ID must be a UUID")
            String tenantId,
            @RequestHeader("Idempotency-Key")
            @NotBlank
            @Size(max = 255)
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        IdempotentOrderService.OrderResult result = orderService.createOrReplayMature(tenantId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(OrderResponse.from(result.order()));
    }

    @PostMapping("/mature")
    public ResponseEntity<OrderResponse> createOrderMature(
            @RequestHeader("X-Tenant-ID")
            @NotBlank
            @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "X-Tenant-ID must be a UUID")
            String tenantId,
            @RequestHeader("Idempotency-Key")
            @NotBlank
            @Size(max = 255)
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        return createOrder(tenantId, idempotencyKey, request);
    }

    @PostMapping("/production")
    public ResponseEntity<OrderResponse> createOrderProduction(
            @RequestHeader("X-Tenant-ID")
            @NotBlank
            @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "X-Tenant-ID must be a UUID")
            String tenantId,
            @RequestHeader("Idempotency-Key")
            @NotBlank
            @Size(max = 255)
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        IdempotentOrderService.OrderResult result = productionOrderService.createOrReplay(tenantId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(OrderResponse.from(result.order()));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ProblemDetail> handleIdempotencyConflict(IdempotencyConflictException ex) {
        ProblemDetail detail = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        detail.setTitle("Idempotency conflict");
        detail.setDetail(ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(detail);
    }
}

