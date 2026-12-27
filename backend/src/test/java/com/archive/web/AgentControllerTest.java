package com.archive.web;

import com.archive.HybridSpringSupport;

import com.archive.agent.AgentAssistService;
import com.archive.agent.OntologySuggestion;
import com.archive.agent.ReviewAssistSuggestion;
import com.archive.agent.TaggingJob;
import com.archive.agent.TaggingRun;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AgentControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @MockBean TaggingJob taggingJob;
    @MockBean AgentAssistService assistService;

    @Test
    void agentRunTriggersTaggingNow() throws Exception {
        when(taggingJob.runOnce(any(CurrentUser.class))).thenReturn(new TaggingRun(1, 1, 0, "completed", null));
        mvc.perform(post("/api/agents/tagging/run")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.processed").value(1));
    }

    @Test
    void ontologySuggestDoesNotPublish() throws Exception {
        when(assistService.ontologyVersion()).thenReturn("1");
        when(assistService.suggestOntology(any(CurrentUser.class), anyString()))
            .thenReturn(List.of(new OntologySuggestion(
                "add", "Person", "https://archive.local/ontology/archive#riskLevel",
                "风险等级", "string", "建议")));
        mvc.perform(post("/api/agents/ontology-suggest")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceText\":\"风险\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.published").value(false))
            .andExpect(jsonPath("$.data.suggestions[0].label").value("风险等级"));
    }

    @Test
    void expertFailureSurfacesAsFailedApiResponse() throws Exception {
        when(taggingJob.runOnce(any(CurrentUser.class)))
            .thenReturn(new TaggingRun(0, 0, 0, "failed", "tag expert failed"));
        mvc.perform(post("/api/agents/tagging/run")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.code").value(502));
    }

    @Test
    void reviewAssistDoesNotApprove() throws Exception {
        when(assistService.assistReview(any(CurrentUser.class), anyString(), anyString()))
            .thenReturn(new ReviewAssistSuggestion("r1", "extract", "approve", "建议通过", 0.8));
        mvc.perform(post("/api/agents/review-assist")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reviewId\":\"r1\",\"kind\":\"extract\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.approved").value(false))
            .andExpect(jsonPath("$.data.suggestion.decision").value("approve"));
    }
}
