package com.archive.web;

import com.archive.export.ExportJobView;
import com.archive.export.ExportService;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class ExportController {
    private final ExportService exportService;

    public ExportController(ExportService exportService) {
        this.exportService = exportService;
    }

    @PostMapping("/api/exports")
    @RequirePermission("archive:read")
    public Map<String, Object> submit(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        ExportJobView job = exportService.submit(body == null ? Map.of() : body, currentUser(request));
        return envelope(job);
    }

    @PostMapping("/api/exports/sync")
    @RequirePermission("archive:read")
    public Map<String, Object> syncRejected() {
        throw new IllegalArgumentException("同步导出已拒绝，请提交异步导出任务");
    }

    @PostMapping("/api/exports/{jobId}")
    @RequirePermission("archive:read")
    public Map<String, Object> status(@PathVariable String jobId, HttpServletRequest request) {
        return envelope(exportService.get(jobId, currentUser(request)));
    }

    @PostMapping("/api/exports/{jobId}/file")
    @RequirePermission("archive:read")
    public Object file(@PathVariable String jobId, HttpServletRequest request) {
        byte[] csv = exportService.file(jobId, currentUser(request));
        if (ApiFilePayload.jsonRequest(request)) {
            return ApiFilePayload.fileEnvelope(csv, "text/csv; charset=UTF-8", "archives.csv");
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"archives.csv\"")
            .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
            .body(csv);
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
