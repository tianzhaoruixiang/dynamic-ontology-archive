package com.archive.platform;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Accepts the platform-style request envelope for every local API:
 * <pre>
 * {"jsonArg": {...}, "generalArgument": {"userId": 1, "loginName": "admin", "userIp": "..."}}
 * </pre>
 * The legacy REST payload (a bare jsonArg body, query parameters, or a
 * non-POST method) is still translated so older callers keep working. All
 * operations are dispatched to controllers as POST.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiEnvelopeFilter extends OncePerRequestFilter {
    public static final String JSON_ARG_ATTR = "archive.api.jsonArg";
    public static final String GENERAL_ARGUMENT_ATTR = "archive.api.generalArgument";

    private final ObjectMapper mapper;

    public ApiEnvelopeFilter(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String context = request.getContextPath() == null ? "" : request.getContextPath();
        String uri = request.getRequestURI();
        String relative = uri.startsWith(context) ? uri.substring(context.length()) : uri;
        if (!relative.startsWith("/api/")) {
            chain.doFilter(request, response);
            return;
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase().contains("multipart/form-data")) {
            // Upload compatibility: multipart requests are already POST and use the
            // legacy REST shape. New callers use Base64 JSON and get the envelope.
            chain.doFilter(request, response);
            return;
        }

        byte[] rawBody = request.getInputStream().readAllBytes();
        boolean jsonBody = contentType != null
            && contentType.toLowerCase().contains(MediaType.APPLICATION_JSON_VALUE);
        JsonNode root = null;
        if (jsonBody && rawBody.length > 0) {
            try {
                root = mapper.readTree(rawBody);
            } catch (Exception ex) {
                writeError(response, 400, "请求内容缺失或格式不正确");
                return;
            }
        }
        boolean enveloped = root != null && root.isObject()
            && (root.has("jsonArg") || root.has("generalArgument"));
        Map<String, Object> jsonArg = new LinkedHashMap<>();
        Map<String, Object> generalArgument = new LinkedHashMap<>();
        if (root != null && root.isObject()) {
            if (enveloped) {
                jsonArg = objectMap(root.get("jsonArg"));
                generalArgument = objectMap(root.get("generalArgument"));
            } else {
                jsonArg = objectMap(root);
            }
        }
        boolean legacy = !enveloped;
        String translated = translate(relative, request.getMethod(), legacy);
        byte[] body = legacy && rawBody.length > 0
            ? rawBody
            : (jsonArg.isEmpty() ? new byte[0] : mapper.writeValueAsBytes(jsonArg));
        request.setAttribute(JSON_ARG_ATTR, jsonArg);
        request.setAttribute(GENERAL_ARGUMENT_ATTR, generalArgument);
        String forwardedContentType = jsonBody ? MediaType.APPLICATION_JSON_VALUE : contentType;
        chain.doFilter(
            new EnvelopeRequest(request, context + translated, jsonArg, body, forwardedContentType),
            response);
    }

    private Map<String, Object> objectMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return new LinkedHashMap<>();
        }
        return mapper.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }

    private static String translate(String uri, String method, boolean legacy) {
        if (!legacy) {
            return uri;
        }
        return switch (method == null ? "" : method.toUpperCase()) {
            case "PUT" -> {
                if (uri.startsWith("/api/archives/") && !uri.endsWith("/private")) {
                    yield uri + "/update";
                }
                yield uri;
            }
            case "PATCH" -> "/api/ontology/properties".equals(uri)
                ? "/api/ontology/properties/update" : uri;
            case "DELETE" -> uri.startsWith("/api/archives/") && uri.endsWith("/tags")
                ? uri + "/remove" : uri;
            case "POST" -> translateLegacyPost(uri);
            default -> uri;
        };
    }

    private static String translateLegacyPost(String uri) {
        if ("/api/persons".equals(uri)) {
            return "/api/persons/create";
        }
        if ("/api/orgs".equals(uri)) {
            return "/api/orgs/create";
        }
        if ("/api/tags".equals(uri)) {
            return "/api/tags/create";
        }
        if (uri.startsWith("/api/tags/") && uri.endsWith("/grants")) {
            return uri + "/create";
        }
        if (uri.startsWith("/api/archives/") && uri.endsWith("/tags")) {
            return uri + "/add";
        }
        if ("/api/extract/batches".equals(uri)) {
            return "/api/extract/batches/submit";
        }
        return uri;
    }

    private void writeError(HttpServletResponse response, int code, String message) throws IOException {
        response.setStatus(code);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("data", null);
        body.put("message", message);
        mapper.writeValue(response.getWriter(), body);
    }

    private static final class EnvelopeRequest extends HttpServletRequestWrapper {
        private final String uri;
        private final byte[] body;
        private final String contentType;
        private final Map<String, String[]> parameters;

        private EnvelopeRequest(
                HttpServletRequest request,
                String uri,
                Map<String, Object> jsonArg,
                byte[] body,
                String contentType) {
            super(request);
            this.uri = uri;
            this.body = body == null ? new byte[0] : body;
            this.contentType = contentType;
            Map<String, String[]> merged = new LinkedHashMap<>(request.getParameterMap());
            for (Map.Entry<String, Object> entry : jsonArg.entrySet()) {
                if (entry.getValue() == null) {
                    continue;
                }
                merged.put(entry.getKey(), parameterValues(entry.getValue()));
            }
            this.parameters = merged;
        }

        private static String[] parameterValues(Object value) {
            if (value instanceof Collection<?> collection) {
                List<String> values = new ArrayList<>();
                for (Object item : collection) {
                    if (item != null) {
                        values.add(text(item));
                    }
                }
                return values.toArray(String[]::new);
            }
            if (value instanceof Object[] array) {
                List<String> values = new ArrayList<>();
                for (Object item : array) {
                    if (item != null) {
                        values.add(text(item));
                    }
                }
                return values.toArray(String[]::new);
            }
            return new String[] { text(value) };
        }

        private static String text(Object value) {
            if (value instanceof Map<?, ?> || value instanceof Collection<?>) {
                try {
                    return new ObjectMapper().writeValueAsString(value);
                } catch (Exception ignored) {
                    return String.valueOf(value);
                }
            }
            return String.valueOf(value);
        }

        @Override
        public String getMethod() {
            return "POST";
        }

        @Override
        public String getRequestURI() {
            return uri;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return input.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String charset = getCharacterEncoding() == null
                ? StandardCharsets.UTF_8.name() : getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(), java.nio.charset.Charset.forName(charset)));
        }

        @Override
        public String getParameter(String name) {
            String[] values = parameters.get(name);
            return values != null && values.length > 0 ? values[0] : null;
        }

        @Override
        public String[] getParameterValues(String name) {
            return parameters.get(name);
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            return parameters;
        }

        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.enumeration(parameters.keySet());
        }
    }
}
