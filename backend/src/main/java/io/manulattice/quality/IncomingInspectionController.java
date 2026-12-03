package io.manulattice.quality;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}/inspections")
class IncomingInspectionController {
    private final IncomingInspectionService inspections;

    IncomingInspectionController(IncomingInspectionService inspections) {
        this.inspections = inspections;
    }

    @GetMapping
    Object list(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                @RequestParam(defaultValue = "false") boolean pendingOnly,
                @RequestParam(defaultValue = "0") @Min(0) int offset, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return inspections.list(factory,UUID.fromString(actor),pendingOnly,offset,size);
    }

    @GetMapping("/{id}")
    Object detail(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id) {
        return inspections.detail(factory,UUID.fromString(actor),id);
    }

    @PostMapping("/{id}/{action:save|submit}")
    Object enter(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                 @PathVariable String action, @RequestHeader("Idempotency-Key") UUID key,
                 @Valid @RequestBody Result body, HttpServletRequest request) {
        return inspections.enter(factory,UUID.fromString(actor),id,key,body,action.equals("submit"),ApiError.requestId(request));
    }

    @PostMapping("/{id}/{action:approve|return}")
    Object decide(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory, @PathVariable UUID id,
                  @PathVariable String action, @RequestHeader("Idempotency-Key") UUID key,
                  @Valid @RequestBody Decision body, HttpServletRequest request) {
        return inspections.decide(factory,UUID.fromString(actor),id,key,body,action.equals("approve"),ApiError.requestId(request));
    }

    record Result(@Min(1) long version, @NotNull @Size(max = 19) String released, @NotNull @Size(max = 19) String isolated,
                  @NotBlank @Size(max = 2000) String evidence) {}
    record Decision(@Min(1) long version, @Size(max = 500) String reason) {}
}
