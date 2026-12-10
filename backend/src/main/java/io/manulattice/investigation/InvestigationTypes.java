package io.manulattice.investigation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class InvestigationTypes {
    enum Scenario { QUALITY, DELIVERY }
    enum Status { COMPLETED, STALE, UNAVAILABLE, BUSY, TIMEOUT, INVALID_MODEL, INSUFFICIENT_EVIDENCE }
    record Evidence(String sourceId,String version,String excerpt) {}
    record Fact(String id,String text,List<String> sourceIds) {}
    record Input(Scenario scenario,boolean truncated,List<Evidence> evidence,List<Fact> facts) {}
    record Reference(String sourceId,String excerpt) {}
    record Text(String text,List<Reference> references) {}
    record Decision(List<String> factIds,List<Text> questions,List<Text> suggestions) {}
    enum UsageState { NOT_CALLED, MEASURED, UNKNOWN }
    record Tariff(String model,String currency,String source,LocalDate asOf,
                  BigDecimal input,BigDecimal cachedInput,BigDecimal output) {}
    record Estimate(BigDecimal amount,String kind,Tariff tariff) {}
    record Usage(Long inputTokens,Long outputTokens,Long cachedInputTokens,Estimate estimate) {}
    record Reply(String status,Decision decision,Usage usage,String model) {}
    record Source(String sourceId,String version,String excerpt,String path) {}
    record Snapshot(OffsetDateTime capturedAt,Input input,List<Source> sources) {}
    record Result(UUID investigationId,Scenario scenario,Status status,OffsetDateTime capturedAt,boolean truncated,
                  List<Fact> facts,List<Text> questions,List<Text> suggestions,List<Source> sources,
                  Usage usage,UsageState usageState,String model,long elapsedMs) {}
}
