package com.archive.platform;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;

class PlatformClientTest {
    @Test
    void loginVerifyReadsAdminProfile() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser user = client.loginVerify("mock-tgt-admin", "1", "admin");
        assertEquals(1L, user.userId());
        assertEquals("admin", user.loginName());
        assertTrue(user.roles().contains("ADMIN"));
    }

    @Test
    void expiredTgtThrowsUnauthorized() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("expired", "1", "admin"));
    }

    @Test
    void loginVerifyFillsAdminPermissions() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser user = client.loginVerify("mock-tgt-admin", "1", "admin");
        assertTrue(user.permissions().contains("*"));
        assertTrue(client.hasPermission(user, "archive:read"));
    }

    @Test
    void nonAdminWithoutArchiveReadIsDenied() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser user = client.loginVerify("mock-tgt-zhangsan", "2", "zhangsan");
        assertFalse(user.roles().contains("ADMIN"));
        assertFalse(user.permissions().contains("archive:read"));
        assertFalse(client.hasPermission(user, "archive:read"));
    }

    @Test
    void devGrantAllAllowsArchivePermissionsForLoggedInUser() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build(),
            true
        );
        CurrentUser user = client.loginVerify("mock-tgt-zhangsan", "2", "zhangsan");
        assertTrue(client.hasPermission(user, "archive:read"));
        assertTrue(client.hasPermission(user, "archive:write"));
        assertTrue(client.hasPermission(user, "archive:import"));
        assertTrue(client.hasPermission(user, "ontology:manage"));
        assertFalse(client.hasPermission(user, "archive:admin-only"));
    }

    @Test
    void loginVerifyLoadsUserGroups() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser zhangsan = client.loginVerify("mock-tgt-zhangsan", "2", "zhangsan");
        CurrentUser lisi = client.loginVerify("mock-tgt-lisi", "3", "lisi");
        assertTrue(zhangsan.userGroups().contains("2"));
        assertTrue(lisi.userGroups().contains("3"));
        assertFalse(zhangsan.userGroups().contains("3"));
    }
}
