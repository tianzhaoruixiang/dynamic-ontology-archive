package com.archive.platform;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertThrows;

class PlatformClientMalformedResponseTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void nonZeroLoginCodeThrowsUnauthorized() throws Exception {
        PlatformClient client = clientWith(
            "{\"code\":500,\"data\":null,\"message\":\"platform error\"}",
            "{\"code\":0,\"data\":{\"permissions\":[\"*\"]},\"message\":\"success\"}"
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    @Test
    void emptyLoginBodyThrowsUnauthorized() throws Exception {
        PlatformClient client = clientWith(
            "",
            "{\"code\":0,\"data\":{\"permissions\":[\"*\"]},\"message\":\"success\"}"
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    @Test
    void nullLoginDataThrowsUnauthorized() throws Exception {
        PlatformClient client = clientWith(
            "{\"code\":0,\"data\":null,\"message\":\"success\"}",
            "{\"code\":0,\"data\":{\"permissions\":[\"*\"]},\"message\":\"success\"}"
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    @Test
    void malformedLoginJsonThrowsUnauthorized() throws Exception {
        PlatformClient client = clientWith(
            "{not-json",
            "{\"code\":0,\"data\":{\"permissions\":[\"*\"]},\"message\":\"success\"}"
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    @Test
    void nonZeroPermissionsCodeFailsLogin() throws Exception {
        PlatformClient client = clientWith(
            validLoginBody(),
            "{\"code\":500,\"data\":null,\"message\":\"permission error\"}"
        );
        assertThrows(RuntimeException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    @Test
    void missingPermissionsDataFailsLogin() throws Exception {
        PlatformClient client = clientWith(
            validLoginBody(),
            "{\"code\":0,\"data\":null,\"message\":\"success\"}"
        );
        assertThrows(RuntimeException.class,
            () -> client.loginVerify("mock-tgt-admin", "1", "admin"));
    }

    private PlatformClient clientWith(String loginBody, String permissionsBody) throws IOException {
        AtomicReference<String> login = new AtomicReference<>(loginBody);
        AtomicReference<String> permissions = new AtomicReference<>(permissionsBody);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/CloudUserManagement/rest/UserManageRestService/loginVerify", exchange -> {
            write(exchange, login.get());
        });
        server.createContext("/CloudAuthorization/rest/CloudAuthorizationRestService/getUserPermissions", exchange -> {
            write(exchange, permissions.get());
        });
        server.start();
        int port = server.getAddress().getPort();
        return new PlatformClient(RestClient.builder().baseUrl("http://127.0.0.1:" + port).build());
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String validLoginBody() {
        return "{\"code\":0,\"data\":{\"userId\":1,\"loginName\":\"admin\",\"trueName\":\"管理员\","
            + "\"departmentId\":10000,\"roles\":[{\"roleCode\":\"ADMIN\"}]},\"message\":\"success\"}";
    }
}
