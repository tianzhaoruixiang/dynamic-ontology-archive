package com.archive.qianxun;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.archive.extract.ExtractExpertException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QianxunClientTest {
    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastUserId = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/QianXunService/v1/models", exchange -> {
            lastUserId.set(exchange.getRequestHeaders().getFirst("userId"));
            byte[] body = "{\"data\":[{\"id\":\"extract-expert\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastUserId.set(exchange.getRequestHeaders().getFirst("userId"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String json = """
                {"choices":[{"message":{"content":"{\\"persons\\":[],\\"organizations\\":[],\\"relations\\":[],\\"unaligned\\":[]}"}}]}
                """;
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/QianXunService/data/files/upload", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastUserId.set(exchange.getRequestHeaders().getFirst("userId"));
            byte[] body = "{\"data\":{\"fileId\":\"file-1\"}}".getBytes(StandardCharsets.UTF_8);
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
    void chatCompletionsUsesConfiguredProfileWithoutSpaceId() {
        QianxunProperties properties = new QianxunProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setExtractProfile("extract-expert");
        QianxunClient client = new QianxunClient(properties);
        String content = client.chat(2, "extract-expert", "extract");
        assertTrue(content.contains("persons"));
        assertEquals("2", lastUserId.get());
        assertEquals("/QianXunService/v1/chat/completions", lastPath.get());
        assertTrue(lastBody.get().contains("\"model\":\"extract-expert\""));
        assertTrue(lastBody.get().contains("\"stream\":false"));
        assertFalse(lastBody.get().contains("spaceId"));
    }

    @Test
    void uploadSendsUserIdHeader() {
        QianxunProperties properties = new QianxunProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        QianxunClient client = new QianxunClient(properties);
        String fileId = client.upload(2, "resume.txt", "hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("file-1", fileId);
        assertEquals("2", lastUserId.get());
        assertEquals("/QianXunService/data/files/upload", lastPath.get());
    }

    @Test
    void chatSurfacesMockMissingApiKeyError() throws IOException {
        server.stop(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/QianXunService/v1/chat/completions", exchange -> {
            byte[] body = "{\"error\":\"未配置大模型\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        QianxunProperties properties = new QianxunProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        QianxunClient client = new QianxunClient(properties);
        ExtractExpertException error = assertThrows(
            ExtractExpertException.class,
            () -> client.chat(2, "extract-expert", "extract")
        );
        assertTrue(error.getMessage().contains("未配置大模型"), error.getMessage());
    }
}
