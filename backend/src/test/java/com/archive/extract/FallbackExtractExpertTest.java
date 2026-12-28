package com.archive.extract;

import com.archive.qianxun.LlmProperties;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FallbackExtractExpertTest {
    private HttpServer qianxun;
    private HttpServer llm;

    @AfterEach
    void stopServers() {
        if (qianxun != null) {
            qianxun.stop(0);
        }
        if (llm != null) {
            llm.stop(0);
        }
    }

    @Test
    void structuredExtractUsesDeepSeekWhenImportExpertIsNotConfigured() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        llm = startLlm(auth, body, """
            {"persons":[{"properties":[{"iri":"https://schema.org/name","value":"林档案","confidence":0.96,"evidence":"林档案"}]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        qianxun = startQianxun(new AtomicInteger(), "extract-expert");

        FallbackExtractExpert expert = expert("", llmUrl());
        String raw = expert.extract(structuredCall());

        assertTrue(raw.contains("林档案"));
        assertEquals("Bearer test-key", auth.get());
        assertTrue(body.get().contains("deepseek-flash"));
        assertTrue(body.get().contains("林档案"));
        assertTrue(body.get().contains("\"thinking\""));
        assertTrue(body.get().contains("\"disabled\""));
    }

    @Test
    void structuredExtractNormalizesFlatDeepSeekJsonIntoExpertContract() throws Exception {
        llm = startLlm(new AtomicReference<>(), new AtomicReference<>(), """
            {"persons":[
              {"iri":"https://schema.org/name","value":"沈知行","confidence":0.99,"evidence":"姓名"},
              {"iri":"https://schema.org/identifier","value":"330106198807161234","confidence":0.99,"evidence":"证件号码"}
            ],"organizations":[
              {"iri":"https://schema.org/name","value":"东海研究院","confidence":0.95,"evidence":"任职机构"}
            ],"relations":[
              {"subject":"沈知行","predicate":"https://schema.org/worksFor","object":"东海研究院","confidence":0.95}
            ],"unaligned":[]}
            """);
        qianxun = startQianxun(new AtomicInteger(), "extract-expert");

        String raw = expert("", llmUrl()).extract(structuredCall());
        var root = new ObjectMapper().readTree(raw);

        assertEquals(1, root.get("persons").size());
        assertEquals("沈知行", root.get("persons").get(0).get("properties").get(0).get("value").asText());
        assertEquals("330106198807161234", root.get("persons").get(0).get("properties").get(1).get("value").asText());
        assertEquals(1, root.get("organizations").size());
        assertEquals("东海研究院", root.get("organizations").get(0).get("properties").get(0).get("value").asText());
        assertEquals(0, root.get("relations").get(0).get("personIndex").asInt());
        assertEquals(0, root.get("relations").get(0).get("organizationIndex").asInt());
        assertEquals("https://schema.org/worksFor", root.get("relations").get(0).get("property").asText());
    }

    @Test
    void configuredImportExpertIsPreferredOverDeepSeek() throws Exception {
        AtomicInteger qianxunCalls = new AtomicInteger();
        AtomicInteger llmCalls = new AtomicInteger();
        qianxun = startQianxun(qianxunCalls, "extract-expert");
        llm = startLlm(new AtomicReference<>(), new AtomicReference<>(), """
            {"persons":[],"organizations":[],"relations":[],"unaligned":[]}
            """, llmCalls);

        FallbackExtractExpert expert = expert("extract-expert", llmUrl());
        String raw = expert.extract(structuredCall());

        assertTrue(raw.contains("专家人物"));
        assertEquals(1, qianxunCalls.get());
        assertEquals(0, llmCalls.get());
    }

    @Test
    void unstructuredExtractStillRequiresImportExpert() throws Exception {
        llm = startLlm(new AtomicReference<>(), new AtomicReference<>(), """
            {"persons":[],"organizations":[],"relations":[],"unaligned":[]}
            """);
        qianxun = startQianxun(new AtomicInteger(), "extract-expert");
        FallbackExtractExpert expert = expert("", llmUrl());

        ExtractExpertException error = assertThrows(
            ExtractExpertException.class,
            () -> expert.extract(new ExtractCall(1, "unstructured", null, "resume.txt", "file-1", List.of(), List.of(), List.of()))
        );
        assertTrue(error.getMessage().contains("导入专家"));
    }

    private FallbackExtractExpert expert(String extractProfile, String llmBaseUrl) {
        QianxunProperties qianxunProperties = new QianxunProperties();
        qianxunProperties.setBaseUrl("http://127.0.0.1:" + qianxun.getAddress().getPort());
        qianxunProperties.setExtractProfile(extractProfile);
        LlmProperties llmProperties = new LlmProperties();
        llmProperties.setBaseUrl(llmBaseUrl);
        llmProperties.setApiKey("test-key");
        llmProperties.setModel("deepseek-flash");
        llmProperties.setTimeoutMs(5000);
        return new FallbackExtractExpert(new QianxunClient(qianxunProperties), llmProperties);
    }

    private String llmUrl() {
        return "http://127.0.0.1:" + llm.getAddress().getPort();
    }

    private static ExtractCall structuredCall() {
        return new ExtractCall(
            1,
            "structured",
            "[{\"姓名\":\"林档案\",\"邮箱\":\"lin@example.com\"}]",
            null,
            null,
            List.of(Map.of("iri", "https://schema.org/name", "label", "显示名")),
            List.of(),
            List.of()
        );
    }

    private HttpServer startQianxun(AtomicInteger calls, String modelId) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/QianXunService/v1/models", exchange -> {
            byte[] body = ("{\"data\":[{\"id\":\"" + modelId + "\"}]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            String content = "{\"persons\":[{\"properties\":[{\"iri\":\"https://schema.org/name\",\"value\":\"专家人物\",\"confidence\":0.95,\"evidence\":\"专家人物\"}]}],\"organizations\":[],\"relations\":[],\"unaligned\":[]}";
            byte[] body = completion(content);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer startLlm(AtomicReference<String> auth, AtomicReference<String> body, String content) throws IOException {
        return startLlm(auth, body, content, new AtomicInteger());
    }

    private HttpServer startLlm(
            AtomicReference<String> auth,
            AtomicReference<String> body,
            String content,
            AtomicInteger calls) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            calls.incrementAndGet();
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = completion(content.trim());
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static byte[] completion(String content) {
        try {
            return new ObjectMapper().writeValueAsBytes(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", content)))
            ));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
