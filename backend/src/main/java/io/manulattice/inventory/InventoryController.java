package io.manulattice.inventory;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}/inventory")
class InventoryController {
    private final InventoryService stock;

    InventoryController(InventoryService stock) {
        this.stock = stock;
    }

    @GetMapping("/balances")
    Object balances(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                    @RequestParam(required = false) @Pattern(regexp = "PENDING_INSPECTION|RELEASED|ISOLATED|SPLIT|REVERSED|SCRAPPED") String state,
                    @RequestParam(required = false) UUID locationId, @RequestParam(defaultValue = "0") @Min(0) int offset,
                    @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
                    @RequestParam(defaultValue = "") @Size(max = 100) String q,
                    @RequestParam(required = false) UUID workId, @RequestParam(required = false) UUID lotId,
                    @RequestParam(defaultValue = "false") boolean availableOnly,
                    @RequestParam(defaultValue = "false") boolean spareOnly) {
        return stock.balances(factory,UUID.fromString(actor),state,locationId,offset,size,q.strip(),workId,lotId,availableOnly,spareOnly);
    }

    @GetMapping("/lots/{id}")
    Object lot(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
               @RequestParam(defaultValue = "0") @Min(0) int offset,@RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return stock.lot(factory,UUID.fromString(actor),id,offset,size);
    }

    @PostMapping("/transfers")
    Object transfer(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                    @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody Transfer input,HttpServletRequest request) {
        return stock.transfer(factory,UUID.fromString(actor),key,input,ApiError.requestId(request));
    }

    @PostMapping("/transfers/{id}/reverse")
    Object reverse(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                   @RequestHeader("Idempotency-Key") UUID key,HttpServletRequest request) {
        return stock.reverseTransfer(factory,UUID.fromString(actor),id,key,ApiError.requestId(request));
    }

    @GetMapping("/counts")
    Object counts(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                  @RequestParam(defaultValue = "0") @Min(0) int offset,@RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
                  @RequestParam(required = false) UUID id) {
        return stock.counts(factory,UUID.fromString(actor),id,offset,size);
    }

    @PostMapping("/counts")
    Object count(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                 @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody Count input,HttpServletRequest request) {
        return stock.count(factory,UUID.fromString(actor),key,input,ApiError.requestId(request));
    }

    @PostMapping("/counts/{id}/{action:approve|return}")
    Object decide(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,@PathVariable UUID id,
                  @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,
                  @Valid @RequestBody Decision input,HttpServletRequest request) {
        return stock.decideCount(factory,UUID.fromString(actor),id,key,input,action.equals("approve"),ApiError.requestId(request));
    }

    record Transfer(@NotNull UUID lotId,@NotNull UUID sourceId,@NotNull UUID destinationId,@NotNull @Size(max=19) String quantity) {}
    record Count(@NotNull UUID lotId,@NotNull UUID locationId,@Min(1) long version,@NotNull @Size(max=19) String observed) {}
    record Decision(@Min(1) long version,@Size(max=500) String reason) {}
}
