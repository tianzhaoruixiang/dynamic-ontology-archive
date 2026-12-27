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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExportControllerTest extends HybridSpringSupport {
    private static final String EXPORT_PHONE = "13700008888";
    private static final String PERSON_NAME = "导出可见性人物";
    private static final String TAG_NAME = "导出私有标签";
    private static final String EXTRA_IRI = "https://archive.local/ontology/archive#exportWatch";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void asyncExportHidesOthersPrivateFactsAndUnauthorizedTags() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"%s"}
                    """.formatted(PERSON_NAME)))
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
                    {"https://schema.org/telephone":"%s"}
                    """.formatted(EXPORT_PHONE)))
            .andExpect(status().isOk());

        MvcResult tagCreated = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s"}
                    """.formatted(TAG_NAME)))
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

        String ownerCsv = downloadExport("mock-tgt-zhangsan", "2", "zhangsan", PERSON_NAME);
        assertTrue(ownerCsv.contains(PERSON_NAME), ownerCsv);
        assertTrue(ownerCsv.contains(EXPORT_PHONE), ownerCsv);
        assertTrue(ownerCsv.contains(TAG_NAME), ownerCsv);

        String otherCsv = downloadExport("mock-tgt-lisi", "3", "lisi", PERSON_NAME);
        assertTrue(otherCsv.contains(PERSON_NAME), otherCsv);
        assertFalse(otherCsv.contains(EXPORT_PHONE), otherCsv);
        assertFalse(otherCsv.contains(TAG_NAME), otherCsv);
    }

    @Test
    void syncExportIsRejected() throws Exception {
        mvc.perform(get("/api/exports/sync")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400))
            .andExpect(jsonPath("$.message").value("同步导出已拒绝，请提交异步导出任务"));
    }

    @Test
    void exportColumnsFollowPublishedSchema() throws Exception {
        mvc.perform(post("/api/ontology/properties")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"Person","iri":"%s","label":"导出关注","valueType":"string","multiValued":false}
                    """.formatted(EXTRA_IRI)))
            .andExpect(status().isOk());
        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk());

        String csv = downloadExport("mock-tgt-admin", "1", "admin", null);
        assertTrue(csv.contains("导出关注"), csv);
        assertTrue(csv.contains("显示名"), csv);
    }

    private String downloadExport(String tgt, String userId, String loginName, String q) throws Exception {
        String body = q == null
            ? "{\"type\":\"Person\"}"
            : "{\"type\":\"Person\",\"q\":\"" + q + "\"}";
        MvcResult submitted = mvc.perform(post("/api/exports")
                .header("tgt", tgt)
                .header("userId", userId)
                .header("loginName", loginName)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.jobId").isNotEmpty())
            .andReturn();
        String jobId = objectMapper.readTree(submitted.getResponse().getContentAsString())
            .path("data").path("jobId").asText();

        JsonNode job = awaitJob(jobId, tgt, userId, loginName);
        if (!"completed".equals(job.path("status").asText())) {
            throw new AssertionError("export did not complete: " + job);
        }

        MvcResult file = mvc.perform(get("/api/exports/" + jobId + "/file")
                .header("tgt", tgt)
                .header("userId", userId)
                .header("loginName", loginName))
            .andExpect(status().isOk())
            .andReturn();
        return file.getResponse().getContentAsString();
    }

    private JsonNode awaitJob(String jobId, String tgt, String userId, String loginName) throws Exception {
        JsonNode job = objectMapper.createObjectNode();
        for (int i = 0; i < 100; i++) {
            MvcResult result = mvc.perform(get("/api/exports/" + jobId)
                    .header("tgt", tgt)
                    .header("userId", userId)
                    .header("loginName", loginName))
                .andExpect(status().isOk())
                .andReturn();
            job = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
            String status = job.path("status").asText();
            if ("completed".equals(status) || "failed".equals(status)) {
                return job;
            }
            Thread.sleep(100);
        }
        return job;
    }
}
