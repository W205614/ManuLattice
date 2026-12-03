package io.manulattice.identity;

import static io.manulattice.identity.IdentityIntegrationTest.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ProductionIntegrationTest {
    private static String factory;
    private static Browser buyer, purchaseApproval, warehouse, inspector, qualityApproval, sales, planner, operator;

    @BeforeAll
    static void prepare() throws Exception {
        IdentityIntegrationTest.start();
        int offset=12-OffsetDateTime.now(ZoneOffset.UTC).getHour();
        String zone=offset==0?"UTC":"Etc/GMT"+(offset>0?"-":"+")+Math.abs(offset);
        factory="/api/v1/factories/"+bootstrapFixture("manufacture","生产样板厂",zone,"manufacture-admin");
        var admin=loginFixture("manufacture-admin",true);
        buyer=worker(admin,"manufacturing-buyer","PURCHASER");
        purchaseApproval=worker(admin,"manufacturing-purchase-approval","PURCHASE_APPROVER");
        warehouse=worker(admin,"manufacturing-warehouse","WAREHOUSE");
        inspector=worker(admin,"manufacturing-inspector","QUALITY_INSPECTOR");
        qualityApproval=worker(admin,"manufacturing-quality-approval","QUALITY_APPROVER");
        sales=worker(admin,"manufacturing-sales","SALES");
        planner=worker(admin,"manufacturing-planner","PLANNER");
        operator=worker(admin,"manufacturing-operator","OPERATOR");
    }

    @AfterAll
    static void stop() {
        IdentityIntegrationTest.stop();
    }

    @Test
    void freezesDemandAndTracesTwoDeliveriesToActualMaterialAndEquipment() {
        String raw=create(buyer,"/master/materials",Map.of("code","STEEL","name","钢坯","unit","件"));
        String product=create(buyer,"/master/materials",Map.of("code","BRACKET","name","支架","unit","件"));
        String depot=create(buyer,"/master/warehouses",Map.of("code","W-01","name","样板仓"));
        String location=create(buyer,"/master/locations",Map.of("code","R-01","name","样板库位","warehouseId",depot));
        String supplier=create(buyer,"/master/suppliers",Map.of("code","SUPPLY","name","样板供应商"));
        String iqc=create(buyer,"/master/specs",Map.of("materialId",raw,"criteria","钢坯验收"));
        command(buyer,"/master/specs/"+iqc+"/publish",Map.of("version",1));
        String customer=create(sales,"/production/catalog/customers",Map.of("code","CUSTOMER","name","样板客户"));
        String cut=create(planner,"/production/catalog/operations",Map.of("code","CUT","name","切割"));
        String bend=create(planner,"/production/catalog/operations",Map.of("code","BEND","name","折弯"));
        String firstDevice=device("CUTTER",cut);
        String secondDevice=device("BENDER",bend);
        String bom=setup("boms", Map.of("materialId",product,"components",List.of(Map.of("materialId",raw,"units","1"))));
        String route=setup("routes", Map.of("materialId",product,"steps",List.of(stepDefinition(cut),stepDefinition(bend))));
        setup("finalSpecs",Map.of("materialId",product,"criteria","外观与尺寸均满足合成规格"));
        String order=create(sales,"/sales-orders",Map.of("customerId",customer,"dueDate",LocalDate.now().plusDays(4).toString(),
                "lines",List.of(Map.of("materialId",product,"quantity","100"))));
        command(sales,"/sales-orders/"+order+"/confirm",Map.of("version",1));
        var demand=details(sales,"/sales-orders/"+order).get("lines").get(0);
        assertThat(demand.get("demand").get(0).get("shortage").asString()).isEqualTo("100");
        String line=id(demand);
        command(planner,"/production/catalog/boms/"+bom+"/disable",Map.of("version",2));
        setup("boms",Map.of("materialId",product,"components",List.of(Map.of("materialId",raw,"units","2"))));
        String purchase = purchase(supplier,raw,line,"110");
        var poLine=id(details(warehouse,"/purchase-orders/"+purchase).get("lines").get(0));
        String firstReceipt=receive(purchase,poLine,location,2,"RAW-60","60");
        incoming("RAW-60","60","0");
        String lotA=rawLot("RAW-60");
        String work=command(planner,"/sales-lines/"+line+"/work-order",Map.of("version",2,"routeId",route));
        String first=execution(work,1,"60");
        String second=execution(work,2,"40");
        assertFailure(planner.submit(factory+"/work-orders/"+work+"/executions",Map.of("version",3,"quantity","1"),UUID.randomUUID()),
                409,"WORK_CAPACITY_EXCEEDED");
        assertFailure(planner.submit(factory+"/sales-lines/"+line+"/refresh-demand",Map.of("version",2),UUID.randomUUID()),
                409,"DEMAND_FROZEN");
        command(planner,"/production/catalog/routes/"+route+"/disable",Map.of("version",2));

        var firstCut=step(first,0);
        var secondCut=step(second,0);
        var base=OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(2).truncatedTo(ChronoUnit.MILLIS);
        book(firstCut,firstDevice,base,60);
        assertFailure(planner.submit(factory+"/production-steps/"+id(secondCut)+"/book",
                booking(secondCut,firstDevice,base.plusMinutes(59),40),UUID.randomUUID()),409,"DEVICE_BOOKING_OVERLAP");
        book(secondCut,firstDevice,base.plusMinutes(60),40);
        command(planner,"/production-steps/"+id(secondCut)+"/cancel-booking",Map.of("version",2));
        assertThat(details(planner,"/production-steps/"+id(step(first,1))+"/candidates").size()).isPositive();
        reserveIssue(first,lotA,location,"60");
        start(first,0);
        var issued=run(first).get("issues").get(0);
        command(operator,"/executions/"+first+"/issues/"+id(issued)+"/consume",Map.of("version",1,"quantity","10"));
        assertFailure(operator.submit(factory+"/production-steps/"+id(firstCut)+"/report",
                Map.of("version",3,"good","60","bad","0"),UUID.randomUUID()),409,"REPORT_EXCEEDS_CONSUMPTION");
        command(operator,"/executions/"+first+"/issues/"+id(issued)+"/consume",Map.of("version",2,"quantity","50"));
        reportComplete(first,0,"60");
        processSecond(first,secondDevice,"60");
        String finishedA=finish(first,location);
        assertFailure(warehouse.submit(factory+"/sales-lines/"+line+"/shipments",
                shipment(2,finishedA,location,"1"),UUID.randomUUID()),409,"LOT_NOT_RELEASED");
        approveFinished(first,true);
        String shipA=command(warehouse,"/sales-lines/"+line+"/shipments",shipment(2,finishedA,location,"60"));
        assertThat(shipA).isNotBlank();
        assertThat(details(sales,"/sales-orders/"+order).get("state").asString()).isEqualTo("PARTIAL");

        var cutB=step(second,0);
        book(cutB,firstDevice,OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1),40);
        assertFailure(operator.submit(factory+"/production-steps/"+id(cutB)+"/start",
                Map.of("version",4),UUID.randomUUID()),409,"EXECUTION_SHORT_OF_MATERIAL");
        assertThat(run(second).get("state").asString()).isEqualTo("PLANNED");
        String receipt=receive(purchase,poLine,location,3,"RAW-50","50");
        incoming("RAW-50","40","10");
        String lotB=rawLot("RAW-50");
        reserveIssue(second,lotB,location,"40");
        start(second,0);
        var issuedB=run(second).get("issues").get(0);
        command(operator,"/executions/"+second+"/issues/"+id(issuedB)+"/consume",Map.of("version",1,"quantity","40"));
        reportComplete(second,0,"40");
        processSecond(second,secondDevice,"40");
        String finishedB=finish(second,location);
        approveFinished(second,true);
        String shipB=command(warehouse,"/sales-lines/"+line+"/shipments",shipment(3,finishedB,location,"40"));
        assertThat(details(sales,"/sales-orders/"+order).get("state").asString()).isEqualTo("SHIPPED");
        assertThat(find(details(planner,"/work-orders?size=100"),"id",work).get("state").asString()).isEqualTo("CLOSED");

        var reverse=details(warehouse,"/trace/shipment/"+shipB+"?forward=false").get("nodes");
        assertThat(reverse.findValuesAsString("id")).contains(receipt,finishedB,lotB,second).doesNotContain(firstReceipt,finishedA,first);
        assertThat(reverse.findValuesAsString("deviceCode")).contains("CUTTER","BENDER");
        assertThat(reverse.findValuesAsString("lotId")).contains(lotB);
        var forward=details(warehouse,"/trace/receipt/"+receipt).get("nodes");
        assertThat(forward.findValuesAsString("id")).contains(finishedB,shipB).doesNotContain(finishedA,shipA);
        var held=find(forward,"state","ISOLATED");
        assertThat(held.get("quantity").asString()).isEqualTo("10");
        assertThat(held.get("sourceQuantity").asString()).isEqualTo("50");
        var isolatedTrace=details(warehouse,"/trace/lot/"+id(held)).get("nodes");
        assertThat(isolatedTrace.findValuesAsString("id")).containsExactly(id(held));
    }

    @Test
    void isolatesMixedFinishedOutputAndReleasesQuotaOnlyAfterSeparateScrapApproval() throws Exception {
        String raw=create(buyer,"/master/materials",Map.of("code","FAIL-STEEL","name","复产钢坯","unit","件"));
        String product=create(buyer,"/master/materials",Map.of("code","FAIL-BRACKET","name","复产支架","unit","件"));
        String depot=create(buyer,"/master/warehouses",Map.of("code","FAIL-W","name","复产仓"));
        String location=create(buyer,"/master/locations",Map.of("code","FAIL-R","name","复产库位","warehouseId",depot));
        String supplier=create(buyer,"/master/suppliers",Map.of("code","FAIL-S","name","复产供应商"));
        String iqc=create(buyer,"/master/specs",Map.of("materialId",raw,"criteria","复产来料标准"));
        command(buyer,"/master/specs/"+iqc+"/publish",Map.of("version",1));
        String customer=create(sales,"/production/catalog/customers",Map.of("code","FAIL-C","name","复产订单客户"));
        String cut=create(planner,"/production/catalog/operations",Map.of("code","FAIL-CUT","name","复产切割"));
        String bend=create(planner,"/production/catalog/operations",Map.of("code","FAIL-BEND","name","复产折弯"));
        String cutting=device("FAIL-DEVICE-A",cut),bending=device("FAIL-DEVICE-B",bend);
        setup("boms", Map.of("materialId",product,"components",List.of(Map.of("materialId",raw,"units","1"))));
        String route=setup("routes",Map.of("materialId",product,"steps",List.of(stepDefinition(cut),stepDefinition(bend))));
        setup("finalSpecs",Map.of("materialId",product,"criteria","复产终检规格"));
        String order=create(sales,"/sales-orders",Map.of("customerId",customer,"dueDate",LocalDate.now().plusDays(5).toString(),
                "lines",List.of(Map.of("materialId",product,"quantity","100"))));
        command(sales,"/sales-orders/"+order+"/confirm",Map.of("version",1));
        String line=id(details(sales,"/sales-orders/"+order).get("lines").get(0));
        String po=purchase(supplier,raw,line,"110");
        var poLine=id(details(warehouse,"/purchase-orders/"+po).get("lines").get(0));
        var incoming=List.of(List.of("REMAKE-A","60","60","0"),List.of("REMAKE-X","15","15","0"),List.of("REMAKE-Y","35","25","10"));
        int version=2;
        for(var sample:incoming) {
            receive(po,poLine,location,version++,sample.get(0),sample.get(1));
            incoming(sample.get(0),sample.get(2),sample.get(3));
        }
        String work=command(planner,"/sales-lines/"+line+"/work-order",Map.of("version",2,"routeId",route));
        String creation=factory+"/work-orders/"+work+"/executions";
        var attempts=race(()->planner.submit(creation,Map.of("version",1,"quantity","60"),UUID.randomUUID()),
                ()->planner.submit(creation,Map.of("version",1,"quantity","60"),UUID.randomUUID()));
        assertThat(attempts.stream().map(result->result.statusCode())).containsExactlyInAnyOrder(200,409);
        String a=id(body(attempts.stream().filter(result->result.statusCode()==200).findFirst().orElseThrow()));
        String b=execution(work,2,"40");
        String lotA=rawLot("REMAKE-A"),mixA=rawLot("REMAKE-X"),mixB=rawLot("REMAKE-Y");
        reserveIssue(a,lotA,location,"60");
        runProduct(a,cutting,bending,location,"60");
        String finishedA=run(a).get("finishedLotId").asString();
        approveFinished(a,true);
        command(warehouse,"/sales-lines/"+line+"/shipments",shipment(2,finishedA,location,"60"));

        command(warehouse,"/executions/"+b+"/reservations",Map.of("lines",List.of(
                Map.of("lotId",mixA,"locationId",location,"quantity","15"),
                Map.of("lotId",mixB,"locationId",location,"quantity","25"))));
        for(var reservation:run(b).get("reservations")) {
            command(warehouse,"/executions/"+b+"/reservations/"+id(reservation)+"/issue",
                    Map.of("quantity",reservation.get("remaining").asString()));
        }
        var issued=run(b).get("issues").findValues("id");
        command(warehouse,"/executions/"+b+"/issues/"+issued.getFirst().asString()+"/return",Map.of("version",1,"quantity","5"));
        String restored=rawLot("REMAKE-X");
        var position=details(warehouse,"/inventory/balances?size=100");
        for(var balance:position) {
            if(balance.get("lotId").asString().equals(mixB)&&balance.get("onHand").asString().equals("5")) restored=mixB;
        }
        command(warehouse,"/executions/"+b+"/reservations",Map.of("lines",List.of(Map.of("lotId",restored,"locationId",location,"quantity","5"))));
        var reissued=run(b).get("reservations");
        for(var reservation:reissued) {
            if(reservation.get("remaining").asString().equals("5")) {
                command(warehouse,"/executions/"+b+"/reservations/"+id(reservation)+"/issue",Map.of("quantity","5"));
            }
        }
        runProduct(b,cutting,bending,location,"40");
        String finishedB=run(b).get("finishedLotId").asString();
        approveFinished(b,false);
        assertFailure(warehouse.submit(factory+"/sales-lines/"+line+"/shipments",shipment(3,finishedB,location,"40"),UUID.randomUUID()),
                409,"LOT_NOT_RELEASED");
        assertThat(find(details(planner,"/work-orders?size=100"),"id",work).get("allocated").asString()).isEqualTo("100");
        var reports=find(details(inspector,"/final-inspections?size=100"),"executionId",b);
        String finalPath="/final-inspections/"+id(reports);
        command(inspector,finalPath+"/request-scrap",Map.of("version",3,"reason","整批判定不可恢复"));
        assertThat(find(details(planner,"/work-orders?size=100"),"id",work).get("allocated").asString()).isEqualTo("100");
        command(qualityApproval,finalPath+"/approve-scrap",Map.of("version",4));
        var updatedWork=find(details(planner,"/work-orders?size=100"),"id",work);
        assertThat(updatedWork.get("allocated").asString()).isEqualTo("60");
        var trace=details(warehouse,"/trace/lot/"+finishedB+"?forward=false").get("nodes");
        assertThat(trace.findValuesAsString("lotId")).contains(mixA,mixB);
        assertThat(find(trace,"id",finishedB).get("state").asString()).isEqualTo("SCRAPPED");
        assertThat(details(sales,"/sales-orders/"+order).get("lines").get(0).get("shipped").asString()).isEqualTo("60");

        String replacement=execution(work,updatedWork.get("version").asInt(),"40");
        var demand=run(replacement).get("demand").get(0);
        assertThat(demand.get("required").asString()).isEqualTo("40");
        assertThat(demand.get("shortage").asString()).isEqualTo("40");
        String supplement=purchase(supplier,raw,line,"40");
        String restLine=id(details(warehouse,"/purchase-orders/"+supplement).get("lines").get(0));
        receive(supplement,restLine,location,2,"REMAKE-EXTRA","40");
        incoming("REMAKE-EXTRA","40","0");
        reserveIssue(replacement,rawLot("REMAKE-EXTRA"),location,"40");
        runProduct(replacement,cutting,bending,location,"40");
        approveFinished(replacement,true);
        command(warehouse,"/sales-lines/"+line+"/shipments",shipment(3,run(replacement).get("finishedLotId").asString(),location,"40"));
        assertThat(details(sales,"/sales-orders/"+order).get("state").asString()).isEqualTo("SHIPPED");
    }

    private static void runProduct(String run,String cutter,String bender,String location,String quantity) {
        book(step(run,0),cutter,OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1),Integer.parseInt(quantity));
        start(run,0);
        for(var issue:run(run).get("issues")) {
            if(!issue.get("remaining").asString().equals("0")) {
                command(operator,"/executions/"+run+"/issues/"+id(issue)+"/consume",
                        Map.of("version",issue.get("version").asLong(),"quantity",issue.get("remaining").asString()));
            }
        }
        reportComplete(run,0,quantity);processSecond(run,bender,quantity);finish(run,location);
    }

    private static String rawLot(String supplierLot) {
        var report=find(details(inspector,"/inspections?size=100"),"supplierLot",supplierLot);
        String lot=report.get("lotId").asString();
        var trace=details(warehouse,"/inventory/lots/"+lot);
        if(!trace.get("state").asString().equals("SPLIT")) return lot;
        return id(find(trace.get("children"),"state","RELEASED"));
    }

    private static Browser worker(Browser admin,String username,String role) {
        admin.write("POST",factory+"/members",internal(username,role),201);
        return loginFixture(username,false);
    }
    private static String create(Browser actor,String path,Object value) {return id(body(actor.write("POST",factory+path,value,200)));}
    private static String command(Browser actor,String path,Object value) {
        var response=actor.submit(factory+path,value,UUID.randomUUID());
        assertThat(response.statusCode()).as(path+" "+response.body()).isEqualTo(200);
        return id(body(response));
    }
    private static JsonNode details(Browser actor,String path) {
        var response=actor.get(factory+path);
        assertThat(response.statusCode()).as(path+" "+response.body()).isEqualTo(200);
        return body(response);
    }
    private static String id(JsonNode row){return row.get("id").asString();}
    private static String device(String code,String capability){
        return create(planner,"/production/catalog/devices",Map.of("code",code,"name",code,"enabled",true,"capabilities",List.of(capability),
                "shifts",IntStream.rangeClosed(1,7).mapToObj(day->Map.of("weekday",day,"start","00:00","end","23:59")).toList()));
    }
    private static Map<String,Object> stepDefinition(String operation){return Map.of("operationId",operation,"setupMinutes",0,"unitMinutes",1);}
    private static String setup(String kind,Map<String,Object> input){
        var endpoint="/production/catalog/"+kind;
        var id=create(planner,endpoint,input);
        command(planner,endpoint+"/"+id+"/publish",Map.of("version",1));
        return id;
    }
    private static String purchase(String supplier,String material,String demand,String qty){
        var app=create(buyer,"/purchase-applications",Map.of("supplierId",supplier,"demandLineId",demand,"currency","CNY",
                "reason",qty.equals("110")?"百件需求加购十件":"报废后安排补料",
                "lines",List.of(Map.of("materialId",material,"quantity",qty,"unitPrice","10"))));
        String target="/purchase-applications/"+app;
        command(buyer,target+"/submit",Map.of("version",1));command(purchaseApproval,target+"/approve",Map.of("version",2));
        var po=command(buyer,target+"/order",Map.of("version",3));command(buyer,"/purchase-orders/"+po+"/send",Map.of("version",1));return po;
    }
    private static String receive(String po,String line,String location,int version,String lot,String amount){
        return command(warehouse,"/purchase-orders/"+po+"/receipts",Map.of("version",version,
                "lines",List.of(Map.of("orderLineId",line,"locationId",location,"supplierLot",lot,"quantity",amount))));
    }
    private static void incoming(String lot,String good,String bad){
        var record=find(details(inspector,"/inspections"),"supplierLot",lot);
        String path="/inspections/"+id(record);
        command(inspector,path+"/submit",Map.of("version",1,"released",good,"isolated",bad,"evidence","合成来料检验"));
        command(qualityApproval,path+"/approve",Map.of("version",2));
    }
    private static String execution(String work,int version,String target){
        return command(planner,"/work-orders/"+work+"/executions",Map.of("version",version,"quantity",target));
    }
    private static JsonNode run(String id){return details(planner,"/executions/"+id);}
    private static JsonNode step(String run,int index){return run(run).get("steps").get(index);}
    private static void book(JsonNode step,String device,OffsetDateTime start,int minutes){
        command(planner,"/production-steps/"+id(step)+"/book",booking(step,device,start,minutes));
    }
    private static Map<String,Object> booking(JsonNode step,String device,OffsetDateTime start,int minutes){
        return Map.of("version",step.get("version").asLong(),"deviceId",device,"start",start.toString(),"end",start.plusMinutes(minutes).toString());
    }
    private static void reserveIssue(String run,String lot,String location,String qty){
        command(warehouse,"/executions/"+run+"/reservations",Map.of("lines",List.of(Map.of("lotId",lot,"locationId",location,"quantity",qty))));
        String reservation=id(run(run).get("reservations").get(0));
        command(warehouse,"/executions/"+run+"/reservations/"+reservation+"/issue",Map.of("quantity",qty));
    }
    private static void start(String run,int index){
        var item=step(run,index);
        command(operator,"/production-steps/"+id(item)+"/start",Map.of("version",item.get("version").asLong()));
    }
    private static void reportComplete(String run,int index,String amount){
        var item=step(run,index);
        String path="/production-steps/"+id(item);
        command(operator,path+"/report",Map.of("version",item.get("version").asLong(),"good",amount,"bad","0"));
        command(operator,path+"/complete",Map.of("version",item.get("version").asLong()+1));
    }
    private static void processSecond(String run,String device,String amount){
        var finished=OffsetDateTime.parse(step(run,0).get("finishedAt").asString());
        book(step(run,1),device,finished.plus(1,ChronoUnit.MILLIS),Integer.parseInt(amount));
        start(run,1);
        reportComplete(run,1,amount);
    }
    private static String finish(String run,String location){
        command(operator,"/executions/"+run+"/finish",Map.of("version",run(run).get("version").asLong(),"locationId",location));
        return run(run).get("finishedLotId").asString();
    }
    private static void approveFinished(String execution,boolean good){
        var row=find(details(inspector,"/final-inspections"),"executionId",execution);
        String path="/final-inspections/"+id(row);
        command(inspector,path+"/submit",Map.of("version",1,"passed",good,"evidence","合成终检结果"));
        command(qualityApproval,path+"/approve",Map.of("version",2));
    }
    private static Map<String,Object> shipment(int version,String lot,String location,String qty){
        return Map.of("version",version,"lines",List.of(Map.of("lotId",lot,"locationId",location,"quantity",qty)));
    }
    private static JsonNode find(JsonNode list,String key,String expected){
        for(var row:list)if(row.path(key).asString("").equals(expected))return row;
        throw new AssertionError("Missing record for " + expected);
    }
}
