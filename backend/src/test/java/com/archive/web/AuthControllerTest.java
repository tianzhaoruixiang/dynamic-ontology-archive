package com.archive.web;

import com.archive.HybridSpringSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void missingTgtReturnsUnauthorized() throws Exception {
        mvc.perform(get("/api/me")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void expiredTgtReturnsUnauthorized() throws Exception {
        mvc.perform(get("/api/me")
                .header("tgt", "expired")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void adminCanAccessMe() throws Exception {
        mvc.perform(get("/api/me")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.message").value("success"))
            .andExpect(jsonPath("$.data.userId").value(1))
            .andExpect(jsonPath("$.data.loginName").value("admin"))
            .andExpect(jsonPath("$.data.roles[0]").value("ADMIN"));
    }

    @Test
    void healthRemainsUnauthenticated() throws Exception {
        mvc.perform(get("/api/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("up"))
            .andExpect(jsonPath("$.code").doesNotExist());
    }
}
