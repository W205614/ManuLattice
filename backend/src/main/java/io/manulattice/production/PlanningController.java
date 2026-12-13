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
class PlanningController {
    private final ProductionSetup setup;
    private final OrderFulfillment sales;
    private final ProductionRuns runs;

    PlanningController(ProductionSetup setup,OrderFulfillment sales,ProductionRuns runs) {
        this.setup=setup;this.sales=sales;this.runs=runs;
    }

    @GetMapping("/production/catalog/{kind}")
    Object catalog(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                   @PathVariable ProductionSetup.Catalog kind,@RequestParam(defaultValue="0") @Min(0) int offset,
                   @RequestParam(defaultValue="25") @Min(1) @Max(100) int size,
                   @RequestParam(defaultValue="") @Size(max=100) String q,@RequestParam(required=false) UUID id,
                   @RequestParam(required=false) UUID materialId,@RequestParam(defaultValue="false") boolean published) {
        return setup.list(factory,UUID.fromString(actor),kind,offset,size,q.strip(),id,materialId,published);
    }

    @GetMapping("/production/catalog/{kind}/{id}")
    Object catalogDetail(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                         @PathVariable ProductionSetup.Catalog kind,@PathVariable UUID id) {
        return setup.detail(factory,UUID.fromString(actor),kind,id);
    }

    @PostMapping("/production/catalog/{kind:customers|operations}")
    Object named(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                 @PathVariable ProductionSetup.Catalog kind,@Valid @RequestBody ProductionSetup.Named input,HttpServletRequest request) {
        return setup.createNamed(factory,UUID.fromString(actor),kind,input,ApiError.requestId(request));
    }

    @PostMapping("/production/catalog/{kind:boms|routes|finalSpecs|processSpecs}")
    Object createDocument(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                          @PathVariable ProductionSetup.Catalog kind,@Valid @RequestBody ProductionSetup.SetupDocument input,HttpServletRequest request) {
        return setup.saveDocument(factory,UUID.fromString(actor),kind,null,input,ApiError.requestId(request));
    }

    @PutMapping("/production/catalog/{kind:boms|routes|finalSpecs|processSpecs}/{id}")
    Object editDocument(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                        @PathVariable ProductionSetup.Catalog kind,@Valid @RequestBody ProductionSetup.SetupDocument input,HttpServletRequest request) {
        return setup.saveDocument(factory,UUID.fromString(actor),kind,id,input,ApiError.requestId(request));
    }

    @PostMapping("/production/catalog/{kind:boms|routes|finalSpecs|processSpecs}/{id}/{action:publish|disable}")
    Object transition(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                      @PathVariable ProductionSetup.Catalog kind,@PathVariable String action,@Valid @RequestBody Decision input,HttpServletRequest request) {
        return setup.transition(factory,UUID.fromString(actor),kind,id,action.equals("publish"),input.version(),ApiError.requestId(request));
    }

    @PostMapping("/production/catalog/devices")
    Object createDevice(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                        @Valid @RequestBody ProductionSetup.DeviceInput input,HttpServletRequest request) {
        return setup.saveDevice(factory,UUID.fromString(actor),null,input,ApiError.requestId(request));
    }

    @PutMapping("/production/catalog/devices/{id}")
    Object editDevice(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                      @Valid @RequestBody ProductionSetup.DeviceInput input,HttpServletRequest request) {
        return setup.saveDevice(factory,UUID.fromString(actor),id,input,ApiError.requestId(request));
    }

    @GetMapping("/sales-orders")
    Object salesList(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                     @RequestParam(required=false) @Size(min=1,max=100) String number,
                     @RequestParam(defaultValue="0") @Min(0) int offset,@RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return sales.orders(factory,UUID.fromString(actor),number,offset,size);
    }

    @GetMapping("/sales-orders/{id}")
    Object salesDetail(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id) {
        return sales.detail(factory,UUID.fromString(actor),id);
    }

    @PostMapping("/sales-orders")
    Object createSale(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                      @Valid @RequestBody OrderFulfillment.OrderInput input,HttpServletRequest request) {
        return sales.save(factory,UUID.fromString(actor),null,input,ApiError.requestId(request));
    }

    @PutMapping("/sales-orders/{id}")
    Object editSale(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                    @Valid @RequestBody OrderFulfillment.OrderInput input,HttpServletRequest request) {
        return sales.save(factory,UUID.fromString(actor),id,input,ApiError.requestId(request));
    }

    @PostMapping("/sales-orders/{id}/confirm")
    Object confirm(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                   @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody Decision input,HttpServletRequest request) {
        return sales.confirm(factory,UUID.fromString(actor),id,key,input.version(),ApiError.requestId(request));
    }

    @PostMapping("/sales-lines/{id}/{action:refresh-demand|short-close}")
    Object salesAction(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                       @PathVariable String action,@RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody Decision input,HttpServletRequest request) {
        var account=UUID.fromString(actor);
        var requestId=ApiError.requestId(request);
        return action.equals("refresh-demand") ? sales.refreshDemand(factory,account,id,key,input.version(),requestId)
                : sales.closeLine(factory,account,id,key,input.version(),input.reason(),requestId);
    }

    @PostMapping("/sales-lines/{id}/work-order")
    Object release(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                   @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody OrderFulfillment.Release input,HttpServletRequest request) {
        return sales.release(factory,UUID.fromString(actor),id,key,input,ApiError.requestId(request));
    }

    @PostMapping("/sales-lines/{id}/shipments")
    Object ship(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID id,
                @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody OrderFulfillment.Ship input,HttpServletRequest request) {
        return sales.ship(factory,UUID.fromString(actor),id,key,input,ApiError.requestId(request));
    }

    @GetMapping("/work-orders")
    Object works(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,
                 @RequestParam(defaultValue="0") @Min(0) int offset,@RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return runs.works(factory,UUID.fromString(actor),offset,size);
    }

    @GetMapping("/work-orders/{work}")
    Object work(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID work) {
        return runs.work(factory,UUID.fromString(actor),work);
    }

    @GetMapping("/work-orders/{work}/executions")
    Object executions(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID work,
                      @RequestParam(defaultValue="0") @Min(0) int offset,@RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return runs.executions(factory,UUID.fromString(actor),work,offset,size);
    }

    @PostMapping("/work-orders/{work}/executions")
    Object addExecution(@AuthenticationPrincipal(expression="username") String actor,@PathVariable UUID factory,@PathVariable UUID work,
                        @RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody ProductionRuns.NewRun input,HttpServletRequest request) {
        return runs.create(factory,UUID.fromString(actor),work,key,input,ApiError.requestId(request));
    }

    record Decision(@Min(1) long version,@Size(max=500) String reason) {}
}
