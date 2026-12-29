package com.archive.qianxun;

import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * In-process Qianxun experts. The former Node mock exposed models, upload and
 * chat-completions endpoints; the backend now serves those experts inside its
 * own process.
 */
class LocalQianxunService {
    static final List<String> MODELS = List.of(
        "extract-expert",
        "tag-expert",
        "ontology-expert",
        "review-expert"
    );

    private static final Pattern CHINESE_NAME = Pattern.compile("[\\u4e00-\\u9fa5]{2,4}");

    private final Map<String, StoredFile> files = new ConcurrentHashMap<>();
    private final AtomicLong fileSequence = new AtomicLong();
    private final LlmExtractor extractor;
    private final ObjectMapper mapper = new ObjectMapper();

    LocalQianxunService(LlmProperties llmProperties) {
        this.extractor = new LlmExtractor(llmProperties);
    }

    List<String> listModels() {
        return MODELS;
    }

    String upload(long userId, String filename, byte[] content) {
        byte[] data = content == null ? new byte[0] : content;
        String fileId = "file-" + userId + "-" + System.currentTimeMillis()
            + "-" + fileSequence.incrementAndGet();
        files.put(fileId, new StoredFile(
            userId, filename, data, SourceText.fileText(filename, data)));
        return fileId;
    }

    String chat(long userId, String model, String prompt) {
        if (model == null || !MODELS.contains(model)) {
            throw new ExtractExpertException("unknown model " + model);
        }
        String text = prompt == null ? "" : prompt;
        if (text.contains("FAIL_EXPERT")) {
            throw new ExtractExpertException("expert failed");
        }
        if (text.contains("NON_JSON")) {
            return "not-json";
        }
        return switch (model) {
            case "tag-expert" -> toJson(tagFromPrompt(text));
            case "ontology-expert" -> toJson(ontologyFromPrompt(text));
            case "review-expert" -> toJson(reviewFromPrompt(text));
            case "extract-expert" -> extractor.extract(text, files);
            default -> toJson(Map.of("suggestion", "noop"));
        };
    }

    private Map<String, Object> tagFromPrompt(String prompt) {
        if (prompt.contains("LOW_CONFIDENCE")) {
            return Map.of("tags", List.of(tag("待审核标签", 0.4, "low")));
        }
        Matcher matcher = CHINESE_NAME.matcher(prompt);
        if (matcher.find()) {
            return Map.of("tags", List.of(tag("重点关注", 0.95, matcher.group())));
        }
        return Map.of("tags", List.of(tag("自动标签", 0.95, "archive")));
    }

    private Map<String, Object> tag(String name, double confidence, String evidence) {
        Map<String, Object> tag = new LinkedHashMap<>();
        tag.put("name", name);
        tag.put("newTag", true);
        tag.put("confidence", confidence);
        tag.put("evidence", evidence);
        return tag;
    }

    private Map<String, Object> ontologyFromPrompt(String prompt) {
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("action", "add");
        suggestion.put("type", prompt.contains("Organization") ? "Organization" : "Person");
        suggestion.put("iri", "https://archive.local/ontology/archive#riskLevel");
        suggestion.put("label", "风险等级");
        suggestion.put("valueType", "string");
        suggestion.put("reason", "原文出现风险描述，建议新增属性，不直接发布");
        return Map.of("suggestions", List.of(suggestion));
    }

    private Map<String, Object> reviewFromPrompt(String prompt) {
        Map<String, Object> review = new LinkedHashMap<>();
        review.put("decision", prompt.contains("reject") ? "reject" : "approve");
        review.put("reason", "审核辅助仅提供建议，不代替人工审核");
        review.put("confidence", 0.82);
        return review;
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new ExtractExpertException("failed to serialize expert response: " + ex.getMessage(), ex);
        }
    }
}
