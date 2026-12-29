package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.avatar.AvatarContent;
import com.archive.avatar.AvatarService;
import com.archive.avatar.AvatarUpload;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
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
public class AvatarController {
    private final AvatarService avatarService;
    private final PlatformClient platformClient;

    public AvatarController(AvatarService avatarService, PlatformClient platformClient) {
        this.avatarService = avatarService;
        this.platformClient = platformClient;
    }

    @PostMapping(value = "/api/archives/**", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PathSuffix("/avatar")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> uploadAvatar(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "layer", defaultValue = "private") String layer,
            HttpServletRequest request) throws Exception {
        String uri = request.getRequestURI();
        if (uri == null || !uri.endsWith("/avatar")) {
            throw new IllegalArgumentException("avatar upload path must end with /avatar");
        }
        CurrentUser user = currentUser(request);
        if ("public".equals(layer) && !platformClient.hasPermission(user, "archive:write")) {
            throw new ArchiveForbiddenException("permission denied");
        }
        String iri = ArchiveController.extractIri(stripAvatarSuffix(request), false);
        AvatarUpload uploaded = avatarService.upload(
            iri, layer, file.getBytes(), file.getContentType(), file.getOriginalFilename(), user);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("objectId", uploaded.objectId());
        data.put("url", uploaded.url());
        data.put("layer", uploaded.layer());
        return envelope(data);
    }

    @PostMapping(value = "/api/archives/**", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PathSuffix("/avatar")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> uploadAvatarJson(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        String layer = ApiFilePayload.text(body, "layer", "private");
        CurrentUser user = currentUser(request);
        if ("public".equals(layer) && !platformClient.hasPermission(user, "archive:write")) {
            throw new ArchiveForbiddenException("permission denied");
        }
        String iri = ArchiveController.extractIri(stripAvatarSuffix(request), false);
        AvatarUpload uploaded = avatarService.upload(
            iri, layer, ApiFilePayload.bytes(body),
            ApiFilePayload.text(body, "contentType", null),
            ApiFilePayload.text(body, "fileName", "avatar"), user);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("objectId", uploaded.objectId());
        data.put("url", uploaded.url());
        data.put("layer", uploaded.layer());
        return envelope(data);
    }

    @PostMapping("/api/avatars/{objectId}")
    @RequirePermission("archive:read")
    public Object readAvatar(@PathVariable String objectId, HttpServletRequest request) {
        AvatarContent content = avatarService.read(objectId, currentUser(request));
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(content.contentType());
        } catch (RuntimeException ex) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        if (ApiFilePayload.jsonRequest(request)) {
            return ApiFilePayload.fileEnvelope(content.bytes(), mediaType.toString(), objectId);
        }
        return ResponseEntity.ok()
            .contentType(mediaType)
            .cacheControl(CacheControl.noStore())
            .body(content.bytes());
    }

    private static HttpServletRequest stripAvatarSuffix(HttpServletRequest request) {
        return new AvatarPathRequest(request);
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

    private static final class AvatarPathRequest extends jakarta.servlet.http.HttpServletRequestWrapper {
        private AvatarPathRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getRequestURI() {
            String uri = super.getRequestURI();
            if (uri != null && uri.endsWith("/avatar")) {
                return uri.substring(0, uri.length() - "/avatar".length());
            }
            return uri;
        }
    }
}
