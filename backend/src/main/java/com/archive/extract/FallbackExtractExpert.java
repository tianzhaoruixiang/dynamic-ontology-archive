package com.archive.extract;

import com.archive.qianxun.LlmProperties;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunExtractExpert;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FallbackExtractExpert implements ExtractExpert {
    private final QianxunClient qianxunClient;
    private final QianxunExtractExpert qianxunExpert;
    private final LlmProperties llmProperties;
    private final RestClient llmRest;
    private final ObjectMapper mapper = new ObjectMapper();

    public FallbackExtractExpert(QianxunClient qianxunClient, LlmProperties llmProperties) {
        this.qianxunClient = qianxunClient;
        this.qianxunExpert = new QianxunExtractExpert(qianxunClient);
        this.llmProperties = llmProperties == null ? new LlmProperties() : llmProperties;
        Duration timeout = Duration.ofMillis(Math.max(this.llmProperties.getTimeoutMs(), 1));
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(timeout);
        this.llmRest = RestClient.builder()
            .baseUrl(trimSlash(this.llmProperties.getBaseUrl()))
            .requestFactory(factory)
            .build();
    }

    @Override
    public String extract(ExtractCall call) {
        if (importExpertAvailable(call.userId())) {
            return qianxunExpert.extract(call);
        }
        if (!"structured".equals(call.sourceKind())) {
            throw new ExtractExpertException("未配置档案导入专家，非结构化材料无法抽取");
        }
        if (!llmProperties.configured()) {
            throw new ExtractExpertException("未配置档案导入专家，也未配置大模型");
        }
        return extractWithLlm(call);
    }

    public String upload(long userId, String filename, byte[] content) {
        if (!importExpertAvailable(userId)) {
            throw new ExtractExpertException("未配置档案导入专家，非结构化材料无法抽取");
        }
        return qianxunExpert.upload(userId, filename, content);
    }

    private boolean importExpertAvailable(long userId) {
        String profile = qianxunClient.properties().getExtractProfile();
        if (profile == null || profile.isBlank()) {
            return false;
        }
        try {
            return qianxunClient.listModels(userId).stream().anyMatch(profile::equals);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private String extractWithLlm(ExtractCall call) {
        try {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("task", "extract-person-organization");
            prompt.put("sourceKind", "structured");
            prompt.put("properties", call.properties());
            prompt.put("relationTypes", call.relationTypes() == null ? List.of() : call.relationTypes());
            prompt.put("communicationChannels",
                call.communicationChannels() == null ? List.of() : call.communicationChannels());
            prompt.put("records", mapper.readValue(call.payload() == null ? "[]" : call.payload(), Object.class));
            prompt.put("output", """
                只返回紧凑 JSON 对象，不要缩进和多余空白。字段必须是 persons、organizations、relations、personRelations、communications、unaligned。proposedProperties 可选。
                persons 和 organizations 的每个元素必须是实体对象，属性放在 properties 数组里，不要把属性直接放进 persons 或 organizations。
                properties 每项包含 iri、value、confidence、evidence。已知属性的 iri 来自给定属性列表；清单外属性可以自造名称，并在 proposedProperties 中给出 name、label、type、valueType、multiValued、evidence。
                relations 每项包含 personIndex、organizationIndex、property、confidence，下标从 0 开始，property 使用关系属性 iri，例如 https://schema.org/worksFor。
                personRelations 每项包含 fromPersonIndex、toPersonIndex、fromIdentity、toIdentity、type、confidence、evidence。type 必须来自 relationTypes。身份对象可含 identifier、email、telephone。
                communications 每项包含 subjectPersonIndex、peerPersonIndex、subjectIdentity、peerIdentity、channel、occurredAt、direction、durationSeconds、size、confidence、evidence。channel 必须来自 communicationChannels。
                valueType 为 record 的属性是结构化记录。value 必须是对象或对象数组，字段名使用该属性 recordFields 中的 name，不要把整段履历写成字符串。
                教育经历写入 educationExperience，字段用 school、degree、major、startDate、endDate。工作单位和职务写入 workExperience，字段用 organization、title、startDate、endDate。同时把机构写入 organizations，并用 worksFor 或 alumniOf 关联。
                只输出有值的属性。已经对齐的字段不要再放进 unaligned。
                示例：{"persons":[{"properties":[{"iri":"https://schema.org/name","value":"张三","confidence":0.96,"evidence":"姓名"}]}],"organizations":[],"relations":[],"personRelations":[],"communications":[],"unaligned":[]}
                """);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", llmProperties.getModel());
            payload.put("stream", false);
            payload.put("max_tokens", 16384);
            payload.put("thinking", Map.of("type", "disabled"));
            payload.put("response_format", Map.of("type", "json_object"));
            payload.put("messages", List.of(
                Map.of("role", "system", "content", "你是档案结构化抽取模型。根据输入记录抽取人物和机构，只输出符合约定结构的 JSON。"),
                Map.of("role", "user", "content", mapper.writeValueAsString(prompt))
            ));
            String body = llmRest.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + llmProperties.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);
            JsonNode root = mapper.readTree(body == null ? "{}" : body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new ExtractExpertException("大模型返回空内容");
            }
            return normalizeExpertJson(content.asText());
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExtractExpertException("大模型抽取失败: " + ex.getMessage(), ex);
        }
    }

    String normalizeExpertJson(String raw) {
        try {
            JsonNode root = mapper.readTree(unwrapJson(raw));
            if (root == null || !root.isObject()) {
                throw new ExtractExpertException("大模型返回的 JSON 无法解析");
            }
            ObjectNode normalized = mapper.createObjectNode();
            ArrayNode persons = normalizeEntities(root.get("persons"));
            ArrayNode organizations = normalizeEntities(root.get("organizations"));
            normalized.set("persons", persons);
            normalized.set("organizations", organizations);
            normalized.set("relations", normalizeRelations(root.get("relations"), persons, organizations));
            normalized.set("personRelations", copyArray(root.get("personRelations")));
            normalized.set("communications", copyArray(root.get("communications")));
            normalized.set("unaligned", normalizeUnaligned(root.get("unaligned")));
            if (root.has("proposedProperties")) {
                normalized.set("proposedProperties", copyArray(root.get("proposedProperties")));
            }
            return mapper.writeValueAsString(normalized);
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExtractExpertException("大模型返回的 JSON 无法解析", ex);
        }
    }

    private ArrayNode normalizeEntities(JsonNode node) {
        ArrayNode entities = mapper.createArrayNode();
        if (node == null || node.isNull()) {
            return entities;
        }
        if (node.isObject()) {
            entities.add(normalizeEntity(node));
            return entities;
        }
        if (!node.isArray() || node.isEmpty()) {
            return entities;
        }
        boolean allProperties = true;
        for (JsonNode item : node) {
            if (!looksLikeProperty(item)) {
                allProperties = false;
                break;
            }
        }
        if (allProperties) {
            ObjectNode entity = mapper.createObjectNode();
            ArrayNode properties = mapper.createArrayNode();
            for (JsonNode item : node) {
                properties.add(normalizeProperty(item));
            }
            entity.set("properties", properties);
            entities.add(entity);
            return entities;
        }
        for (JsonNode item : node) {
            if (item != null && item.isObject()) {
                entities.add(normalizeEntity(item));
            }
        }
        return entities;
    }

    private ObjectNode normalizeEntity(JsonNode node) {
        ObjectNode entity = mapper.createObjectNode();
        ArrayNode properties = mapper.createArrayNode();
        JsonNode source = node.has("properties") ? node.get("properties") : node;
        if (source != null && source.isArray()) {
            for (JsonNode item : source) {
                if (looksLikeProperty(item) || (item != null && item.isObject() && item.has("iri"))) {
                    properties.add(normalizeProperty(item));
                }
            }
        } else if (source != null && source.isObject()) {
            source.fields().forEachRemaining(entry -> {
                if (isEntityMeta(entry.getKey())) {
                    return;
                }
                properties.add(normalizePropertyObject(entry.getKey(), entry.getValue()));
            });
        }
        entity.set("properties", properties);
        return entity;
    }

    private ObjectNode normalizeProperty(JsonNode node) {
        String iri = firstText(node, "iri", "property", "propertyIri", "name");
        JsonNode value = node.has("value") ? node.get("value") : node.get("text");
        return propertyNode(iri, value, node.path("confidence").asDouble(0), firstText(node, "evidence", "source"));
    }

    private ObjectNode normalizePropertyObject(String iri, JsonNode node) {
        if (node != null && node.isObject() && (node.has("value") || node.has("confidence"))) {
            JsonNode value = node.has("value") ? node.get("value") : node.get("text");
            return propertyNode(iri, value, node.path("confidence").asDouble(0), firstText(node, "evidence", "source"));
        }
        return propertyNode(iri, node, 0.9, null);
    }

    private ObjectNode propertyNode(String iri, JsonNode value, double confidence, String evidence) {
        ObjectNode property = mapper.createObjectNode();
        property.put("iri", iri == null ? "" : iri);
        if (value == null || value.isNull() || value.isMissingNode()) {
            property.putNull("value");
        } else {
            property.set("value", value);
        }
        property.put("confidence", confidence);
        if (evidence == null || evidence.isBlank()) {
            property.putNull("evidence");
        } else {
            property.put("evidence", evidence);
        }
        return property;
    }

    private ArrayNode normalizeRelations(JsonNode node, ArrayNode persons, ArrayNode organizations) {
        ArrayNode relations = mapper.createArrayNode();
        if (node == null || !node.isArray()) {
            return relations;
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            ObjectNode relation = mapper.createObjectNode();
            int personIndex = indexOf(item, "personIndex", "person");
            int organizationIndex = indexOf(item, "organizationIndex", "organization");
            if (personIndex < 0) {
                personIndex = findEntityIndex(persons, firstText(item, "subject", "personName", "from"));
            }
            if (organizationIndex < 0) {
                organizationIndex = findEntityIndex(organizations, firstText(item, "object", "organizationName", "to"));
            }
            relation.put("personIndex", personIndex);
            relation.put("organizationIndex", organizationIndex);
            relation.put("property", firstText(item, "property", "predicate", "iri", "name"));
            relation.put("confidence", item.path("confidence").asDouble(0));
            relations.add(relation);
        }
        return relations;
    }

    private ArrayNode normalizeUnaligned(JsonNode node) {
        return copyArray(node);
    }

    private ArrayNode copyArray(JsonNode node) {
        ArrayNode items = mapper.createArrayNode();
        if (node != null && node.isArray()) {
            items.addAll((ArrayNode) node);
        }
        return items;
    }

    private int findEntityIndex(ArrayNode entities, String name) {
        if (name == null || name.isBlank()) {
            return -1;
        }
        String expected = name.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < entities.size(); i++) {
            JsonNode properties = entities.get(i).path("properties");
            if (!properties.isArray()) {
                continue;
            }
            for (JsonNode property : properties) {
                String iri = property.path("iri").asText("");
                if (!iri.endsWith("/name") && !iri.endsWith("#name") && !"name".equals(iri)) {
                    continue;
                }
                JsonNode valueNode = property.get("value");
                if (valueNode != null && valueNode.isArray()) {
                    for (JsonNode item : valueNode) {
                        if (expected.equals(item.asText("").trim().toLowerCase(Locale.ROOT))) {
                            return i;
                        }
                    }
                    continue;
                }
                String value = valueNode == null ? "" : valueNode.asText("");
                if (expected.equals(value.trim().toLowerCase(Locale.ROOT))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean looksLikeProperty(JsonNode node) {
        return node != null && node.isObject() && node.has("value") && !node.has("properties");
    }

    private static boolean isEntityMeta(String key) {
        return "properties".equals(key) || "iri".equals(key) || "type".equals(key) || "id".equals(key);
    }

    private static int indexOf(JsonNode node, String primary, String alias) {
        if (node.has(primary) && node.get(primary).canConvertToInt()) {
            return node.get(primary).asInt(-1);
        }
        if (node.has(alias) && node.get(alias).canConvertToInt()) {
            return node.get(alias).asInt(-1);
        }
        return -1;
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

    private static String firstText(JsonNode node, String... fields) {
        if (node == null) {
            return "";
        }
        for (String field : fields) {
            if (node.has(field) && !node.get(field).isNull()) {
                String value = node.get(field).asText();
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        return "";
    }

    private static String trimSlash(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "https://api.deepseek.com";
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
