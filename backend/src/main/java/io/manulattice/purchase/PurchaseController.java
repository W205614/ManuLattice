package io.manulattice.purchase;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}")
class PurchaseController {
    private final PurchaseService purchase;
    private final ReceivingService receiving;

    PurchaseController(PurchaseService purchase, ReceivingService receiving) {
        this.purchase = purchase; this.receiving = receiving;
    }

    @GetMapping("/purchase-applications")
    Object applications(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                        @RequestParam(defaultValue = "false") boolean pendingOnly,
                        @RequestParam(defaultValue = "0") @Min(0) int offset,
                        @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return purchase.applications(factory, UUID.fromString(actor), pendingOnly, offset, size);
    }

    @GetMapping("/purchase-applications/{id}")
    Object application(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id) {
        return purchase.application(factory, UUID.fromString(actor), id);
    }

    @PostMapping("/purchase-applications")
    Object create(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                  @Valid @RequestBody Application input, HttpServletRequest request) {
        return purchase.save(factory, UUID.fromString(actor), null, 0, input, ApiError.requestId(request));
    }

    @PutMapping("/purchase-applications/{id}")
    Object update(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                  @Valid @RequestBody EditApplication input, HttpServletRequest request) {
        return purchase.save(factory, UUID.fromString(actor), id, input.version(), input.application(), ApiError.requestId(request));
    }

    @PostMapping("/purchase-applications/{id}/{action:submit|approve|return|order}")
    Object applicationAction(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                             @PathVariable UUID id, @PathVariable String action, @RequestHeader("Idempotency-Key") UUID key,
                             @Valid @RequestBody Decision input, HttpServletRequest request) {
        return purchase.applicationAction(factory, UUID.fromString(actor), id, action, key, input, ApiError.requestId(request));
    }

    @GetMapping("/purchase-orders")
    Object orders(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                  @RequestParam(defaultValue = "0") @Min(0) int offset, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return purchase.orders(factory, UUID.fromString(actor), offset, size);
    }

    @GetMapping("/purchase-orders/{id}")
    Object order(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id) {
        return purchase.order(factory, UUID.fromString(actor), id);
    }

    @PostMapping("/purchase-orders/{id}/{action:send|close}")
    Object orderAction(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                       @PathVariable String action, @RequestHeader("Idempotency-Key") UUID key,
                       @Valid @RequestBody Decision input, HttpServletRequest request) {
        return purchase.orderAction(factory, UUID.fromString(actor), id, action, key, input, ApiError.requestId(request));
    }

    @PostMapping("/purchase-orders/{id}/receipts")
    Object receive(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                   @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Delivery input, HttpServletRequest request) {
        return receiving.receive(factory, UUID.fromString(actor), id, key, input, ApiError.requestId(request));
    }

    @PostMapping("/receipts/{id}/reverse")
    Object reverse(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                   @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Decision input, HttpServletRequest request) {
        return receiving.reverse(factory, UUID.fromString(actor), id, key, input, ApiError.requestId(request));
    }

    record Application(@NotNull UUID supplierId, UUID demandLineId, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
                       @NotBlank @Size(max = 500) String reason, @NotEmpty @Size(max = 100) List<@NotNull @Valid ApplicationLine> lines) {}
    record ApplicationLine(@NotNull UUID materialId, @NotNull @Size(max = 19) String quantity,
                           @NotNull @Size(max = 21) String unitPrice) {}
    record EditApplication(@Min(1) long version, @NotNull @Valid Application application) {}
    record Decision(@Min(1) long version, @Size(max = 500) String reason) {}
    record Delivery(@Min(1) long version, @NotEmpty @Size(max = 100) List<@NotNull @Valid DeliveryLine> lines) {}
    record DeliveryLine(@NotNull UUID orderLineId, @NotNull UUID locationId, @NotBlank @Size(max = 100) String supplierLot,
                        @NotNull @Size(max = 19) String quantity) {}
}
