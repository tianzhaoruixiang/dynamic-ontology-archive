package mock;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-dependency local mock for CloudUserManagement / CloudAuthorization / utility.
 * Compatible with JDK 8+.
 *
 * Run:
 *   javac -encoding UTF-8 mock/PlatformMockServer.java
 *   java -cp . mock.PlatformMockServer [port] [users.json]
 */
public class PlatformMockServer {

    private static final Pattern USER_ID = Pattern.compile("\"userId\"\\s*:\\s*\"?(-?\\d+)\"?");
    private static final Pattern LOGIN_NAME = Pattern.compile("\"loginName\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern TGT = Pattern.compile("\"tgt\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern DEPT_ID = Pattern.compile("\"departmentId\"\\s*:\\s*(\\d+)");
    private static final Pattern PERMISSION = Pattern.compile("\"permission\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern CODE = Pattern.compile("\"code\"\\s*:\\s*\"([^\"]*)\"");
    /** 进入千寻。本地用户默认都有。 */
    private static final String PERM_QIANXUN_ACCESS = "100000:function:qianxun";
    /** 千寻智能体管理员权限位（与产品约定一致，仅授予对应角色用户） */
    private static final String PERM_AGENT_ADMIN = "100000:function:agentAdmin";

    private final String usersJson;
    private final String departmentsJson;
    private final String rolesJson;
    private final String menusJson;
    private final String allUsersRaw;

    public PlatformMockServer(String rawJson) {
        this.allUsersRaw = rawJson;
        this.usersJson = extractArray(rawJson, "users");
        this.departmentsJson = extractArray(rawJson, "departments");
        this.rolesJson = extractArray(rawJson, "roles");
        this.menusJson = extractArray(rawJson, "menus");
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 11010;
        Path data = args.length > 1
                ? Paths.get(args[1])
                : Paths.get("data", "users.json");
        if (!Files.exists(data)) {
            // when launched from repo root
            Path alt = Paths.get("platform-mocks", "data", "users.json");
            if (Files.exists(alt)) {
                data = alt;
            }
        }
        String json = new String(Files.readAllBytes(data), StandardCharsets.UTF_8);
        PlatformMockServer mock = new PlatformMockServer(json);
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", mock.handler());
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("[platform-mocks-java] listening on http://0.0.0.0:" + port);
        System.out.println("[platform-mocks-java] data=" + data.toAbsolutePath());
    }

    private HttpHandler handler() {
        return exchange -> {
            try {
                String method = exchange.getRequestMethod();
                if ("OPTIONS".equalsIgnoreCase(method)) {
                    write(exchange, 204, "");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                String body = readBody(exchange);
                System.out.println("[mock] " + method + " " + path);

                if ("/health".equals(path)) {
                    writeJson(exchange, ok("{\"status\":\"up\",\"service\":\"platform-mocks-java\"}"));
                    return;
                }

                if (path.endsWith("/loginVerify")) {
                    // 测试专用：tgt=expired 或 expired-* 模拟票据失效
                    String tgt = first(TGT, body, "");
                    if (tgt.isEmpty() || tgt.matches("(?i)^expired(?:$|[-_].*)")) {
                        writeJson(exchange, fail("tgt expired", 401));
                    } else {
                        writeJson(exchange, ok(authProfileJson(resolveUser(exchange, body))));
                    }
                    return;
                }
                if (path.endsWith("/getCurrentUser")) {
                    writeJson(exchange, ok(authProfileJson(resolveUser(exchange, body))));
                    return;
                }
                if (path.endsWith("/getUsers")) {
                    writeJson(exchange, ok(usersJson));
                    return;
                }
                if (path.endsWith("/getDepartments")) {
                    writeJson(exchange, ok(departmentsJson));
                    return;
                }
                if (path.endsWith("/getUsersByDepartmentId")) {
                    String deptId = first(DEPT_ID, body, "10000");
                    writeJson(exchange, ok(filterUsersByDept(deptId)));
                    return;
                }
                if (path.endsWith("/getAllDepartmentsAndUsers")) {
                    writeJson(exchange, ok("{\"departments\":" + departmentsJson + ",\"users\":" + usersJson + "}"));
                    return;
                }
                if (path.endsWith("/getUserById")) {
                    String id = first(USER_ID, body, "1");
                    String user = findUserObjectById(id);
                    writeJson(exchange, user == null ? fail("user not found", 404) : ok(user));
                    return;
                }
                if (path.endsWith("/getUserRoles")) {
                    String user = resolveUser(exchange, body);
                    writeJson(exchange, ok(extractFieldArray(user, "roles")));
                    return;
                }
                if (path.endsWith("/getUserPermissions")) {
                    String user = resolveUser(exchange, body);
                    writeJson(exchange, ok(permissionsPayload(user)));
                    return;
                }
                if (path.endsWith("/checkPermissions")) {
                    String user = resolveUser(exchange, body);
                    writeJson(exchange, ok(grantedPermissionsJson(user, body)));
                    return;
                }
                if (path.endsWith("/checkPermission")) {
                    String user = resolveUser(exchange, body);
                    String permission = first(PERMISSION, body, first(CODE, body, ""));
                    boolean allowed = hasPermission(user, permission);
                    String login = jsonStringField(user, "loginName");
                    String uid = jsonNumberField(user, "userId");
                    writeJson(exchange, ok("{\"allowed\":" + allowed + ",\"permission\":\"" + escape(permission)
                            + "\",\"userId\":" + uid + "}"));
                    return;
                }
                if (path.endsWith("/getMenus")) {
                    writeJson(exchange, ok(menusJson));
                    return;
                }
                if (path.endsWith("/getFunctions")) {
                    String user = resolveUser(exchange, body);
                    writeJson(exchange, ok(functionsFromUser(user)));
                    return;
                }
                if (path.startsWith("/utility/checkTgt") || path.equals("/utility/checkTgt")) {
                    writeJson(exchange, ok("{\"valid\":true}"));
                    return;
                }
                if (path.startsWith("/CloudUserManagement")
                        || path.startsWith("/CloudAuthorization")
                        || path.startsWith("/CloudAuthorizationService")
                        || path.startsWith("/CloudAuthorationService")
                        || path.startsWith("/ArchiveManageService")
                        || path.startsWith("/utility/")
                        || path.startsWith("/UserManageRestService")) {
                    writeJson(exchange, ok("{\"stub\":true,\"path\":\"" + escape(path) + "\",\"method\":\""
                            + method + "\",\"hint\":\"extend PlatformMockServer.java\"}"));
                    return;
                }
                writeJson(exchange, fail("not found: " + path, 404));
            } catch (Exception e) {
                e.printStackTrace();
                writeJson(exchange, fail(e.getMessage() == null ? "error" : e.getMessage(), 500));
            }
        };
    }

    private String resolveUser(HttpExchange exchange, String body) {
        Headers h = exchange.getRequestHeaders();
        String headerUserId = firstHeader(h, "userid", "x-user-id");
        String headerLogin = decodeMaybe(firstHeader(h, "loginname", "x-user-name", "username"));
        String bodyUserId = first(USER_ID, body, "");
        String bodyLogin = decodeMaybe(first(LOGIN_NAME, body, ""));

        String id = !bodyUserId.isEmpty() ? bodyUserId : (headerUserId == null ? "1" : headerUserId);
        String login = !bodyLogin.isEmpty() ? bodyLogin : (headerLogin == null ? "admin" : headerLogin);

        String byId = findUserObjectById(id);
        if (byId != null) return byId;
        String byLogin = findUserObjectByLogin(login);
        if (byLogin != null) return byLogin;
        return findUserObjectById("1");
    }

    private String authProfileJson(String user) {
        return "{"
                + "\"trueName\":" + quote(jsonStringField(user, "trueName")) + ","
                + "\"loginName\":" + quote(jsonStringField(user, "loginName")) + ","
                + "\"userId\":" + jsonNumberField(user, "userId") + ","
                + "\"title\":" + quote(jsonStringField(user, "title")) + ","
                + "\"departmentId\":" + jsonNumberField(user, "departmentId") + ","
                + "\"email\":" + quote(jsonStringField(user, "email")) + ","
                + "\"roles\":" + extractFieldArray(user, "roles") + ","
                + "\"userGroups\":" + userGroupsJson(user) + ","
                + "\"userGroupIds\":" + extractFieldArray(user, "userGroupIds") + ","
                + "\"userGroupInfos\":" + extractFieldArray(user, "userGroupInfos") + ","
                + "\"enabled\":true"
                + "}";
    }

    private String userGroupsJson(String user) {
        String ids = extractFieldArray(user, "userGroupIds");
        if (ids == null || ids.isBlank() || "[]".equals(ids.trim())) {
            return "[]";
        }
        String inner = ids.trim();
        inner = inner.substring(1, inner.length() - 1).trim();
        if (inner.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (String part : inner.split(",")) {
            String id = part.trim().replace("\"", "");
            if (id.isEmpty()) {
                continue;
            }
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append(quote(id));
        }
        sb.append(']');
        return sb.toString();
    }

    private String permissionsPayload(String user) {
        String perms = permissionsArray(user);
        return "{"
                + "\"userId\":" + jsonNumberField(user, "userId") + ","
                + "\"loginName\":" + quote(jsonStringField(user, "loginName")) + ","
                + "\"permissions\":" + perms + ","
                + "\"roles\":" + extractFieldArray(user, "roles")
                + "}";
    }

    private String permissionsArray(String user) {
        String roles = extractFieldArray(user, "roles");
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        set.add(PERM_QIANXUN_ACCESS);
        if (roles.contains("\"ADMIN\"")) {
            set.add("*");
        }
        if (roles.contains("\"DEV\"")) {
            set.add("space:read");
            set.add("space:write");
            set.add("chat:use");
            set.add("registry:read");
            set.add("material:read");
            set.add("material:write");
            set.add("archive:read");
            set.add("archive:import");
        }
        if (roles.contains("\"PM\"")) {
            set.add("space:read");
            set.add("chat:use");
            set.add("registry:read");
            set.add("material:read");
            set.add("archive:read");
            set.add("archive:import");
        }
        if (roles.contains("\"QIANXUN_ADMIN\"")) {
            set.add(PERM_AGENT_ADMIN);
        }
        StringBuilder sb = new StringBuilder("[");
        for (String p : set) {
            if (sb.length() > 1) sb.append(',');
            sb.append(quote(p));
        }
        sb.append(']');
        return sb.toString();
    }

    private String grantedPermissionsJson(String user, String body) {
        java.util.List<String> requested = extractRequestedPermissions(body);
        String permsJson = permissionsArray(user);
        boolean star = permsJson.contains("\"*\"");
        StringBuilder sb = new StringBuilder("[");
        for (String p : requested) {
            if (star || permsJson.contains("\"" + p + "\"")) {
                if (sb.length() > 1) sb.append(',');
                sb.append(quote(p));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    private java.util.List<String> extractRequestedPermissions(String body) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (body == null) return out;
        int key = body.indexOf("\"permissions\"");
        if (key < 0) return out;
        int lb = body.indexOf('[', key);
        if (lb < 0) return out;
        int rb = findMatchingBracket(body, lb);
        if (rb < 0) return out;
        Matcher m = Pattern.compile("\"([^\"]+)\"").matcher(body.substring(lb, rb + 1));
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private boolean hasPermission(String user, String permission) {
        if (permission == null || permission.isEmpty()) return false;
        String perms = permissionsArray(user);
        return perms.contains("\"*\"") || perms.contains("\"" + permission + "\"");
    }

    private String functionsFromUser(String user) {
        String perms = permissionsArray(user).replace("[", "").replace("]", "").replace("\"", "");
        if (perms.trim().isEmpty()) return "[]";
        String[] parts = perms.split(",");
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < parts.length; i++) {
            String code = parts[i].trim();
            if (code.isEmpty()) continue;
            if (sb.length() > 1) sb.append(',');
            sb.append("{\"functionId\":").append(i + 1)
                    .append(",\"functionCode\":").append(quote(code))
                    .append(",\"functionName\":").append(quote(code))
                    .append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    private String filterUsersByDept(String deptId) {
        StringBuilder out = new StringBuilder("[");
        int idx = 0;
        while (true) {
            int start = usersJson.indexOf('{', idx);
            if (start < 0) break;
            int end = findMatchingBrace(usersJson, start);
            if (end < 0) break;
            String obj = usersJson.substring(start, end + 1);
            if (("\"departmentId\":" + deptId).equals("\"departmentId\":" + jsonNumberField(obj, "departmentId"))
                    || jsonNumberField(obj, "departmentId").equals(deptId)) {
                if (out.length() > 1) out.append(',');
                out.append(obj);
            }
            idx = end + 1;
        }
        out.append(']');
        return out.toString();
    }

    private String findUserObjectById(String id) {
        int idx = 0;
        while (true) {
            int start = usersJson.indexOf('{', idx);
            if (start < 0) return null;
            int end = findMatchingBrace(usersJson, start);
            if (end < 0) return null;
            String obj = usersJson.substring(start, end + 1);
            if (id.equals(jsonNumberField(obj, "userId"))) return obj;
            idx = end + 1;
        }
    }

    private String findUserObjectByLogin(String login) {
        int idx = 0;
        while (true) {
            int start = usersJson.indexOf('{', idx);
            if (start < 0) return null;
            int end = findMatchingBrace(usersJson, start);
            if (end < 0) return null;
            String obj = usersJson.substring(start, end + 1);
            if (login.equals(jsonStringField(obj, "loginName"))) return obj;
            idx = end + 1;
        }
    }

    private static String extractArray(String json, String field) {
        String key = "\"" + field + "\"";
        int k = json.indexOf(key);
        if (k < 0) return "[]";
        int lb = json.indexOf('[', k);
        if (lb < 0) return "[]";
        int rb = findMatchingBracket(json, lb);
        if (rb < 0) return "[]";
        return json.substring(lb, rb + 1);
    }

    private static String extractFieldArray(String obj, String field) {
        String key = "\"" + field + "\"";
        int k = obj.indexOf(key);
        if (k < 0) return "[]";
        int lb = obj.indexOf('[', k);
        if (lb < 0) return "[]";
        int rb = findMatchingBracket(obj, lb);
        if (rb < 0) return "[]";
        return obj.substring(lb, rb + 1);
    }

    private static int findMatchingBrace(String s, int start) {
        int depth = 0;
        boolean inStr = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' && (i == 0 || s.charAt(i - 1) != '\\')) inStr = !inStr;
            if (inStr) continue;
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static int findMatchingBracket(String s, int start) {
        int depth = 0;
        boolean inStr = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' && (i == 0 || s.charAt(i - 1) != '\\')) inStr = !inStr;
            if (inStr) continue;
            if (c == '[') depth++;
            else if (c == ']') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static String jsonStringField(String obj, String field) {
        Pattern p = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"");
        Matcher m = p.matcher(obj);
        return m.find() ? m.group(1) : "";
    }

    private static String jsonNumberField(String obj, String field) {
        Pattern p = Pattern.compile("\"" + field + "\"\\s*:\\s*(-?\\d+)");
        Matcher m = p.matcher(obj);
        return m.find() ? m.group(1) : "0";
    }

    private static String first(Pattern p, String text, String def) {
        Matcher m = p.matcher(text == null ? "" : text);
        return m.find() ? m.group(1) : def;
    }

    private static String firstHeader(Headers h, String... names) {
        for (String n : names) {
            String v = h.getFirst(n);
            if (v == null) {
                for (String key : h.keySet()) {
                    if (key != null && key.equalsIgnoreCase(n)) {
                        v = h.getFirst(key);
                        break;
                    }
                }
            }
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return null;
    }

    private static String decodeMaybe(String value) {
        if (value == null) return null;
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static String ok(String dataJson) {
        return "{\"code\":0,\"data\":" + dataJson + ",\"message\":\"success\",\"msg\":\"success\"}";
    }

    private static String fail(String message, int code) {
        return "{\"code\":" + code + ",\"data\":null,\"message\":\"" + escape(message)
                + "\",\"msg\":\"" + escape(message) + "\"}";
    }

    private static String quote(String s) {
        return "\"" + escape(s == null ? "" : s) + "\"";
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int n;
        while ((n = in.read(tmp)) >= 0) buf.write(tmp, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeJson(HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Headers h = exchange.getResponseHeaders();
        h.set("Content-Type", "application/json; charset=utf-8");
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Access-Control-Allow-Headers", "*");
        h.set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        h.set("Access-Control-Expose-Headers", "x-real-ip");
        h.set("x-real-ip", "127.0.0.1");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void write(HttpExchange exchange, int code, String body) throws IOException {
        Headers h = exchange.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Access-Control-Allow-Headers", "*");
        h.set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        } else {
            exchange.close();
        }
    }
}
