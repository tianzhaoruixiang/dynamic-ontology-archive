package com.archive.web;

import com.archive.analysis.PersonAnalysis;
import com.archive.analysis.PersonAnalysisService;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class PersonAnalysisController {
    private final PersonAnalysisService personAnalysisService;

    public PersonAnalysisController(PersonAnalysisService personAnalysisService) {
        this.personAnalysisService = personAnalysisService;
    }

    @PostMapping("/api/person-analysis")
    @RequirePermission("archive:read")
    public Map<String, Object> analysis(@RequestParam String iri,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        CurrentUser user = (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
        PersonAnalysis data = personAnalysisService.analyze(iri, user, page, size);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
