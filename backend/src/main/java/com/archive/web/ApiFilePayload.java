package com.archive.web;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

final class ApiFilePayload {
    private ApiFilePayload() {
    }

    static byte[] bytes(Map<String, Object> body) {
        Map<String, Object> payload = body == null ? Map.of() : body;
        Object raw = payload.get("contentBase64");
        if (raw == null) {
            raw = payload.get("fileBase64");
        }
        if (raw == null) {
            raw = payload.get("base64");
        }
        if (raw == null || String.valueOf(raw).isBlank()) {
            throw new IllegalArgumentException("缺少文件内容");
        }
        try {
            return Base64.getDecoder().decode(String.valueOf(raw));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("文件内容不是有效的 Base64");
        }
    }

    static String text(Map<String, Object> body, String key, String fallback) {
        if (body == null) {
            return fallback;
        }
        Object value = body.get(key);
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? fallback : text;
    }

    static boolean jsonRequest(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase().contains("application/json");
    }

    static Map<String, Object> fileEnvelope(byte[] bytes, String contentType, String fileName) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fileName", fileName == null ? "" : fileName);
        data.put("contentType", contentType == null ? "application/octet-stream" : contentType);
        data.put("contentBase64", Base64.getEncoder().encodeToString(bytes == null ? new byte[0] : bytes));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
