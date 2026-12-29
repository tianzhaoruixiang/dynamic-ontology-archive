package com.archive.qianxun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * In-process fake DeepSeek server used by tests to avoid calling the real
 * DeepSeek service.
 */
public final class FakeDeepSeekServer implements AutoCloseable {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern EMAIL =
        Pattern.compile("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHINESE_NAME = Pattern.compile("[\\u4e00-\\u9fa5]{2,8}");

    private final HttpServer server;

    private FakeDeepSeekServer(HttpServer server) {
        this.server = server;
    }

    public static FakeDeepSeekServer start() {
        return start(0);
    }

    public static FakeDeepSeekServer start(int port) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/chat/completions", exchange -> {
                if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())
                    || !"/chat/completions".equals(exchange.getRequestURI().getPath())) {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                String body = new String(exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
                String prompt = promptFromMessages(MAPPER.readTree(body == null || body.isBlank() ? "{}" : body)
                    .path("messages"));
                String content = extractFromFakePrompt(prompt);
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("choices", List.of(Map.of(
                    "message", Map.of("role", "assistant", "content", content))));
                byte[] bytes = MAPPER.writeValueAsBytes(response);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.setExecutor(Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "fake-deepseek");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            return new FakeDeepSeekServer(server);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    static String extractFromFakePrompt(String prompt) {
        String source = readSource(prompt);
        List<Map<String, Object>> properties = new ArrayList<>();
        Matcher name = CHINESE_NAME.matcher(source);
        if (name.find()) {
            properties.add(property("https://schema.org/name", name.group()));
        }
        Matcher email = EMAIL.matcher(source);
        if (email.find()) {
            properties.add(property("https://schema.org/email", email.group()));
        }
        Map<String, Object> person = new LinkedHashMap<>();
        person.put("properties", properties);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("persons", properties.isEmpty() ? List.of() : List.of(person));
        result.put("organizations", List.of());
        result.put("relations", List.of());
        result.put("personRelations", List.of());
        result.put("communications", List.of());
        result.put("unaligned", List.of());
        try {
            return MAPPER.writeValueAsString(result);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String promptFromMessages(JsonNode messages) {
        List<String> contents = new ArrayList<>();
        if (messages != null && messages.isArray()) {
            for (JsonNode item : messages) {
                String content = item != null && item.has("content")
                    ? item.get("content").asText("") : "";
                contents.add(content);
                try {
                    JsonNode parsed = MAPPER.readTree(content);
                    if (parsed != null && parsed.isObject()
                        && parsed.has("source") && parsed.get("source").isTextual()) {
                        return content;
                    }
                } catch (Exception ignored) {
                    // system prompts are not JSON; keep looking for the user payload
                }
            }
        }
        return String.join("\n", contents);
    }

    private static String readSource(String prompt) {
        String fallback = prompt == null ? "" : prompt;
        try {
            JsonNode parsed = MAPPER.readTree(fallback);
            if (parsed != null && parsed.isObject()
                && parsed.has("source") && parsed.get("source").isTextual()) {
                return parsed.get("source").asText();
            }
        } catch (Exception ignored) {
            return fallback;
        }
        return fallback;
    }

    private static Map<String, Object> property(String iri, String value) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("iri", iri);
        property.put("value", value);
        property.put("confidence", 0.96);
        property.put("evidence", value);
        return property;
    }
}
