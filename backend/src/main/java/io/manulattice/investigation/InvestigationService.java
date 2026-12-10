package io.manulattice.investigation;

import static io.manulattice.investigation.InvestigationTypes.*;

import io.manulattice.http.ApiException;
import io.manulattice.identity.FactoryAuthorization.Scope;
import io.manulattice.operations.BusinessCommands;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class InvestigationService {
    private final InvestigationEvidence evidence;
    private final InvestigationClient client;
    private final BusinessCommands commands;
    private final TransactionTemplate read;
    private final TransactionTemplate write;
    private final Semaphore slots=new Semaphore(2);

    InvestigationService(InvestigationEvidence evidence,InvestigationClient client,BusinessCommands commands,
                         PlatformTransactionManager transactions) {
        this.evidence=evidence;this.client=client;this.commands=commands;
        read=new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        write=new TransactionTemplate(transactions);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    Result investigate(UUID factory,UUID actor,Scenario scenario,UUID target,UUID request) {
        long started=System.nanoTime();
        UUID investigation=UUID.randomUUID();
        boolean acquired=client.enabled()&&slots.tryAcquire();
        try {
            var start=read.execute(tx->{
                var scope=evidence.authorize(factory,actor,scenario,false);
                return new Capture(scope,evidence.build(scope,scenario,target));
            });
            var captured=start.snapshot();
            var first=client.enabled()?(acquired?null:Status.BUSY):Status.UNAVAILABLE;
            Reply model=null;
            if(first==null) {
                if(captured.input().facts().isEmpty()) first=Status.INSUFFICIENT_EVIDENCE;
                else model=client.call(captured.input());
            }
            final var initial=first;
            final var response=model;
            try {
                return write.execute(tx->conclude(recheck(factory,actor,scenario),investigation,request,scenario,target,
                        captured,initial,response,started));
            } catch(AuthorizationChanged revoked) {
                write.executeWithoutResult(tx->audit(start.scope(),investigation,request,scenario,target,captured,
                        "AUTHORIZATION_CHANGED",metrics(initial,response,started)));
                throw (ApiException)revoked.getCause();
            }
        } finally {
            if(acquired) slots.release();
        }
    }

    private Result conclude(Scope current,UUID investigation,UUID request,Scenario scenario,UUID target,
                            Snapshot captured,Status initial,Reply response,long started) {
        Status status=initial==null?status(response):initial;
        if(status==Status.COMPLETED&&!valid(captured,response.decision())) status=Status.INVALID_MODEL;
        if(status==Status.COMPLETED) {
            var latest=evidence.build(current,scenario,target);
            if(!captured.input().equals(latest.input())||!captured.sources().equals(latest.sources())) status=Status.STALE;
        }
        var run=metrics(initial,response,started);
        audit(current,investigation,request,scenario,target,captured,status.name(),run);
        if(status!=Status.COMPLETED) {
            return new Result(investigation,scenario,status,captured.capturedAt(),captured.input().truncated(),
                    List.of(),List.of(),List.of(),List.of(),run.usage(),run.state(),run.model(),run.elapsedMs());
        }
        var decision=response.decision();
        var selected=captured.input().facts().stream().filter(fact->decision.factIds().contains(fact.id())).toList();
        var included=new HashSet<String>();
        selected.forEach(fact->included.addAll(fact.sourceIds()));
        decision.questions().forEach(text->text.references().forEach(ref->included.add(ref.sourceId())));
        decision.suggestions().forEach(text->text.references().forEach(ref->included.add(ref.sourceId())));
        var sources=captured.sources().stream().filter(source->included.contains(source.sourceId())).toList();
        return new Result(investigation,scenario,status,captured.capturedAt(),captured.input().truncated(),
                selected,decision.questions(),decision.suggestions(),sources,run.usage(),run.state(),run.model(),run.elapsedMs());
    }

    private Scope recheck(UUID factory,UUID actor,Scenario scenario) {
        try {
            return evidence.authorize(factory,actor,scenario,true);
        } catch(ApiException revoked) {
            throw new AuthorizationChanged(revoked);
        }
    }

    private void audit(Scope scope,UUID id,UUID request,Scenario scenario,UUID target,
                       Snapshot snapshot,String status,Metrics run) {
        var summary=new LinkedHashMap<String,Object>(Map.of("scenario",scenario,"targetId",target,"status",status,
                "capturedAt",snapshot.capturedAt(),"truncated",snapshot.input().truncated(),"sources",
                snapshot.sources().stream().map(source->Map.of("id",source.sourceId(),"version",source.version())).toList(),
                "usageState",run.state(),"elapsedMs",run.elapsedMs()));
        if(run.model()!=null) summary.put("model",run.model());
        if(run.usage()!=null) summary.put("usage",run.usage());
        commands.audit(scope,"INVESTIGATION_REVIEWED",id,1,request,summary);
    }

    private static Status status(Reply reply) {
        if(reply==null||reply.status()==null) return Status.INVALID_MODEL;
        return switch(reply.status()) {
            case "COMPLETED" -> reply.decision()!=null?Status.COMPLETED:Status.INVALID_MODEL;
            case "TIMEOUT" -> Status.TIMEOUT;
            case "UNAVAILABLE" -> Status.UNAVAILABLE;
            case "INSUFFICIENT_EVIDENCE" -> Status.INSUFFICIENT_EVIDENCE;
            default -> Status.INVALID_MODEL;
        };
    }

    private static Metrics metrics(Status initial,Reply reply,long started) {
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
        if(initial!=null||reply!=null&&"INSUFFICIENT_EVIDENCE".equals(reply.status())) {
            return new Metrics(null,UsageState.NOT_CALLED,null,elapsed);
        }
        var usage=reply==null?null:reply.usage();
        var model=reply==null?null:reply.model();
        if(usage==null||usage.inputTokens()==null||usage.outputTokens()==null||usage.inputTokens()<0||usage.outputTokens()<0) {
            return new Metrics(null,UsageState.UNKNOWN,model,elapsed);
        }
        return new Metrics(usage,UsageState.MEASURED,model,elapsed);
    }

    private static boolean valid(Snapshot captured,Decision decision) {
        if(decision.factIds()==null||decision.questions()==null||decision.suggestions()==null
                ||decision.factIds().isEmpty()||decision.factIds().size()>30||decision.questions().size()>5||decision.suggestions().size()>5) return false;
        var validFacts=captured.input().facts().stream().map(Fact::id).collect(Collectors.toSet());
        Set<String> required=captured.input().scenario()==Scenario.QUALITY
                ?Set.of(validFacts.contains("impact")?"impact":"impact-incomplete","lot-status"):Set.of("delivery-state");
        var selected=new HashSet<>(decision.factIds());
        if(!validFacts.containsAll(selected)||!selected.containsAll(required)
                ||selected.size()!=decision.factIds().size()) return false;
        if(validFacts.stream().anyMatch(id->(id.startsWith("shipment-")||id.startsWith("shortage-")||
                id.startsWith("downtime-")||id.equals("authorized-attachments"))&&!selected.contains(id))) return false;
        var sourceById=captured.sources().stream().collect(Collectors.toMap(Source::sourceId,Function.identity()));
        var text=new ArrayList<>(decision.questions());text.addAll(decision.suggestions());
        for(var item:text) {
            if(item==null||item.text()==null||item.text().isBlank()||item.text().length()>320||item.references()==null
                    ||item.references().isEmpty()||item.references().size()>3) return false;
            for(var ref:item.references()) {
                if(ref==null||ref.sourceId()==null||ref.excerpt()==null||ref.excerpt().isBlank()||ref.excerpt().length()>160) return false;
                var source=sourceById.get(ref.sourceId());
                if(source==null||!source.excerpt().contains(ref.excerpt())) return false;
            }
        }
        return true;
    }

    private record Capture(Scope scope,Snapshot snapshot) {}
    private record Metrics(Usage usage,UsageState state,String model,long elapsedMs) {}

    private static final class AuthorizationChanged extends RuntimeException {
        private AuthorizationChanged(ApiException cause) { super(cause); }
    }
}
