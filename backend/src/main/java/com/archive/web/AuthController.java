package com.archive.web;

import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AuthController {
    @GetMapping("/api/me")
    public Map<String, Object> me(HttpServletRequest request) {
        CurrentUser user = (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", user);
        body.put("message", "success");
        return body;
    }
}
