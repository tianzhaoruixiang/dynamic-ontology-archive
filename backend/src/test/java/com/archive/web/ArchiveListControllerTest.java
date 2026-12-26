package com.archive.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ArchiveListControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void listPersonsReturnsVisibleArchives() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"列表人物"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data[*].publicValues['https://schema.org/name']", hasItem("列表人物")));
    }

    @Test
    void listOrgsReturnsVisibleArchives() throws Exception {
        MvcResult created = mvc.perform(post("/api/orgs")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"列表机构"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(get("/api/orgs")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data[*].iri", hasItem(iri)));
    }

    @Test
    void listHidesPrivateOnlyArchivesFromOtherUsers() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"仅私有补充"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(put("/api/archives/" + iri + "/private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/telephone":"13800000009"}
                    """))
            .andExpect(status().isOk());

        mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data[?(@.iri=='" + iri + "')].publicValues['https://schema.org/telephone']")
                .doesNotExist());

        JsonNode zhangsanList = objectMapper.readTree(mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
        boolean found = false;
        for (JsonNode item : zhangsanList.path("data")) {
            if (iri.equals(item.path("iri").asText())) {
                found = true;
                break;
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(found);
    }

    @Test
    void listDoesNotReturnPrivateOverlaysOrAdminPrivateValues() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"列表隐私"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(put("/api/archives/" + iri + "/private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/telephone":"13800000009"}
                    """))
            .andExpect(status().isOk());

        mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].privateValues").doesNotExist())
            .andExpect(jsonPath("$.data[*].adminPrivateByUser").doesNotExist())
            .andExpect(jsonPath("$.data[?(@.iri=='" + iri + "')].publicValues['https://schema.org/telephone']")
                .doesNotExist());

        mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].privateValues").doesNotExist())
            .andExpect(jsonPath("$.data[*].adminPrivateByUser").doesNotExist())
            .andExpect(jsonPath("$.data[?(@.iri=='" + iri + "')].publicValues['https://schema.org/name']",
                hasItem("列表隐私")));
    }
}
