package com.archive.web;

import com.archive.HybridSpringSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import com.archive.platform.RequirePermission;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "archive.platform.dev-grant-all=false")
@AutoConfigureMockMvc
@Import(PermissionInterceptorTest.ProbeConfig.class)
class PermissionInterceptorTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void nonAdminWithoutPermissionReturnsForbidden() throws Exception {
        mvc.perform(get("/api/permission-probe")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void adminWithStarPermissionCanAccessProtectedEndpoint() throws Exception {
        mvc.perform(get("/api/permission-probe")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk());
    }

    @TestConfiguration
    static class ProbeConfig {
        @RestController
        static class PermissionProbeController {
            @PostMapping("/api/permission-probe")
            @RequirePermission("archive:read")
            public Map<String, String> probe() {
                return Map.of("ok", "true");
            }
        }
    }
}
