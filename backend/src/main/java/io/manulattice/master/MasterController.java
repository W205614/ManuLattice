package io.manulattice.master;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}/master")
class MasterController {
    private final MasterData master;

    MasterController(MasterData master) {
        this.master = master;
    }

    @GetMapping("/{catalog:materials|warehouses|locations|suppliers}")
    Object catalog(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                   @PathVariable MasterData.Catalog catalog, @RequestParam(defaultValue = "0") @Min(0) int offset,
                   @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
                   @RequestParam(defaultValue = "") @Size(max = 100) String q, @RequestParam(required = false) UUID id) {
        return master.list(factory, UUID.fromString(actor), catalog, offset, size, q.strip(), id);
    }

    @PostMapping("/{catalog:materials|warehouses|locations|suppliers}")
    Object add(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
               @PathVariable MasterData.Catalog catalog, @Valid @RequestBody CatalogEntry body, HttpServletRequest request) {
        return master.save(factory, UUID.fromString(actor), catalog, null, body, ApiError.requestId(request));
    }

    @PutMapping("/{catalog:materials|warehouses|locations|suppliers}/{id}")
    Object edit(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                @PathVariable MasterData.Catalog catalog, @PathVariable UUID id,
                @Valid @RequestBody CatalogEntry body, HttpServletRequest request) {
        return master.save(factory, UUID.fromString(actor), catalog, id, body, ApiError.requestId(request));
    }

    @GetMapping("/specs")
    Object specs(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                 @RequestParam(defaultValue = "0") @Min(0) int offset, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return master.specs(factory, UUID.fromString(actor), offset, size);
    }

    @PostMapping("/specs")
    Object addSpec(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                   @Valid @RequestBody SpecEntry body, HttpServletRequest request) {
        return master.createSpec(factory, UUID.fromString(actor), body, ApiError.requestId(request));
    }

    @PutMapping("/specs/{id}")
    Object editSpec(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                    @PathVariable UUID id, @Valid @RequestBody SpecChange body, HttpServletRequest request) {
        return master.changeSpec(factory, UUID.fromString(actor), id, body.version(), "edit", body.criteria().trim(),
                ApiError.requestId(request));
    }

    @PostMapping("/specs/{id}/{operation:publish|disable}")
    Object transition(@AuthenticationPrincipal(expression = "username") String actor, @PathVariable UUID factory,
                      @PathVariable UUID id, @PathVariable String operation,
                      @Valid @RequestBody Version body, HttpServletRequest request) {
        return master.changeSpec(factory, UUID.fromString(actor), id, body.version(), operation, null, ApiError.requestId(request));
    }

    record CatalogEntry(@NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9_.-]{0,31}") String code,
                        @NotBlank @Size(max = 100) String name, @Size(max = 24) String unit, UUID warehouseId) {}
    record SpecEntry(@NotNull UUID materialId, @NotBlank @Size(max = 2000) String criteria) {}
    record SpecChange(@Min(1) long version, @NotBlank @Size(max = 2000) String criteria) {}
    record Version(@Min(1) long version) {}
}
