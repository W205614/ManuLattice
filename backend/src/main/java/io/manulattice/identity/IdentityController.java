package io.manulattice.identity;

import static io.manulattice.identity.IdentityTypes.*;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class IdentityController {
    private static final String FACTORY = "/factories/{factoryId}";
    private final IdentityService identity;

    IdentityController(IdentityService identity) {
        this.identity = identity;
    }

    @GetMapping("/session/csrf")
    Csrf csrf(CsrfToken token) {
        return new Csrf(token.getHeaderName(), token.getToken());
    }

    @GetMapping("/session/me")
    Session session(@AuthenticationPrincipal(expression = "username") String principal) {
        return identity.session(UUID.fromString(principal));
    }

    @GetMapping(FACTORY + "/workspace")
    FactoryAccess workspace(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId) {
        return identity.workspace(UUID.fromString(principal), factoryId);
    }

    @GetMapping(FACTORY + "/members")
    List<Membership> members(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId,
                             @RequestParam(defaultValue = "0") @Min(0) int offset,
                             @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return identity.members(UUID.fromString(principal), factoryId, offset, size);
    }

    @PostMapping(FACTORY + "/members")
    @ResponseStatus(HttpStatus.CREATED)
    Membership create(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId,
                      @Valid @RequestBody CreateMember command, HttpServletRequest request) {
        return identity.createMember(UUID.fromString(principal), factoryId, command.username(), command.password(),
                command.subjectType(), command.supplierId(), command.roles(), ApiError.requestId(request));
    }

    @PostMapping(FACTORY + "/members/link")
    @ResponseStatus(HttpStatus.CREATED)
    Membership link(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId,
                    @Valid @RequestBody LinkMember command, HttpServletRequest request) {
        return identity.linkMember(UUID.fromString(principal), factoryId, command.username(), command.roles(),
                ApiError.requestId(request));
    }

    @PutMapping(FACTORY + "/members/{accountId}")
    Membership change(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId,
                      @PathVariable UUID accountId, @Valid @RequestBody ChangeMember command, HttpServletRequest request) {
        return identity.changeMember(UUID.fromString(principal), factoryId, accountId, command.version(),
                command.active(), command.roles(), ApiError.requestId(request));
    }

    @GetMapping(FACTORY + "/audit")
    List<AuditEvent> audit(@AuthenticationPrincipal(expression = "username") String principal, @PathVariable UUID factoryId,
                          @RequestParam(defaultValue = "0") @Min(0) int offset,
                          @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return identity.audit(UUID.fromString(principal), factoryId, offset, size);
    }

    @GetMapping(FACTORY + "/audit/investigation-usage")
    InvestigationUsageReport investigationUsage(@AuthenticationPrincipal(expression = "username") String principal,
                                                @PathVariable UUID factoryId,
                                                @RequestParam(required = false) LocalDate from,
                                                @RequestParam(required = false) LocalDate to) {
        return identity.investigationUsage(UUID.fromString(principal), factoryId, from, to);
    }

    record Csrf(String headerName, String token) {}

    record CreateMember(@NotNull @Pattern(regexp = "[a-z][a-z0-9_.-]{2,63}") String username,
                        @NotNull @Size(max = 72) String password, @NotNull SubjectType subjectType,
                        UUID supplierId, @NotNull Set<@NotNull Role> roles) {}

    record LinkMember(@NotNull @Pattern(regexp = "[a-z][a-z0-9_.-]{2,63}") String username,
                      @NotNull Set<@NotNull Role> roles) {}

    record ChangeMember(@NotNull @Min(1) Long version, @NotNull Boolean active, @NotNull Set<@NotNull Role> roles) {}
}
