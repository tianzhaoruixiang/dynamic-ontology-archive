package com.archive.qianxun;

import com.archive.extract.ExtractCall;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertTrue;

class QianxunExtractExpertTest {
    private HttpServer server;
    private final AtomicReference<String> lastChatBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/QianXunService/v1/models", exchange -> {
            byte[] body = "{\"data\":[{\"id\":\"extract-expert\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            lastChatBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String json = """
                {"choices":[{"message":{"content":"{\\"persons\\":[],\\"organizations\\":[],\\"relations\\":[],\\"unaligned\\":[]}"}}]}
                """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void promptRequiresCatalogRelationTypesAndChannels() throws Exception {
        QianxunProperties properties = new QianxunProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setExtractProfile("extract-expert");
        QianxunExtractExpert expert = new QianxunExtractExpert(new QianxunClient(properties));
        expert.extract(new ExtractCall(
            2,
            "structured",
            "[{\"text\":\"甲乙同学\"}]",
            null,
            null,
            List.of(Map.of("iri", "https://schema.org/name", "label", "显示名")),
            List.of(Map.of("code", "colleague", "label", "同事")),
            List.of(Map.of("code", "call", "label", "通话"))
        ));

        ObjectMapper mapper = new ObjectMapper();
        JsonNode chat = mapper.readTree(lastChatBody.get());
        String promptJson = chat.path("messages").path(0).path("content").asText();
        JsonNode prompt = mapper.readTree(promptJson);
        String output = prompt.path("output").asText();
        assertTrue(output.contains("type 必须来自 relationTypes"), output);
        assertTrue(output.contains("channel 必须来自 communicationChannels"), output);
        assertTrue(output.contains("fromPersonIndex"), output);
        assertTrue(output.contains("toPersonIndex"), output);
        assertTrue(output.contains("subjectPersonIndex"), output);
        assertTrue(output.contains("peerPersonIndex"), output);
        assertTrue(output.contains("occurredAt"), output);
    }
}
