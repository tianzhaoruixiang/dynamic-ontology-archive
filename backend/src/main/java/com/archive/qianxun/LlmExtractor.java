package com.archive.qianxun;

import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-process extract-expert implementation. The former Node Qianxun mock used
 * to call DeepSeek from a separate service; the backend now owns that logic.
 */
class LlmExtractor {
    private static final String SYSTEM_PROMPT =
        "你是档案本体抽取模型。根据材料正文和已发布本体清单抽取人物、机构、关系与通联，只输出符合约定结构的 JSON。";

    private static final String OUTPUT_INSTRUCTIONS = String.join("",
        "只返回紧凑 JSON 对象，不要缩进和多余空白。字段必须是 persons、organizations、relations、personRelations、communications、unaligned。proposedProperties 可选。",
        "persons 和 organizations 的每个元素必须是实体对象，属性放在 properties 数组里。",
        "properties 每项包含 iri、value、confidence、evidence。已知属性的 iri 来自给定属性列表。",
        "relations 每项包含 personIndex、organizationIndex、property、confidence，下标从 0 开始。",
        "personRelations 每项包含 fromPersonIndex、toPersonIndex、fromIdentity、toIdentity、type、confidence、evidence。type 必须来自 relationTypes。",
        "communications 每项包含 subjectPersonIndex、peerPersonIndex、subjectIdentity、peerIdentity、channel、occurredAt、direction、durationSeconds、size、confidence、evidence。channel 必须来自 communicationChannels。",
        "姓名取材料中的真实人名，不得把个人简历、补充材料、基本信息等标题当作姓名。",
        "persons 的第一个人物必须是材料主体。",
        "机构名取真实机构名称。worksFor、affiliation、alumniOf、sourceDocument 等对象属性的 value 必须是档案 IRI；机构名写入 organizations，再用 relations 关联，不要把机构名填进对象属性。",
        "机构若原文出现税号、LEI、DUNS 或机构标识，必须写入 organizations 对应属性 taxID、leiCode、duns、identifier。",
        "relations.property 使用完整 IRI，例如 https://schema.org/worksFor。不要输出 sourceDocument。",
        "同一通联只从材料主体视角写一条。同名不同人不得仅凭姓名建立关系，必须依据证件号、邮箱或电话对齐。",
        "valueType 为 record 的属性是结构化记录。value 必须是对象或对象数组，字段名使用该属性 recordFields 中的 name，不要把整段履历写成字符串。",
        "教育经历写入 educationExperience，字段用 school、degree、major、startDate、endDate。工作单位和职务写入 workExperience，字段用 organization、title、startDate、endDate。同时把机构写入 organizations，并用 worksFor 或 alumniOf 关联。",
        "只抽取原文出现的事实，不编造。已经对齐的字段不要再放进 unaligned。"
    );

    private final LlmProperties properties;
    private final ObjectMapper mapper = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final RestClient rest;

    LlmExtractor(LlmProperties properties) {
        this.properties = properties == null ? new LlmProperties() : properties;
        Duration timeout = Duration.ofMillis(Math.max(this.properties.getTimeoutMs(), 1));
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder()
            .baseUrl(trimSlash(this.properties.getBaseUrl()))
            .requestFactory(factory)
            .build();
    }

    String extract(String prompt, Map<String, StoredFile> files) {
        if (!properties.configured()) {
            throw new ExtractExpertException("未配置大模型");
        }
        SourceText.Resolved resolved = SourceText.resolveSource(prompt, files);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.getModel());
        payload.put("stream", false);
        payload.put("max_tokens", properties.getMaxTokens());
        payload.put("thinking", Map.of("type", "disabled"));
        payload.put("response_format", Map.of("type", "json_object"));
        payload.put("messages", List.of(
            message("system", SYSTEM_PROMPT),
            message("user", buildUserPrompt(resolved.request(), resolved.source()))
        ));
        try {
            String body = rest.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + properties.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode choice = root.path("choices").path(0);
            JsonNode contentNode = choice.path("message").path("content");
            String content = contentNode.isMissingNode() || contentNode.isNull()
                ? "" : contentNode.asText("");
            if ("length".equals(choice.path("finish_reason").asText(""))) {
                throw new ExtractExpertException("大模型返回的 JSON 被截断");
            }
            if (content.trim().isEmpty()) {
                throw new ExtractExpertException("大模型返回空内容");
            }
            return normalizeExpertJson(content);
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw new ExtractExpertException(
                "大模型抽取失败: HTTP " + ex.getStatusCode().value(), ex);
        } catch (Exception ex) {
            if (isTimeout(ex)) {
                throw new ExtractExpertException("大模型抽取超时", ex);
            }
            throw new ExtractExpertException("大模型抽取失败: " + errorMessage(ex), ex);
        }
    }

    String buildUserPrompt(JsonNode request, String source) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("task", "extract-person-organization");
        payload.put("sourceKind", sourceKind(request));
        payload.put("properties", arrayOrEmpty(request.get("properties")));
        payload.put("relationTypes", arrayOrEmpty(request.get("relationTypes")));
        payload.put("communicationChannels", arrayOrEmpty(request.get("communicationChannels")));
        payload.put("source", source);
        payload.put("output", OUTPUT_INSTRUCTIONS);
        try {
            return mapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new ExtractExpertException("failed to build extract prompt: " + errorMessage(ex), ex);
        }
    }

    String normalizeExpertJson(String raw) {
        String text = unwrapJson(raw);
        JsonNode parsed;
        try {
            parsed = mapper.readTree(text);
        } catch (Exception ex) {
            throw new ExtractExpertException("大模型返回的 JSON 无法解析", ex);
        }
        if (parsed == null || !parsed.isObject()) {
            throw new ExtractExpertException("大模型返回的 JSON 无法解析");
        }
        JsonNode persons = entityArray(parsed.get("persons"));
        JsonNode organizations = entityArray(parsed.get("organizations"));
        if (!isEntityArray(persons) || !isEntityArray(organizations)) {
            throw new ExtractExpertException("人物或机构不是实体数组");
        }
        ObjectNode normalized = mapper.createObjectNode();
        normalized.set("persons", persons);
        normalized.set("organizations", organizations);
        normalized.set("relations", arrayOrEmpty(parsed.get("relations")));
        normalized.set("personRelations", arrayOrEmpty(parsed.get("personRelations")));
        normalized.set("communications", arrayOrEmpty(parsed.get("communications")));
        normalized.set("unaligned", arrayOrEmpty(parsed.get("unaligned")));
        if (parsed.has("proposedProperties") && parsed.get("proposedProperties").isArray()) {
            normalized.set("proposedProperties", parsed.get("proposedProperties"));
        }
        try {
            return mapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new ExtractExpertException("大模型返回的 JSON 无法解析", ex);
        }
    }

    private static JsonNode entityArray(JsonNode node) {
        if (node == null || node.isNull()) {
            return new ObjectMapper().createArrayNode();
        }
        return node;
    }

    private static boolean isEntityArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return false;
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                return false;
            }
            JsonNode properties = item.get("properties");
            if (properties == null || !properties.isArray()) {
                return false;
            }
        }
        return true;
    }

    private static JsonNode arrayOrEmpty(JsonNode node) {
        if (node != null && node.isArray()) {
            return node;
        }
        return new ObjectMapper().createArrayNode();
    }

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    private static String sourceKind(JsonNode request) {
        JsonNode kind = request.get("sourceKind");
        if (kind != null && kind.isTextual() && !kind.asText().isEmpty()) {
            return kind.asText();
        }
        JsonNode fileId = request.get("fileId");
        boolean hasFileId = fileId != null && !fileId.isNull() && !fileId.asText("").isBlank();
        return hasFileId ? "unstructured" : "structured";
    }

    private static String unwrapJson(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.startsWith("```")) {
            int firstNl = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                text = text.substring(firstNl + 1, lastFence).trim();
            }
        }
        return text;
    }

    private static boolean isTimeout(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("timed out") || lower.contains("timeout")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static String errorMessage(Throwable error) {
        String message = error == null ? null : error.getMessage();
        return message == null || message.isBlank()
            ? (error == null ? "unknown" : error.getClass().getSimpleName()) : message;
    }

    private static String trimSlash(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "https://api.deepseek.com";
        }
        String text = baseUrl.trim();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }
}
