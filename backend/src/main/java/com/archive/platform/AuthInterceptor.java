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
        Map<?, ?> generalArgument = request.getAttribute(ApiEnvelopeFilter.GENERAL_ARGUMENT_ATTR)
            instanceof Map<?, ?> values ? values : Map.of();
        String tgt = firstText(request.getHeader("tgt"), generalArgument.get("tgt"));
        String userId = firstText(generalArgument.get("userId"), request.getHeader("userId"));
        String loginName = firstText(generalArgument.get("loginName"), request.getHeader("loginName"));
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
        if (!hasRequiredPermission(handler, user)) {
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

    private boolean hasRequiredPermission(Object handler, CurrentUser user) {
        RequirePermission annotation = requiredPermission(handler);
        if (annotation == null) {
            return true;
        }
        if (annotation.anyOf().length > 0) {
            for (String permission : annotation.anyOf()) {
                if (platformClient.hasPermission(user, permission)) {
                    return true;
                }
            }
            return false;
        }
        String required = annotation.value();
        return required == null || required.isBlank() || platformClient.hasPermission(user, required);
    }

    private static RequirePermission requiredPermission(Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return null;
        }
        RequirePermission annotation = method.getMethodAnnotation(RequirePermission.class);
        if (annotation == null) {
            annotation = method.getBeanType().getAnnotation(RequirePermission.class);
        }
        return annotation;
    }

    private static String firstText(Object primary, Object fallback) {
        String value = text(primary);
        return value == null || value.isBlank() ? text(fallback) : value;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
