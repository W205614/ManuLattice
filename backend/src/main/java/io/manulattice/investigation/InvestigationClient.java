package io.manulattice.investigation;

import static io.manulattice.investigation.InvestigationTypes.*;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Component
class InvestigationClient {
    private final boolean enabled;
    private final URI endpoint;
    private final String token;
    private final String model;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2),
            Thread.ofPlatform().daemon().name("investigation-",0).factory());

    InvestigationClient(@Value("${agent.enabled:false}") boolean enabled,@Value("${agent.endpoint:}") String endpoint,
                        @Value("${agent.token:}") String token,@Value("${agent.model:}") String model,ObjectMapper json) {
        this.enabled=enabled;
        this.json=json;
        this.endpoint=enabled?URI.create(endpoint):null;
        this.token=token.strip();
        this.model=model.isBlank()?null:model;
        if(enabled&&(this.endpoint.getHost()==null||!java.util.Set.of("http","https").contains(this.endpoint.getScheme())
                ||this.endpoint.getUserInfo()!=null||this.token.length()<24)) {
            throw new IllegalArgumentException("Agent requires a configured internal HTTP endpoint and token");
        }
    }

    boolean enabled() { return enabled; }

    Reply call(Input input) {
        var future=executor.submit(()->send(input));
        try {
            return future.get(20,TimeUnit.SECONDS);
        } catch(TimeoutException error) {
            future.cancel(true);
            executor.purge();
            return failure("TIMEOUT");
        } catch(InterruptedException error) {
            future.cancel(true);
            executor.purge();
            Thread.currentThread().interrupt();
            return failure("UNAVAILABLE");
        } catch(ExecutionException error) {
            throw new IllegalStateException("Internal investigation execution failed",error.getCause());
        }
    }

    private Reply send(Input input) throws InterruptedException {
        var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(19)).header("Content-Type","application/json")
                .header("Authorization","Bearer "+token)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(input))).build();
        try {
            var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var body=response.body()) {
                if(response.statusCode()!=200) return failure("UNAVAILABLE");
                var result=body.readNBytes(24*1024+1);
                if(result.length>24*1024) return failure("INVALID_MODEL");
                try {
                    return json.readerFor(Reply.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(result);
                } catch(tools.jackson.core.JacksonException malformed) {
                    return failure("INVALID_MODEL");
                }
            }
        } catch(HttpTimeoutException error) {
            return failure("TIMEOUT");
        } catch(IOException error) {
            return failure("UNAVAILABLE");
        }
    }

    private Reply failure(String status) { return new Reply(status,null,null,model); }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
        http.shutdownNow();
    }
}
