package com.archive.platform;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Set;

@JsonIgnoreProperties(ignoreUnknown = true)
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

    @JsonIgnore
    public boolean isAdmin() {
        return roles.contains("ADMIN") || permissions.contains("*");
    }
}
