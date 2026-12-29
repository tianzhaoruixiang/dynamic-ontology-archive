package com.archive.web;

import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
public class AuthController {
    private static final List<String> KNOWN_PERMISSIONS = List.of(
        "archive:read",
        "archive:write",
        "archive:import",
        "ontology:manage",
        "extract:review",
        "tag:manage",
        "tag:review",
        "agent:run"
    );

    private final PlatformClient platformClient;

    public AuthController(PlatformClient platformClient) {
        this.platformClient = platformClient;
    }

    @PostMapping("/api/me")
    public Map<String, Object> me(HttpServletRequest request) {
        CurrentUser user = (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", effectiveUser(user));
        body.put("message", "success");
        return body;
    }

    private CurrentUser effectiveUser(CurrentUser user) {
        Set<String> permissions = new LinkedHashSet<>(user.permissions());
        for (String permission : KNOWN_PERMISSIONS) {
            if (platformClient.hasPermission(user, permission)) {
                permissions.add(permission);
            }
        }
        return new CurrentUser(
            user.userId(),
            user.loginName(),
            user.trueName(),
            user.departmentId(),
            user.roles(),
            permissions,
            user.userGroups()
        );
    }
}
