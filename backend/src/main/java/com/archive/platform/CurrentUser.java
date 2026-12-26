package com.archive.platform;

import java.util.List;
import java.util.Set;

public record CurrentUser(
    long userId,
    String loginName,
    String trueName,
    long departmentId,
    List<String> roles,
    Set<String> permissions,
    List<String> userGroups
) {
    public CurrentUser(
            long userId,
            String loginName,
            String trueName,
            long departmentId,
            List<String> roles,
            Set<String> permissions) {
        this(userId, loginName, trueName, departmentId, roles, permissions, List.of());
    }

    public CurrentUser {
        roles = roles == null ? List.of() : List.copyOf(roles);
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        userGroups = userGroups == null ? List.of() : List.copyOf(userGroups);
    }

    public boolean isAdmin() {
        return roles.contains("ADMIN") || permissions.contains("*");
    }
}
