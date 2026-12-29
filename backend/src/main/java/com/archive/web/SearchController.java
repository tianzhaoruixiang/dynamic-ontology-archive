package com.archive.web;

import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import com.archive.search.FacetFilters;
import com.archive.search.SearchPage;
import com.archive.search.SearchService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class SearchController {
    private final SearchService searchService;
    private final ObjectMapper objectMapper;

    public SearchController(SearchService searchService, ObjectMapper objectMapper) {
        this.searchService = searchService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/api/search")
    @RequirePermission("archive:read")
    public Map<String, Object> search(
            @RequestParam String type,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> tag,
            @RequestParam(required = false) String org,
            @RequestParam(required = false) String person,
            @RequestParam(required = false) String filters,
            @RequestParam(required = false) String facetFilters,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        String related = "Organization".equals(type) ? person : org;
        SearchPage result = searchService.search(
            type, q, joinTags(tag), related, parseFilters(filters),
            FacetFilters.parse(facetFilters), page, size, currentUser(request));
        return envelope(result);
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        return String.join(",", tags);
    }

    private Map<String, String> parseFilters(String filters) {
        if (filters == null || filters.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(filters, new TypeReference<>() {
            });
            return parsed == null ? Map.of() : parsed;
        } catch (Exception ex) {
            throw new IllegalArgumentException("filters must be a JSON object");
        }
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
