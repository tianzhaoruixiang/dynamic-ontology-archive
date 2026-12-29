package com.archive.web;

import com.archive.HybridSpringSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ApiContractTest extends HybridSpringSupport {
    private static final String NAME = "https://schema.org/name";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void envelopeCarriesIdentityAndReturnsStandardResponse() throws Exception {
        mvc.perform(post("/api/me")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.message").value("success"))
            .andExpect(jsonPath("$.data.loginName").value("admin"));
    }

    @Test
    void jsonArgDrivesListCreateAndSearchActions() throws Exception {
        mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of("page", 1, "size", 20), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.items").isArray());

        MvcResult created = mvc.perform(post("/api/persons/create")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(NAME, "接口契约人物"), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andReturn();
        String iri = mapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();
        assertTrue(iri.startsWith("https://"));

        mvc.perform(post("/api/search")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(
                    "type", "Person", "q", "接口契约人物", "page", 1, "size", 20,
                    "tag", java.util.List.of()), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.items[0].iri").value(iri));
    }

    @Test
    void uploadAndDownloadUseBase64Envelope() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons/create")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(NAME, "附件契约人物"), 1, "admin")))
            .andExpect(status().isOk())
            .andReturn();
        String iri = mapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();
        byte[] png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

        MvcResult uploaded = mvc.perform(post("/api/archives/" + iri + "/avatar")
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(
                    "fileName", "face.png",
                    "contentType", "image/png",
                    "layer", "private",
                    "contentBase64", Base64.getEncoder().encodeToString(png)), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andReturn();
        String url = mapper.readTree(uploaded.getResponse().getContentAsString())
            .path("data").path("url").asText();

        mvc.perform(post(url)
                .header("tgt", "mock-tgt-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content(envelope(Map.of(), 1, "admin")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.contentType").value("image/png"))
            .andExpect(jsonPath("$.data.contentBase64").value(Base64.getEncoder().encodeToString(png)));
    }

    private String envelope(Object jsonArg, long userId, String loginName) throws Exception {
        Map<String, Object> general = new LinkedHashMap<>();
        general.put("userId", userId);
        general.put("loginName", loginName);
        general.put("userIp", "127.0.0.1");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonArg", jsonArg);
        body.put("generalArgument", general);
        return mapper.writeValueAsString(body);
    }
}
