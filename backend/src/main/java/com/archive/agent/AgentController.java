package com.archive.agent;

import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AgentController {
    private final TaggingJob taggingJob;
    private final AgentAssistService assistService;

    public AgentController(TaggingJob taggingJob, AgentAssistService assistService) {
        this.taggingJob = taggingJob;
        this.assistService = assistService;
    }

    @PostMapping("/api/agents/tagging/run")
    @RequirePermission("agent:run")
    public Map<String, Object> runTagging(HttpServletRequest request) {
        TaggingRun run = taggingJob.runOnce(currentUser(request));
        if (run != null && "failed".equals(run.status())) {
            throw new AgentExpertException(run.error() == null ? "tag expert failed" : run.error());
        }
        return envelope(run);
    }

    @GetMapping("/api/agents/tag-reviews")
    @RequirePermission("tag:review")
    public Map<String, Object> listTagReviews(HttpServletRequest request) {
        return envelope(taggingJob.listReviews(currentUser(request)));
    }

    @PostMapping("/api/agents/tag-reviews/{id}/approve")
    @RequirePermission("tag:review")
    public Map<String, Object> approveTagReview(@PathVariable String id, HttpServletRequest request) {
        return envelope(taggingJob.approve(id, currentUser(request)));
    }

    @PostMapping("/api/agents/tag-reviews/{id}/reject")
    @RequirePermission("tag:review")
    public Map<String, Object> rejectTagReview(@PathVariable String id, HttpServletRequest request) {
        return envelope(taggingJob.reject(id, currentUser(request)));
    }

    @PostMapping("/api/agents/ontology-suggest")
    @RequirePermission(anyOf = {"ontology:manage", "agent:run"})
    public Map<String, Object> ontologySuggest(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Object source = body == null ? null : body.get("sourceText");
        String versionBefore = assistService.ontologyVersion();
        var suggestions = assistService.suggestOntology(
            currentUser(request), source == null ? "" : String.valueOf(source));
        String versionAfter = assistService.ontologyVersion();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("suggestions", suggestions);
        data.put("published", false);
        data.put("ontologyVersion", versionAfter);
        data.put("versionUnchanged", versionBefore.equals(versionAfter));
        return envelope(data);
    }

    @PostMapping("/api/agents/review-assist")
    @RequirePermission(anyOf = {"extract:review", "tag:review", "agent:run"})
    public Map<String, Object> reviewAssist(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        Object reviewId = payload.get("reviewId");
        Object kind = payload.get("kind");
        ReviewAssistSuggestion suggestion = assistService.assistReview(
            currentUser(request),
            reviewId == null ? null : String.valueOf(reviewId),
            kind == null ? "extract" : String.valueOf(kind));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("suggestion", suggestion);
        data.put("approved", false);
        return envelope(data);
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }

    private static Map<String, Object> envelope(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
