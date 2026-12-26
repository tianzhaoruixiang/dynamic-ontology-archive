package com.archive.web;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.ontology.UiSchema;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/ontology")
public class OntologyController {
    private final OntologyService ontologyService;
    private final ArchiveService archiveService;

    public OntologyController(OntologyService ontologyService, ArchiveService archiveService) {
        this.ontologyService = ontologyService;
        this.archiveService = archiveService;
    }

    @GetMapping("/schema")
    @RequirePermission("archive:read")
    public Map<String, Object> schema(@RequestParam String type) {
        UiSchema schema = ontologyService.uiSchema(type);
        return envelope(schema);
    }

    @GetMapping("/options")
    @RequirePermission("archive:read")
    public Map<String, Object> options(@RequestParam String type, HttpServletRequest request) {
        CurrentUser user = (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
        return envelope(archiveService.objectOptions(type, user));
    }

    @PostMapping("/properties")
    @RequirePermission("ontology:manage")
    public Map<String, Object> addProperty(@RequestBody AddPropertyRequest request) {
        ontologyService.addLocalProperty(
            request.type(), request.iri(), request.label(), request.valueType(), request.multiValued());
        return envelope(Map.of("iri", request.iri()));
    }

    @PatchMapping("/properties")
    @RequirePermission("ontology:manage")
    public Map<String, Object> updateProperty(@RequestBody Map<String, Object> body) {
        Map<String, Object> patch = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        Object iriValue = patch.remove("iri");
        String iri = iriValue == null ? null : String.valueOf(iriValue);
        ontologyService.updateProperty(iri, patch);
        return envelope(Map.of("iri", iri == null ? "" : iri));
    }

    @PostMapping("/properties/deprecate")
    @RequirePermission("ontology:manage")
    public Map<String, Object> deprecateProperty(@RequestBody Map<String, Object> body) {
        Object iriValue = body == null ? null : body.get("iri");
        String iri = iriValue == null ? null : String.valueOf(iriValue);
        ontologyService.deprecateProperty(iri);
        return envelope(Map.of("iri", iri == null ? "" : iri, "deprecated", true));
    }

    @PostMapping("/publish")
    @RequirePermission("ontology:manage")
    public Map<String, Object> publish() {
        ontologyService.publish();
        return envelope(Map.of("published", true));
    }

    private static Map<String, Object> envelope(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }

    public record AddPropertyRequest(
        String type,
        String iri,
        String label,
        String valueType,
        boolean multiValued
    ) {
    }
}
