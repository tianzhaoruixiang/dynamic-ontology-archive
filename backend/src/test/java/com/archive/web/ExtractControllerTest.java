package com.archive.web;

import com.archive.HybridSpringSupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExtractControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void sqlImportReturnsBatchId() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "people.sql", "application/sql",
            "INSERT INTO tbl_basic_archive_person (chinese_name) VALUES ('甲');".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/api/extract/sql")
                .file(file)
                .param("layer", "private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.batchId").isNotEmpty());
    }

    @Test
    void structuredImportReturnsBatchId() throws Exception {
        MvcResult result = mvc.perform(post("/api/extract/structured")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"layer":"private","records":[{"text":"赵六 zhao@example.com"}]}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.batchId").isNotEmpty())
            .andReturn();
        String batchId = objectMapper.readTree(result.getResponse().getContentAsString())
            .path("data").path("batchId").asText();
        mvc.perform(get("/api/extract/batches/" + batchId)
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.batchId").value(batchId));
    }

    @Test
    void batchSubmitReturnsWithinThreeSeconds() throws Exception {
        long started = System.currentTimeMillis();
        mvc.perform(post("/api/extract/batches")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"layer":"private","records":[{"text":"赵六 zhao@example.com"}]}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.batchId").isNotEmpty());
        assertTrue(System.currentTimeMillis() - started < 3_000);
    }

    @Test
    void progressIsLimitedToImporterOrAdmin() throws Exception {
        MvcResult result = mvc.perform(post("/api/extract/batches")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"layer":"private","records":[{"text":"赵六 zhao@example.com"}]}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String batchId = objectMapper.readTree(result.getResponse().getContentAsString())
            .path("data").path("batchId").asText();
        mvc.perform(get("/api/extract/batches/" + batchId)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/extract/batches/" + batchId)
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").exists())
            .andExpect(jsonPath("$.data.success").exists())
            .andExpect(jsonPath("$.data.failed").exists())
            .andExpect(jsonPath("$.data.pendingReview").exists());
    }

    @Test
    void csvUploadCreatesStructuredBatch() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "people.csv",
            "text/csv",
            "姓名,邮箱\n林档案,lin@example.com\n".getBytes(StandardCharsets.UTF_8)
        );
        MvcResult result = mvc.perform(multipart("/api/extract/tabular")
                .file(file)
                .param("layer", "private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.batchId").isNotEmpty())
            .andReturn();
        String batchId = objectMapper.readTree(result.getResponse().getContentAsString())
            .path("data").path("batchId").asText();
        mvc.perform(get("/api/extract/batches/" + batchId)
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(1));
    }

    @Test
    void listBatchesShowsSubmittedTasksToImporter() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "people.csv",
            "text/csv",
            "姓名,邮箱\n任务列表,list@example.com\n".getBytes(StandardCharsets.UTF_8)
        );
        MvcResult result = mvc.perform(multipart("/api/extract/tabular")
                .file(file)
                .param("layer", "private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.batchId").isNotEmpty())
            .andReturn();
        String batchId = objectMapper.readTree(result.getResponse().getContentAsString())
            .path("data").path("batchId").asText();
        mvc.perform(get("/api/extract/batches")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data[?(@.batchId=='" + batchId + "')].status").isNotEmpty())
            .andExpect(jsonPath("$.data[?(@.batchId=='" + batchId + "')].filename").value("people.csv"))
            .andExpect(jsonPath("$.data[?(@.batchId=='" + batchId + "')].kind").value("structured"));
        mvc.perform(get("/api/extract/batches")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.batchId=='" + batchId + "')]").isEmpty());
    }
}
