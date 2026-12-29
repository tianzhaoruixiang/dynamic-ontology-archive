package com.archive.qianxun;

import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class QianxunClient {
    private final RestClient rest;
    private final LocalQianxunService local;
    private final ObjectMapper mapper;
    private final QianxunProperties properties;

    public QianxunClient(QianxunProperties properties) {
        this(properties, new LlmProperties());
    }

    public QianxunClient(QianxunProperties properties, LlmProperties llmProperties) {
        this.properties = properties;
        this.mapper = new ObjectMapper();
        if (properties.localMode()) {
            this.local = new LocalQianxunService(llmProperties);
            this.rest = null;
            return;
        }
        this.local = null;
        Duration timeout = Duration.ofMillis(Math.max(properties.getTimeoutMs(), 1));
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder()
            .baseUrl(trimSlash(properties.getBaseUrl()))
            .requestFactory(factory)
            .build();
    }

    public List<String> listModels(long userId) {
        if (local != null) {
            return local.listModels();
        }
        try {
            String body = rest.get()
                .uri("/QianXunService/v1/models")
                .header("userId", Long.toString(userId))
                .retrieve()
                .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode data = root.has("data") ? root.get("data") : root;
            List<String> ids = new ArrayList<>();
            if (data != null && data.isArray()) {
                for (JsonNode item : data) {
                    if (item.isTextual()) {
                        ids.add(item.asText());
                    } else if (item.has("id")) {
                        ids.add(item.get("id").asText());
                    }
                }
            }
            return ids;
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExtractExpertException("failed to list Qianxun models: " + ex.getMessage(), ex);
        }
    }

    public String upload(long userId, String filename, byte[] content) {
        if (local != null) {
            return local.upload(userId, filename, content);
        }
        try {
            MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
            ByteArrayResource resource = new ByteArrayResource(content == null ? new byte[0] : content) {
                @Override
                public String getFilename() {
                    return filename == null || filename.isBlank() ? "upload.bin" : filename;
                }
            };
            parts.add("file", resource);
            String body = rest.post()
                .uri("/QianXunService/data/files/upload")
                .header("userId", Long.toString(userId))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(parts)
                .retrieve()
                .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode data = root.has("data") ? root.get("data") : root;
            String fileId = text(data, "fileId");
            if (fileId == null) {
                fileId = text(data, "id");
            }
            if (fileId == null || fileId.isBlank()) {
                throw new ExtractExpertException("Qianxun upload did not return file id");
            }
            return fileId;
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExtractExpertException("Qianxun file upload failed: " + ex.getMessage(), ex);
        }
    }

    public String chat(long userId, String model, String prompt) {
        if (model == null || model.isBlank()) {
            throw new ExtractExpertException("Qianxun expert profile is not configured");
        }
        if (local != null) {
            return local.chat(userId, model, prompt);
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("stream", false);
            payload.put("messages", List.of(Map.of("role", "user", "content", prompt == null ? "" : prompt)));
            String body = rest.post()
                .uri("/QianXunService/v1/chat/completions")
                .header("userId", Long.toString(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new ExtractExpertException("Qianxun expert returned empty content");
            }
            return content.asText();
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw new ExtractExpertException("Qianxun expert call failed: " + qianxunErrorDetail(ex), ex);
        } catch (RestClientException ex) {
            throw new ExtractExpertException("Qianxun expert call failed: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new ExtractExpertException("Qianxun expert call failed: " + ex.getMessage(), ex);
        }
    }

    public QianxunProperties properties() {
        return properties;
    }

    private String qianxunErrorDetail(RestClientResponseException ex) {
        String body = ex.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            try {
                JsonNode root = mapper.readTree(body);
                String error = text(root, "error");
                if (error != null && !error.isBlank()) {
                    return error;
                }
                String message = text(root, "message");
                if (message != null && !message.isBlank()) {
                    return message;
                }
            } catch (Exception ignored) {
                // keep the raw body when it is not JSON
            }
            return body;
        }
        return ex.getMessage();
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private static String trimSlash(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new ExtractExpertException("Qianxun base url is not configured");
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
