package com.archive.web;

import com.archive.extract.BatchProgress;
import com.archive.extract.BatchTask;
import com.archive.extract.ExtractReview;
import com.archive.extract.ExtractService;
import com.archive.extract.TabularFileParser;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class ExtractController {
    private final ExtractService extractService;

    public ExtractController(ExtractService extractService) {
        this.extractService = extractService;
    }

    @PostMapping("/api/extract/structured")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importStructured(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        String layer = payload.get("layer") == null ? "private" : String.valueOf(payload.get("layer"));
        List<Map<String, Object>> records = readRecords(payload.get("records"));
        String batchId = extractService.submitStructured(records, layer, currentUser(request));
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/tabular", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importTabular(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "layer", defaultValue = "private") String layer,
            HttpServletRequest request) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请上传 CSV 或 Excel 文件");
        }
        List<Map<String, Object>> records = TabularFileParser.parse(file.getBytes(), file.getOriginalFilename());
        String batchId = extractService.submitStructured(
            records, layer, currentUser(request), file.getOriginalFilename());
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/tabular", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importTabularJson(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) throws Exception {
        byte[] bytes = ApiFilePayload.bytes(body);
        if (bytes.length == 0) {
            throw new IllegalArgumentException("请上传 CSV 或 Excel 文件");
        }
        String fileName = ApiFilePayload.text(body, "fileName", "upload.csv");
        String layer = ApiFilePayload.text(body, "layer", "private");
        List<Map<String, Object>> records = TabularFileParser.parse(bytes, fileName);
        String batchId = extractService.submitStructured(records, layer, currentUser(request), fileName);
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/sql", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importSql(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "layer", defaultValue = "private") String layer,
            HttpServletRequest request) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请上传 SQL 文件");
        }
        String batchId = extractService.submitSql(
            file.getBytes(), file.getOriginalFilename(), layer, currentUser(request));
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/sql", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importSqlJson(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) throws Exception {
        byte[] bytes = ApiFilePayload.bytes(body);
        if (bytes.length == 0) {
            throw new IllegalArgumentException("请上传 SQL 文件");
        }
        String fileName = ApiFilePayload.text(body, "fileName", "upload.sql");
        String layer = ApiFilePayload.text(body, "layer", "private");
        String batchId = extractService.submitSql(bytes, fileName, layer, currentUser(request));
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "layer", defaultValue = "private") String layer,
            HttpServletRequest request) throws Exception {
        String batchId = extractService.submitUnstructured(
            file.getBytes(), file.getOriginalFilename(), layer, currentUser(request));
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping(value = "/api/extract/files", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> importFileJson(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) throws Exception {
        byte[] bytes = ApiFilePayload.bytes(body);
        String fileName = ApiFilePayload.text(body, "fileName", "upload.bin");
        String layer = ApiFilePayload.text(body, "layer", "private");
        String batchId = extractService.submitUnstructured(
            bytes, fileName, layer, currentUser(request));
        return envelope(Map.of("batchId", batchId));
    }

    @PostMapping("/api/extract/batches/submit")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> submitBatch(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        return importStructured(body, request);
    }

    @PostMapping("/api/extract/batches")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> listBatches(HttpServletRequest request) {
        List<BatchTask> tasks = extractService.listBatches(currentUser(request));
        return envelope(tasks);
    }

    @PostMapping("/api/extract/batches/{batchId}")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> batchProgress(@PathVariable String batchId, HttpServletRequest request) {
        BatchProgress progress = extractService.progress(batchId, currentUser(request));
        return envelope(progress);
    }

    @PostMapping("/api/extract/batches/{batchId}/retry")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> retryBatch(@PathVariable String batchId, HttpServletRequest request) {
        String id = extractService.retryFailed(batchId, currentUser(request));
        return envelope(Map.of("batchId", id));
    }

    @PostMapping("/api/extract/reviews")
    @RequirePermission("extract:review")
    public Map<String, Object> listReviews(HttpServletRequest request) {
        return envelope(extractService.listReviews(currentUser(request)));
    }

    @PostMapping("/api/extract/reviews/{id}/approve")
    @RequirePermission("extract:review")
    public Map<String, Object> approve(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        ExtractReview review = extractService.approve(id, currentUser(request), body);
        return envelope(review);
    }

    @PostMapping("/api/extract/reviews/{id}/reject")
    @RequirePermission("extract:review")
    public Map<String, Object> reject(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Object reason = body == null ? null : body.get("reason");
        ExtractReview review = extractService.reject(
            id, reason == null ? null : String.valueOf(reason), currentUser(request));
        return envelope(review);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> readRecords(Object raw) {
        List<Map<String, Object>> records = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> record = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        record.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                    records.add(record);
                } else if (item != null) {
                    records.add(Map.of("text", String.valueOf(item)));
                }
            }
            return records;
        }
        if (raw instanceof String text && !text.isBlank()) {
            records.add(Map.of("text", text));
        }
        return records;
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
