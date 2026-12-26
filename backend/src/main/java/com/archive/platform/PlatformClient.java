package com.archive.platform;

import org.springframework.web.client.RestClient;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PlatformClient {
    private static final Set<String> DEV_GRANT_PERMISSIONS = Set.of(
        "archive:read",
        "archive:write",
        "archive:import",
        "ontology:manage"
    );

    private final RestClient rest;
    private final boolean devGrantAll;

    public PlatformClient(RestClient rest) {
        this(rest, false);
    }

    public PlatformClient(RestClient rest, boolean devGrantAll) {
        this.rest = rest;
        this.devGrantAll = devGrantAll;
    }

    public CurrentUser loginVerify(String tgt, String userId, String loginName) {
        Map<?, ?> body = rest.post()
            .uri("/CloudUserManagement/rest/UserManageRestService/loginVerify")
            .header("userId", userId)
            .header("loginName", loginName)
            .body(Map.of("tgt", tgt, "userId", userId, "loginName", loginName))
            .retrieve()
            .body(Map.class);
        int code = ((Number) body.get("code")).intValue();
        if (code == 401) throw new UnauthorizedException("tgt expired");
        Map<?, ?> data = (Map<?, ?>) body.get("data");
        return new CurrentUser(
            ((Number) data.get("userId")).longValue(),
            String.valueOf(data.get("loginName")),
            String.valueOf(data.get("trueName")),
            ((Number) data.get("departmentId")).longValue(),
            ((List<?>) data.get("roles")).stream()
                .map(r -> String.valueOf(((Map<?, ?>) r).get("roleCode")))
                .toList(),
            fetchPermissions(userId, loginName)
        );
    }

    public boolean hasPermission(CurrentUser user, String permission) {
        if (user == null || permission == null) {
            return false;
        }
        if (user.isAdmin()) {
            return true;
        }
        Set<String> permissions = user.permissions();
        if (permissions != null && (permissions.contains("*") || permissions.contains(permission))) {
            return true;
        }
        return devGrantAll && DEV_GRANT_PERMISSIONS.contains(permission);
    }

    private Set<String> fetchPermissions(String userId, String loginName) {
        Map<?, ?> body = rest.post()
            .uri("/CloudAuthorization/rest/CloudAuthorizationRestService/getUserPermissions")
            .header("userId", userId)
            .header("loginName", loginName)
            .body(Map.of("userId", userId, "loginName", loginName))
            .retrieve()
            .body(Map.class);
        if (body == null || body.get("data") == null) {
            return Set.of();
        }
        Map<?, ?> data = (Map<?, ?>) body.get("data");
        Object raw = data.get("permissions");
        if (!(raw instanceof List<?> list)) {
            return Set.of();
        }
        Set<String> permissions = new LinkedHashSet<>();
        for (Object item : list) {
            permissions.add(String.valueOf(item));
        }
        return permissions;
    }
}
