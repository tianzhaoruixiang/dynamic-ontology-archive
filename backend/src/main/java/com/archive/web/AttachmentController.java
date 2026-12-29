package com.archive.web;

import com.archive.attachment.AttachmentService;
import com.archive.avatar.AvatarContent;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AttachmentController {
    private final AttachmentService attachments;

    public AttachmentController(AttachmentService attachments) {
        this.attachments = attachments;
    }

    @PostMapping(value = "/api/archives/**", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PathSuffix("/attachments")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file, HttpServletRequest request) throws Exception {
        String iri = ArchiveController.extractIri(request, "/attachments");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", attachments.upload(
            iri, file.getBytes(), file.getContentType(), file.getOriginalFilename(), currentUser(request)));
        body.put("message", "success");
        return body;
    }

    @PostMapping(value = "/api/archives/**", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PathSuffix("/attachments")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> uploadJson(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        String iri = ArchiveController.extractIri(request, "/attachments");
        byte[] bytes = ApiFilePayload.bytes(body);
        String fileName = ApiFilePayload.text(body, "fileName", "upload.bin");
        String contentType = ApiFilePayload.text(body, "contentType", null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", 0);
        result.put("data", attachments.upload(
            iri, bytes, contentType, fileName, currentUser(request)));
        result.put("message", "success");
        return result;
    }

    @PostMapping("/api/attachments/{objectId}")
    @RequirePermission("archive:read")
    public Object read(@PathVariable String objectId, HttpServletRequest request) {
        AvatarContent content = attachments.read(objectId, currentUser(request));
        if (ApiFilePayload.jsonRequest(request)) {
            return ApiFilePayload.fileEnvelope(content.bytes(), content.contentType(), objectId);
        }
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.contentType()))
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.noStore())
            .body(content.bytes());
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }
}
