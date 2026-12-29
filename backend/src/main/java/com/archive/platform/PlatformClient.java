package com.archive.platform;

import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PlatformClient {
    private static final Set<String> DEV_GRANT_PERMISSIONS = Set.of(
        "archive:read",
        "archive:write",
        "archive:import",
        "ontology:manage",
        "extract:review",
        "tag:manage",
        "tag:review",
        "agent:run"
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
        Map<?, ?> body = postForMap(
            "/CloudUserManagement/rest/UserManageRestService/loginVerify",
            userId,
            loginName,
            Map.of("tgt", tgt, "userId", userId, "loginName", loginName),
            true
        );
        int code = readCode(body, true);
        if (code == 401) {
            throw new UnauthorizedException("tgt expired");
        }
        if (code != 0) {
            throw new UnauthorizedException("login verify failed");
        }
        Map<?, ?> data = readDataMap(body, true);
        return new CurrentUser(
            readLong(data, "userId"),
            readText(data, "loginName"),
            readText(data, "trueName"),
            readLong(data, "departmentId"),
            readRoles(data),
            fetchPermissions(userId, loginName),
            readUserGroups(data)
        );
    }

    public Map<?, ?> getAllDepartmentsAndUsers(String userId, String loginName) {
        Map<?, ?> body = postForMap(
            "/CloudUserManagement/rest/UserManageRestService/getAllDepartmentsAndUsers",
            userId,
            loginName,
            Map.of(),
            false
        );
        int code = readCode(body, false);
        if (code != 0) {
            throw new IllegalStateException("getAllDepartmentsAndUsers failed");
        }
        return readDataMap(body, false);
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
        Map<?, ?> body = postForMap(
            "/CloudAuthorization/rest/CloudAuthorizationRestService/getUserPermissions",
            userId,
            loginName,
            Map.of("userId", userId, "loginName", loginName),
            false
        );
        int code = readCode(body, false);
        if (code != 0) {
            throw new IllegalStateException("getUserPermissions failed");
        }
        Map<?, ?> data = readDataMap(body, false);
        Object raw = data.get("permissions");
        if (!(raw instanceof List<?> list)) {
            throw new IllegalStateException("getUserPermissions missing permissions");
        }
        Set<String> permissions = new LinkedHashSet<>();
        for (Object item : list) {
            permissions.add(String.valueOf(item));
        }
        return permissions;
    }

    private Map<?, ?> postForMap(
            String uri,
            String userId,
            String loginName,
            Map<String, String> payload,
            boolean loginCall) {
        try {
            Map<String, Object> generalArgument = new java.util.LinkedHashMap<>();
            generalArgument.put("userId", userId);
            generalArgument.put("loginName", loginName);
            generalArgument.put("userIp", "127.0.0.1");
            Map<String, Object> request = new java.util.LinkedHashMap<>();
            request.put("jsonArg", payload == null ? Map.of() : payload);
            request.put("generalArgument", generalArgument);
            Map<?, ?> body = rest.post()
                .uri(uri)
                .header("userId", userId)
                .header("loginName", loginName)
                .body(request)
                .retrieve()
                .body(Map.class);
            if (body == null) {
                throw loginFailure(loginCall, "empty platform response");
            }
            return body;
        } catch (UnauthorizedException | IllegalStateException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw loginFailure(loginCall, "invalid platform response");
        }
    }

    private static int readCode(Map<?, ?> body, boolean loginCall) {
        Object code = body.get("code");
        if (!(code instanceof Number number)) {
            throw loginFailure(loginCall, "invalid platform response");
        }
        return number.intValue();
    }

    private static Map<?, ?> readDataMap(Map<?, ?> body, boolean loginCall) {
        Object data = body.get("data");
        if (!(data instanceof Map<?, ?> map)) {
            throw loginFailure(loginCall, "invalid platform response");
        }
        return map;
    }

    private static long readLong(Map<?, ?> data, String field) {
        Object value = data.get(field);
        if (!(value instanceof Number number)) {
            throw new UnauthorizedException("invalid login response");
        }
        return number.longValue();
    }

    private static String readText(Map<?, ?> data, String field) {
        Object value = data.get(field);
        if (value == null) {
            throw new UnauthorizedException("invalid login response");
        }
        return String.valueOf(value);
    }

    private static List<String> readUserGroups(Map<?, ?> data) {
        LinkedHashSet<String> groups = new LinkedHashSet<>();
        addGroupIds(groups, data.get("userGroups"));
        addGroupIds(groups, data.get("userGroupIds"));
        Object infos = data.get("userGroupInfos");
        if (infos instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && map.get("groupId") != null) {
                    groups.add(String.valueOf(map.get("groupId")));
                }
            }
        }
        return List.copyOf(groups);
    }

    private static void addGroupIds(Set<String> groups, Object raw) {
        if (!(raw instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (item == null) {
                continue;
            }
            if (item instanceof Map<?, ?> map && map.get("groupId") != null) {
                groups.add(String.valueOf(map.get("groupId")));
            } else {
                groups.add(String.valueOf(item));
            }
        }
    }

    private static List<String> readRoles(Map<?, ?> data) {
        Object raw = data.get("roles");
        if (!(raw instanceof List<?> list)) {
            throw new UnauthorizedException("invalid login response");
        }
        return list.stream()
            .map(role -> {
                if (!(role instanceof Map<?, ?> map) || map.get("roleCode") == null) {
                    throw new UnauthorizedException("invalid login response");
                }
                return String.valueOf(map.get("roleCode"));
            })
            .toList();
    }

    private static RuntimeException loginFailure(boolean loginCall, String message) {
        if (loginCall) {
            return new UnauthorizedException(message);
        }
        return new IllegalStateException(message);
    }
}
