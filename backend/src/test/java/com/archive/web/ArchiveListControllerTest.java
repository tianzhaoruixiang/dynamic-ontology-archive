package com.archive.web;

import com.archive.HybridSpringSupport;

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
class ArchiveListControllerTest extends HybridSpringSupport {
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
                .param("size", "100")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.items[*].publicValues['https://schema.org/name']", hasItem("列表人物")))
            .andExpect(jsonPath("$.data.size").value(100));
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
                .param("size", "100")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.size").value(100));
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
                .param("size", "100")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].publicValues['https://schema.org/telephone']")
                .doesNotExist());

        JsonNode zhangsanList = objectMapper.readTree(mvc.perform(get("/api/persons")
                .param("size", "100")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
        boolean found = false;
        for (JsonNode item : zhangsanList.path("data").path("items")) {
            if (iri.equals(item.path("iri").asText())) {
                found = true;
                break;
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(found);
    }

    @Test
    void listShowsOwnerAndAdminDisplayNameForPrivateOnlyPerson() throws Exception {
        MvcResult created = mvc.perform(post("/api/extract/structured")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"layer":"private","records":[{"text":"钱七 private-list@example.com"}]}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String batchId = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("batchId").asText();
        String iri = null;
        for (int i = 0; i < 40; i++) {
            JsonNode progress = objectMapper.readTree(mvc.perform(get("/api/extract/batches/" + batchId)
                    .header("tgt", "mock-tgt-lisi")
                    .header("userId", "3")
                    .header("loginName", "lisi"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString()).path("data");
            if ("completed".equals(progress.path("status").asText())
                || "pending_review".equals(progress.path("status").asText())
                || "failed".equals(progress.path("status").asText())
                || "completed_with_errors".equals(progress.path("status").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        JsonNode ownerSearch = objectMapper.readTree(mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "钱七")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
        iri = ownerSearch.path("data").path("items").path(0).path("iri").asText();
        org.junit.jupiter.api.Assertions.assertFalse(iri.isBlank());

        mvc.perform(get("/api/persons")
                .param("size", "100")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].displayName", hasItem("钱七")))
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].publicValues['https://schema.org/email']")
                .doesNotExist());

        mvc.perform(get("/api/persons")
                .param("size", "100")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].displayName", hasItem("钱七")));

        mvc.perform(get("/api/persons")
                .param("size", "100")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", not(hasItem(iri))));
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
                .param("size", "100")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].privateValues").doesNotExist())
            .andExpect(jsonPath("$.data.items[*].adminPrivateByUser").doesNotExist())
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].publicValues['https://schema.org/telephone']")
                .doesNotExist());

        mvc.perform(get("/api/persons")
                .param("size", "100")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].privateValues").doesNotExist())
            .andExpect(jsonPath("$.data.items[*].adminPrivateByUser").doesNotExist())
            .andExpect(jsonPath("$.data.items[?(@.iri=='" + iri + "')].publicValues['https://schema.org/name']",
                hasItem("列表隐私")));
    }

    @Test
    void listPersonsPaginatesWithDefaultAndMaxSize() throws Exception {
        mvc.perform(get("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.size").value(20))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.items").isArray());

        mvc.perform(get("/api/persons")
                .param("size", "1000")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.size").value(100));
    }

    @Test
    void listOrgsPaginatesWithDefaultAndMaxSize() throws Exception {
        mvc.perform(get("/api/orgs")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.size").value(20))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.items").isArray());

        mvc.perform(get("/api/orgs")
                .param("size", "1000")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.size").value(100));
    }
}
