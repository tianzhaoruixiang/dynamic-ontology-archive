package com.archive.web;

import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class TagController {
    private static final String ARCHIVES_PREFIX = "/api/archives/";

    private final TagService tagService;

    public TagController(TagService tagService) {
        this.tagService = tagService;
    }

    @GetMapping("/api/tags")
    @RequirePermission("archive:read")
    public Map<String, Object> listTags(
            @RequestParam(value = "scope", required = false) String scope,
            HttpServletRequest request) {
        CurrentUser user = currentUser(request);
        if ("manage".equals(scope)) {
            return envelope(tagService.listManageable(user));
        }
        return envelope(tagService.listVisible(user));
    }

    @PostMapping("/api/tags")
    @RequirePermission("archive:read")
    public Map<String, Object> createTag(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Object name = body == null ? null : body.get("name");
        Tag tag = tagService.create(name == null ? null : String.valueOf(name), currentUser(request));
        return envelope(tag);
    }

    @PostMapping("/api/tags/{id}/grants")
    @RequirePermission("archive:read")
    public Map<String, Object> grant(
            @PathVariable("id") String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        Object subjectType = payload.get("subjectType");
        Object subjectId = payload.get("subjectId");
        tagService.grant(
            id,
            subjectType == null ? null : String.valueOf(subjectType),
            subjectId == null ? null : String.valueOf(subjectId),
            currentUser(request));
        return envelope(Map.of("tagId", id));
    }

    @GetMapping("/api/tags/{id}/grants")
    @RequirePermission("archive:read")
    public Map<String, Object> listGrants(@PathVariable("id") String id, HttpServletRequest request) {
        return envelope(tagService.grants(id, currentUser(request)));
    }

    @GetMapping("/api/archives/**")
    @PathSuffix("/tags")
    @RequirePermission("archive:read")
    public Map<String, Object> archiveTags(HttpServletRequest request) {
        return envelope(tagService.visibleArchiveTags(extractArchiveIri(request), currentUser(request)));
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/tags")
    @RequirePermission("archive:read")
    public Map<String, Object> tagArchive(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        Object tagId = payload.get("tagId");
        Object layer = payload.get("layer");
        tagService.tagArchive(
            extractArchiveIri(request),
            tagId == null ? null : String.valueOf(tagId),
            layer == null ? "public" : String.valueOf(layer),
            currentUser(request));
        return envelope(Map.of("tagged", true));
    }

    @DeleteMapping("/api/archives/**")
    @PathSuffix("/tags")
    @RequirePermission("archive:read")
    public Map<String, Object> untagArchive(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        Object tagId = payload.get("tagId");
        Object layer = payload.get("layer");
        tagService.untagArchive(
            extractArchiveIri(request),
            tagId == null ? null : String.valueOf(tagId),
            layer == null ? "public" : String.valueOf(layer),
            longValue(payload.get("assignmentOwnerUserId")),
            currentUser(request));
        return envelope(Map.of("untagged", true));
    }

    static String extractArchiveIri(HttpServletRequest request) {
        String uri = requestUri(request);
        if (!uri.startsWith(ARCHIVES_PREFIX) || !uri.endsWith("/tags")) {
            throw new IllegalArgumentException("invalid archive tag path");
        }
        String remainder = uri.substring(ARCHIVES_PREFIX.length(), uri.length() - "/tags".length());
        String decoded = URLDecoder.decode(remainder, StandardCharsets.UTF_8);
        return ArchiveController.restoreIri(decoded);
    }

    private static String requestUri(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        return uri;
    }

    private static Long longValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "null".equalsIgnoreCase(text)) {
            return null;
        }
        return Long.valueOf(text);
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
