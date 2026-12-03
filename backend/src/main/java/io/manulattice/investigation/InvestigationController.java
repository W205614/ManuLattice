package io.manulattice.investigation;

import static io.manulattice.investigation.InvestigationTypes.Scenario;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}/investigations")
class InvestigationController {
    private final InvestigationService service;

    InvestigationController(InvestigationService service) { this.service=service; }

    @PostMapping
    Object investigate(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                       @Valid @RequestBody Target input,HttpServletRequest request) {
        return service.investigate(factory,UUID.fromString(actor),input.scenario(),input.targetId(),ApiError.requestId(request));
    }

    record Target(@NotNull Scenario scenario,@NotNull UUID targetId) {}
}
