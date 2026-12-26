package com.archive.platform;

import java.util.List;
import java.util.Set;

public record CurrentUser(
    long userId,
    String loginName,
    String trueName,
    long departmentId,
    List<String> roles,
    Set<String> permissions
) {
    public boolean isAdmin() {
        return roles.contains("ADMIN") || permissions.contains("*");
    }
}
