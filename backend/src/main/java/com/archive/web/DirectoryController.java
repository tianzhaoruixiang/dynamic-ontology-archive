package com.archive.web;

import com.archive.directory.DirectoryService;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class DirectoryController {
    private final DirectoryService directoryService;

    public DirectoryController(DirectoryService directoryService) {
        this.directoryService = directoryService;
    }

    @PostMapping("/api/directory")
    @RequirePermission("archive:read")
    public Map<String, Object> directory(HttpServletRequest request) {
        CurrentUser user = (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", directoryService.directory(user));
        body.put("message", "success");
        return body;
    }
}
