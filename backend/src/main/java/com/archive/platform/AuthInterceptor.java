package com.archive.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String CURRENT_USER_ATTR = "currentUser";

    private final PlatformClient platformClient;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(PlatformClient platformClient, ObjectMapper objectMapper) {
        this.platformClient = platformClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String tgt = request.getHeader("tgt");
        String userId = request.getHeader("userId");
        String loginName = request.getHeader("loginName");
        if (isBlank(tgt) || isBlank(userId) || isBlank(loginName)) {
            writeEnvelope(response, HttpServletResponse.SC_UNAUTHORIZED, 401, "missing credentials");
            return false;
        }
        CurrentUser user;
        try {
            user = platformClient.loginVerify(tgt, userId, loginName);
        } catch (UnauthorizedException ex) {
            String message = ex.getMessage() == null || ex.getMessage().isBlank()
                ? "tgt expired"
                : ex.getMessage();
            writeEnvelope(response, HttpServletResponse.SC_UNAUTHORIZED, 401, message);
            return false;
        }
        request.setAttribute(CURRENT_USER_ATTR, user);
        String required = requiredPermission(handler);
        if (required != null && !platformClient.hasPermission(user, required)) {
            writeEnvelope(response, HttpServletResponse.SC_FORBIDDEN, 403, "permission denied");
            return false;
        }
        return true;
    }

    private void writeEnvelope(HttpServletResponse response, int status, int code, String message)
            throws Exception {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("data", null);
        body.put("message", message);
        objectMapper.writeValue(response.getWriter(), body);
    }

    private static String requiredPermission(Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return null;
        }
        RequirePermission annotation = method.getMethodAnnotation(RequirePermission.class);
        if (annotation == null) {
            annotation = method.getBeanType().getAnnotation(RequirePermission.class);
        }
        return annotation == null ? null : annotation.value();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
