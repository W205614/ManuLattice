package io.manulattice.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ModelFixture implements AutoCloseable {
    private static final String TOKEN="isolated-java-stage5-model-token";
    private final JsonMapper json=new JsonMapper();
    private final HttpServer server;
    private final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
    final AtomicInteger calls=new AtomicInteger();
    volatile Function<JsonNode,Object> response=ModelFixture::complete;

    ModelFixture() throws IOException {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setExecutor(executor);
        server.createContext("/investigate",exchange->{
            try(exchange) {
                calls.incrementAndGet();
                assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer "+TOKEN);
                var bytes=exchange.getRequestBody().readAllBytes();
                assertThat(bytes.length).isLessThanOrEqualTo(24*1024);
                var value=response.apply(json.readTree(bytes));
                var output=json.writeValueAsBytes(value);
                exchange.sendResponseHeaders(200,output.length);
                exchange.getResponseBody().write(output);
            }
        });
        server.start();
    }

    Map<String,Object> configuration() {
        return Map.of("agent.enabled",true,"agent.endpoint","http://127.0.0.1:"+server.getAddress().getPort()+"/investigate","agent.token",TOKEN);
    }

    static Object complete(JsonNode input) {
        return Map.of("status","COMPLETED","decision",Map.of("factIds",input.get("facts").findValuesAsString("id"),
                "questions",List.of(),"suggestions",List.of()),"usage",Map.of("inputTokens",123,"outputTokens",42));
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
