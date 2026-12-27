package com.archive.web;

import com.archive.HybridSpringSupport;

import com.archive.archive.ArchiveService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SearchControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired ArchiveService archiveService;

    @Test
    void searchHidesOthersPrivatePhoneAndUnauthorizedTag() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"检索隐私"}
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

        MvcResult tagCreated = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"仅创建者可见"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String tagId = objectMapper.readTree(tagCreated.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tagId\":\"" + tagId + "\",\"layer\":\"public\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "13800000009")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.total").value(0));

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("tag", tagId)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(0));

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "检索隐私")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.items[0].privateValues").doesNotExist())
            .andExpect(jsonPath("$.data.size").value(20));
    }

    @Test
    void searchCombinesMultipleTagsWithAnd() throws Exception {
        MvcResult first = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"组合筛选甲"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String bothIri = objectMapper.readTree(first.getResponse().getContentAsString())
            .path("data").path("iri").asText();
        MvcResult second = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"组合筛选乙"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String oneIri = objectMapper.readTree(second.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        String focusId = objectMapper.readTree(mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"组合重点"}
                    """))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString()).path("data").path("id").asText();
        String pendingId = objectMapper.readTree(mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"组合待核"}
                    """))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString()).path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + bothIri + "/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tagId\":\"" + focusId + "\",\"layer\":\"public\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/archives/" + bothIri + "/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tagId\":\"" + pendingId + "\",\"layer\":\"public\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/archives/" + oneIri + "/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tagId\":\"" + focusId + "\",\"layer\":\"public\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("tag", focusId)
                .param("tag", pendingId)
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(bothIri)))
            .andExpect(jsonPath("$.data.items[*].iri", org.hamcrest.Matchers.not(hasItem(oneIri))));
    }

    @Test
    void searchCapsPageSizeAtOneHundred() throws Exception {
        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("size", "1000")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.size").value(100));
    }

    @Test
    void writeThenSearchFindsUpdatedPublicValue() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"写入后检索"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        JsonNode page = objectMapper.readTree(mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "写入后检索")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
        boolean found = false;
        for (JsonNode item : page.path("data").path("items")) {
            if (iri.equals(item.path("iri").asText())) {
                found = true;
                break;
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(found);
    }

    @Test
    void adminSearchOnOthersPrivatePhoneDoesNotWriteAudit() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"检索审计人物"}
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
                    {"https://schema.org/telephone":"13900001111"}
                    """))
            .andExpect(status().isOk());

        int before = archiveService.auditRecords().size();
        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "检索审计人物")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)));
        org.junit.jupiter.api.Assertions.assertEquals(before, archiveService.auditRecords().size());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", "13900001111")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.items[0].privateValues").doesNotExist());

        org.junit.jupiter.api.Assertions.assertEquals(before, archiveService.auditRecords().size());
    }

    @Test
    void personSearchReturnsFacetsAndRejectsInvalidFacetFilters() throws Exception {
        mvc.perform(get("/api/search")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.facets").isArray())
            .andExpect(jsonPath("$.data.elapsedMs").isNumber());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("facetFilters", "[]")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("facetFilters", "null")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest());

        mvc.perform(get("/api/search")
                .param("type", "Organization")
                .param("facetFilters", "{\"https://schema.org/gender\":[\"男\"]}")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest());
    }
}
