package com.archive;

import com.archive.HybridSpringSupport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoreFlowIT extends HybridSpringSupport {
    private static final String RISK_LEVEL = "https://archive.local/ontology/archive#riskLevel";
    private static final String NAME = "https://schema.org/name";
    private static final String TELEPHONE = "https://schema.org/telephone";
    private static final String PERSON_NAME = "核心流程验收人";
    private static final String PRIVATE_PHONE = "13900007007";
    private static final String TAG_NAME = "核心流程标签";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    void loginPublishArchiveTagExtractSearch() throws Exception {
        mvc.perform(get("/api/me")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.loginName").value("admin"))
            .andExpect(jsonPath("$.data.roles[0]").value("ADMIN"));

        mvc.perform(post("/api/ontology/properties")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"Person","iri":"%s","label":"风险等级","valueType":"string","multiValued":false}
                    """.formatted(RISK_LEVEL)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/ontology/schema")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.properties[*].iri", hasItem(RISK_LEVEL)));

        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"%s":"%s","%s":"中"}
                    """.formatted(NAME, PERSON_NAME, RISK_LEVEL)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.iri").isNotEmpty())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(put("/api/archives/" + iri + "/private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"%s":"%s"}
                    """.formatted(TELEPHONE, PRIVATE_PHONE)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/archives/" + iri)
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.publicValues['%s']".formatted(NAME)).value(PERSON_NAME))
            .andExpect(jsonPath("$.data.privateValues['%s']".formatted(TELEPHONE)).value(PRIVATE_PHONE));

        mvc.perform(get("/api/archives/" + iri)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.publicValues['%s']".formatted(NAME)).value(PERSON_NAME))
            .andExpect(jsonPath("$.data.privateValues['%s']".formatted(TELEPHONE)).doesNotExist());

        MvcResult createdTag = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s"}
                    """.formatted(TAG_NAME)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.id").isNotEmpty())
            .andReturn();
        String tagId = objectMapper.readTree(createdTag.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"tagId":"%s","layer":"public"}
                    """.formatted(tagId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray())
            .andExpect(jsonPath("$.data[*].id", not(hasItem(tagId))));

        mvc.perform(post("/api/tags/" + tagId + "/grants")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"subjectType":"user","subjectId":"3"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].id", hasItem(tagId)));

        MvcResult extract = mvc.perform(post("/api/extract/structured")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"layer":"private","records":[{"text":"抽取验收人 extract-core@example.com"}]}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.batchId").isNotEmpty())
            .andReturn();
        String batchId = objectMapper.readTree(extract.getResponse().getContentAsString())
            .path("data").path("batchId").asText();

        JsonNode progress = awaitBatchProgress(batchId);
        assertTrue(isTerminal(progress.path("status").asText()),
            "batch did not finish: " + progress);
        assertTrue(progress.path("total").asInt() >= 1);
        assertTrue(progress.has("success"));
        assertTrue(progress.has("failed"));
        assertTrue(progress.has("pendingReview"));
        assertEquals(0, progress.path("failed").asInt(), progress.toString());
        int ingested = progress.path("success").asInt();
        int pendingReview = progress.path("pendingReview").asInt();
        assertTrue(ingested + pendingReview >= 1, progress.toString());
        if (ingested >= 1) {
            mvc.perform(get("/api/search")
                    .param("type", "Person")
                    .param("q", "extract-core@example.com")
                    .header("tgt", "mock-tgt-zhangsan")
                    .header("userId", "2")
                    .header("loginName", "zhangsan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        }
        if (pendingReview >= 1) {
            mvc.perform(get("/api/extract/reviews")
                    .header("tgt", "mock-tgt-admin")
                    .header("userId", "1")
                    .header("loginName", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isNotEmpty());
        }

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", PRIVATE_PHONE)
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)));

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", PRIVATE_PHONE)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.total").value(0));

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("q", PERSON_NAME)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].iri", hasItem(iri)))
            .andExpect(jsonPath("$.data.items[0].privateValues").doesNotExist());
    }

    private JsonNode awaitBatchProgress(String batchId) throws Exception {
        JsonNode data = objectMapper.createObjectNode();
        for (int i = 0; i < 120; i++) {
            MvcResult result = mvc.perform(get("/api/extract/batches/" + batchId)
                    .header("tgt", "mock-tgt-zhangsan")
                    .header("userId", "2")
                    .header("loginName", "zhangsan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.batchId").value(batchId))
                .andReturn();
            data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
            if (isTerminal(data.path("status").asText())) {
                return data;
            }
            Thread.sleep(250);
        }
        return data;
    }

    private static boolean isTerminal(String status) {
        return "completed".equals(status)
            || "failed".equals(status)
            || "pending_review".equals(status)
            || "completed_with_errors".equals(status);
    }
}
