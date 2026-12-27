package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PersonAnalysisControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @Autowired ArchiveService archiveService;

    @Test
    void analysisRequiresLogin() throws Exception {
        mvc.perform(get("/api/person-analysis").param("iri", "https://archive.local/id/person/missing"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void loggedInUserCanReadPersonAnalysis() throws Exception {
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String iri = archiveService.create("Person", Map.of("https://schema.org/name", "分析人物"), admin);
        mvc.perform(get("/api/person-analysis")
                .param("iri", iri)
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.relatedPersons").isArray())
            .andExpect(jsonPath("$.data.graph.nodes").isArray())
            .andExpect(jsonPath("$.data.stats.byChannel").exists());
    }

    @Test
    void invisiblePersonReturnsNotFound() throws Exception {
        CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
        String hidden = archiveService.ingestNew(
            "Person", Map.of("https://schema.org/name", "仅私有分析"), "private", owner);
        mvc.perform(get("/api/person-analysis")
                .param("iri", hidden)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(404));
    }
}
