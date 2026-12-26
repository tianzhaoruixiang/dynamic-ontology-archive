package com.archive.platform;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String CURRENT_USER_ATTR = "currentUser";

    private final PlatformClient platformClient;

    public AuthInterceptor(PlatformClient platformClient) {
        this.platformClient = platformClient;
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
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        CurrentUser user;
        try {
            user = platformClient.loginVerify(tgt, userId, loginName);
        } catch (UnauthorizedException ex) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        request.setAttribute(CURRENT_USER_ATTR, user);
        String required = requiredPermission(handler);
        if (required != null && !platformClient.hasPermission(user, required)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }
        return true;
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
