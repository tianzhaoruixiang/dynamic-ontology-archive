package com.archive.web;

import com.archive.ontology.OntologyService;
import com.archive.ontology.UiSchema;
import com.archive.platform.RequirePermission;
import org.springframework.web.bind.annotation.GetMapping;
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

    public OntologyController(OntologyService ontologyService) {
        this.ontologyService = ontologyService;
    }

    @GetMapping("/schema")
    @RequirePermission("archive:read")
    public Map<String, Object> schema(@RequestParam String type) {
        UiSchema schema = ontologyService.uiSchema(type);
        return envelope(schema);
    }

    @PostMapping("/properties")
    @RequirePermission("ontology:manage")
    public Map<String, Object> addProperty(@RequestBody AddPropertyRequest request) {
        ontologyService.addLocalProperty(
            request.type(), request.iri(), request.label(), request.valueType(), request.multiValued());
        return envelope(Map.of("iri", request.iri()));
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
