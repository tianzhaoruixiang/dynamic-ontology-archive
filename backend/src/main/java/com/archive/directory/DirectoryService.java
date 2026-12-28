package com.archive.directory;

import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class DirectoryService {
    private final PlatformClient platformClient;

    public DirectoryService(PlatformClient platformClient) {
        this.platformClient = platformClient;
    }

    public Map<String, Object> directory(CurrentUser user) {
        if (user == null) {
            throw new IllegalStateException("missing current user");
        }
        Map<?, ?> raw = platformClient.getAllDepartmentsAndUsers(
            Long.toString(user.userId()),
            user.loginName()
        );
        List<Map<String, Object>> departments = sanitizeDepartments(raw.get("departments"));
        Map<Long, String> departmentNames = new LinkedHashMap<>();
        for (Map<String, Object> department : departments) {
            departmentNames.put((Long) department.get("departmentId"), String.valueOf(department.get("departmentName")));
        }
        List<?> rawUsers = asList(raw.get("users"));
        List<Map<String, Object>> users = sanitizeUsers(rawUsers, departmentNames);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("departments", departments);
        data.put("users", users);
        data.put("roles", collectRoles(rawUsers));
        data.put("userGroups", collectUserGroups(rawUsers));
        return data;
    }

    private static List<Map<String, Object>> sanitizeDepartments(Object raw) {
        List<Map<String, Object>> departments = new ArrayList<>();
        for (Object item : asList(raw)) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Long departmentId = readLong(map.get("departmentId"));
            if (departmentId == null) {
                continue;
            }
            Map<String, Object> department = new LinkedHashMap<>();
            department.put("departmentId", departmentId);
            department.put("departmentName", readText(map.get("departmentName"), Long.toString(departmentId)));
            Long parentId = readLong(map.get("parentDepartmentId"));
            department.put("parentDepartmentId", parentId);
            departments.add(department);
        }
        return departments;
    }

    private static List<Map<String, Object>> sanitizeUsers(List<?> rawUsers, Map<Long, String> departmentNames) {
        List<Map<String, Object>> users = new ArrayList<>();
        for (Object item : rawUsers) {
            if (!(item instanceof Map<?, ?> map) || !enabled(map.get("userState"))) {
                continue;
            }
            Long userId = readLong(map.get("userId"));
            if (userId == null) {
                continue;
            }
            Long departmentId = readLong(map.get("departmentId"));
            String departmentName = "";
            Object info = map.get("departmentInfo");
            if (info instanceof Map<?, ?> departmentInfo) {
                departmentName = readText(departmentInfo.get("departmentName"), "");
            }
            if (departmentName.isBlank() && departmentId != null) {
                departmentName = departmentNames.getOrDefault(departmentId, "");
            }
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("userId", userId);
            user.put("loginName", readText(map.get("loginName"), ""));
            user.put("trueName", readText(map.get("trueName"), ""));
            user.put("departmentId", departmentId);
            user.put("departmentName", departmentName);
            users.add(user);
        }
        return users;
    }

    private static List<Map<String, Object>> collectRoles(List<?> rawUsers) {
        Map<String, Map<String, Object>> roles = new LinkedHashMap<>();
        for (Object item : rawUsers) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            for (Object roleItem : asList(map.get("roles"))) {
                if (!(roleItem instanceof Map<?, ?> role)) {
                    continue;
                }
                String roleCode = readText(role.get("roleCode"), "");
                if (roleCode.isBlank() || roles.containsKey(roleCode)) {
                    continue;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("roleCode", roleCode);
                entry.put("roleName", readText(role.get("roleName"), roleCode));
                roles.put(roleCode, entry);
            }
        }
        return List.copyOf(roles.values());
    }

    private static List<Map<String, Object>> collectUserGroups(List<?> rawUsers) {
        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (Object item : rawUsers) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            for (Object groupItem : asList(map.get("userGroupInfos"))) {
                if (!(groupItem instanceof Map<?, ?> group) || group.get("groupId") == null) {
                    continue;
                }
                String groupId = String.valueOf(group.get("groupId"));
                if (groupId.isBlank() || groups.containsKey(groupId)) {
                    continue;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("groupId", groupId);
                entry.put("groupName", readText(group.get("groupName"), groupId));
                groups.put(groupId, entry);
            }
        }
        if (groups.isEmpty()) {
            Set<String> ids = new LinkedHashSet<>();
            for (Object item : rawUsers) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                for (Object id : asList(map.get("userGroupIds"))) {
                    if (id != null) {
                        ids.add(String.valueOf(id));
                    }
                }
            }
            for (String groupId : ids) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("groupId", groupId);
                entry.put("groupName", groupId);
                groups.put(groupId, entry);
            }
        }
        return List.copyOf(groups.values());
    }

    private static boolean enabled(Object userState) {
        if (userState == null) {
            return true;
        }
        if (userState instanceof Number number) {
            return number.intValue() == 1;
        }
        return "1".equals(String.valueOf(userState));
    }

    private static List<?> asList(Object raw) {
        return raw instanceof List<?> list ? list : List.of();
    }

    private static Long readLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String readText(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? fallback : text;
    }
}
