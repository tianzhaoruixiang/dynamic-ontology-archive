package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import com.archive.platform.RequirePermission;
import com.archive.search.SearchService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class ArchiveController {
    private static final String ARCHIVES_PREFIX = "/api/archives/";

    private final ArchiveService archiveService;
    private final SearchService searchService;
    private final PlatformClient platformClient;

    public ArchiveController(
            ArchiveService archiveService, SearchService searchService, PlatformClient platformClient) {
        this.archiveService = archiveService;
        this.searchService = searchService;
        this.platformClient = platformClient;
    }

    @PostMapping("/api/persons")
    @RequirePermission("archive:read")
    public Map<String, Object> listPersons(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        return envelope(searchService.search("Person", null, null, page, size, currentUser(request)));
    }

    @PostMapping("/api/persons/create")
    @RequirePermission("archive:write")
    public Map<String, Object> createPerson(
            @RequestBody(required = false) Map<String, Object> publicValues,
            HttpServletRequest request) {
        String iri = archiveService.create("Person", valuesOrEmpty(publicValues), currentUser(request));
        return envelope(Map.of("iri", iri));
    }

    @PostMapping("/api/orgs")
    @RequirePermission("archive:read")
    public Map<String, Object> listOrgs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        return envelope(searchService.search("Organization", null, null, page, size, currentUser(request)));
    }

    @PostMapping("/api/orgs/create")
    @RequirePermission("archive:write")
    public Map<String, Object> createOrg(
            @RequestBody(required = false) Map<String, Object> publicValues,
            HttpServletRequest request) {
        String iri = archiveService.create("Organization", valuesOrEmpty(publicValues), currentUser(request));
        return envelope(Map.of("iri", iri));
    }

    @PostMapping("/api/archives/**")
    @PathSuffix(value = "", exclude = {
        "/tags", "/tags/add", "/tags/remove", "/attachments", "/avatar",
        "/relations", "/communications", "/private", "/update"
    })
    @RequirePermission("archive:read")
    public Map<String, Object> getArchive(HttpServletRequest request) {
        String iri = extractIri(request, false);
        ArchiveView view = archiveService.getVisible(iri, currentUser(request));
        return envelope(view);
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/update")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> updateArchive(
            @RequestBody(required = false) Map<String, Object> values,
            HttpServletRequest request) {
        String iri = extractIri(request, "/update");
        CurrentUser user = currentUser(request);
        if (!platformClient.hasPermission(user, "archive:write")) {
            throw new ArchiveForbiddenException("permission denied");
        }
        archiveService.putPublic(iri, valuesOrEmpty(values), user);
        return envelope(Map.of("iri", iri));
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/private")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> updatePrivateArchive(
            @RequestBody(required = false) Map<String, Object> values,
            HttpServletRequest request) {
        String iri = extractIri(request, true);
        archiveService.putPrivate(iri, valuesOrEmpty(values), currentUser(request));
        return envelope(Map.of("iri", iri));
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }

    private static Map<String, Object> valuesOrEmpty(Map<String, Object> values) {
        return values == null ? Map.of() : values;
    }

    static boolean isPrivateWrite(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri != null && uri.endsWith("/private");
    }

    static String extractIri(HttpServletRequest request, boolean privateWrite) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        if (!uri.startsWith(ARCHIVES_PREFIX)) {
            throw new IllegalArgumentException("invalid archive path");
        }
        String remainder = uri.substring(ARCHIVES_PREFIX.length());
        if (privateWrite) {
            if (!remainder.endsWith("/private")) {
                throw new IllegalArgumentException("private write path must end with /private");
            }
            remainder = remainder.substring(0, remainder.length() - "/private".length());
        }
        String decoded = URLDecoder.decode(remainder, StandardCharsets.UTF_8);
        return restoreIri(decoded);
    }

    static String extractIri(HttpServletRequest request, String suffix) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        if (!uri.startsWith(ARCHIVES_PREFIX) || !uri.endsWith(suffix)) {
            throw new IllegalArgumentException("invalid archive path");
        }
        String remainder = uri.substring(ARCHIVES_PREFIX.length(), uri.length() - suffix.length());
        return restoreIri(URLDecoder.decode(remainder, StandardCharsets.UTF_8));
    }

    static String restoreIri(String raw) {
        if (raw.startsWith("https:/") && !raw.startsWith("https://")) {
            return "https://" + raw.substring("https:/".length());
        }
        if (raw.startsWith("http:/") && !raw.startsWith("http://")) {
            return "http://" + raw.substring("http:/".length());
        }
        return raw;
    }

    private static Map<String, Object> envelope(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
