package io.manulattice.production;

import io.manulattice.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/factories/{factory}")
class ExecutionController {
    private final ProductionRuns runs;
    private final MaterialFlow materials;
    private final SchedulingService schedule;
    private final FinalInspectionService inspections;
    private final ManufacturingTrace trace;

    ExecutionController(ProductionRuns runs,MaterialFlow materials,SchedulingService schedule,FinalInspectionService inspections,ManufacturingTrace trace) {
        this.runs=runs;this.materials=materials;this.schedule=schedule;this.inspections=inspections;this.trace=trace;
    }

    @GetMapping("/executions/{run}")
    Object execution(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run) {
        return runs.execution(factory,UUID.fromString(actor),run);
    }

    @PostMapping("/executions/{run}/cancel")
    Object cancel(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,
                  @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody PlanningController.Decision input,HttpServletRequest request) {
        return runs.cancel(factory,UUID.fromString(actor),run,key,input.version(),ApiError.requestId(request));
    }

    @PostMapping("/executions/{run}/finish")
    Object finish(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,
                  @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody ProductionRuns.Finish input,HttpServletRequest request) {
        return runs.finish(factory,UUID.fromString(actor),run,key,input,ApiError.requestId(request));
    }

    @PostMapping("/executions/{run}/reservations")
    Object reserve(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,
                   @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody MaterialFlow.Reserve input,HttpServletRequest request) {
        return materials.reserve(factory,UUID.fromString(actor),run,key,input,ApiError.requestId(request));
    }

    @PostMapping("/executions/{run}/release-reservations")
    Object release(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,
                   @RequestHeader("Idempotency-Key") UUID key,HttpServletRequest request) {
        return materials.release(factory,UUID.fromString(actor),run,key,ApiError.requestId(request));
    }

    @PostMapping("/executions/{run}/reservations/{id}/issue")
    Object issue(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,@PathVariable UUID id,
                 @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody MaterialFlow.Quantity input,HttpServletRequest request) {
        return materials.issue(factory,UUID.fromString(actor),run,id,key,input,ApiError.requestId(request));
    }

    @PostMapping("/executions/{run}/issues/{id}/{action:consume|return}")
    Object issueAction(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID run,@PathVariable UUID id,
                       @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,
                       @Valid @RequestBody MaterialFlow.IssueChange input,HttpServletRequest request) {
        return materials.changeIssue(factory,UUID.fromString(actor),run,id,key,input,action.equals("consume"),ApiError.requestId(request));
    }

    @GetMapping("/production-steps/{step}/candidates")
    Object candidates(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID step) {
        return schedule.candidates(factory,UUID.fromString(actor),step);
    }

    @PostMapping("/production-steps/{step}/book")
    Object book(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID step,
                @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody SchedulingService.Booking input,HttpServletRequest request) {
        return schedule.book(factory,UUID.fromString(actor),step,key,input,ApiError.requestId(request));
    }

    @PostMapping("/production-steps/{step}/{action:cancel-booking|start|complete}")
    Object stepAction(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID step,
                      @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,
                      @Valid @RequestBody PlanningController.Decision input,HttpServletRequest request) {
        UUID account=UUID.fromString(actor), requestId=ApiError.requestId(request);
        return switch(action) {
            case "cancel-booking" -> schedule.cancel(factory,account,step,key,input.version(),requestId);
            case "start" -> schedule.start(factory,account,step,key,input.version(),requestId);
            default -> schedule.complete(factory,account,step,key,input.version(),input.reason(),requestId);
        };
    }

    @PostMapping("/production-steps/{step}/report")
    Object report(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID step,
                  @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody SchedulingService.Report input,HttpServletRequest request) {
        return schedule.report(factory,UUID.fromString(actor),step,key,input,ApiError.requestId(request));
    }

    @GetMapping("/final-inspections")
    Object finalList(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                     @RequestParam(defaultValue="false") boolean pendingOnly,@RequestParam(defaultValue="0") @Min(0) int offset,
                     @RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return inspections.list(factory,UUID.fromString(actor),pendingOnly,offset,size);
    }

    @GetMapping("/final-inspections/{id}")
    Object finalDetail(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id) {
        return inspections.get(factory,UUID.fromString(actor),id);
    }

    @PostMapping("/final-inspections/{id}/submit")
    Object finalSubmit(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                       @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody FinalInspectionService.Inspection input,HttpServletRequest request) {
        return inspections.submit(factory,UUID.fromString(actor),id,key,input,ApiError.requestId(request));
    }

    @PostMapping("/final-inspections/{id}/{action:approve|return|request-scrap|approve-scrap}")
    Object finalAction(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                       @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,
                       @Valid @RequestBody PlanningController.Decision input,HttpServletRequest request) {
        UUID account=UUID.fromString(actor), requestId=ApiError.requestId(request);
        return action.endsWith("-scrap") ? inspections.scrap(factory,account,id,key,input.version(),action.equals("approve-scrap"),input.reason(),requestId)
                : inspections.decide(factory,account,id,key,input.version(),action.equals("approve"),input.reason(),requestId);
    }

    @GetMapping("/trace/{type}/{id}")
    Object trace(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                 @PathVariable ManufacturingTrace.Target type,@RequestParam(defaultValue="true") boolean forward,
                 @RequestParam(defaultValue="0") @Min(0) int offset,@RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return trace.query(factory,UUID.fromString(actor),type,id,forward,offset,size);
    }

    @GetMapping("/trace/{type}")
    Object traceNumber(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                       @PathVariable ManufacturingTrace.Target type,@RequestParam @NotBlank @Size(max=100) String number,
                       @RequestParam(defaultValue="true") boolean forward,
                       @RequestParam(defaultValue="0") @Min(0) int offset,@RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return trace.queryByNumber(factory,UUID.fromString(actor),type,number.strip(),forward,offset,size);
    }
}
