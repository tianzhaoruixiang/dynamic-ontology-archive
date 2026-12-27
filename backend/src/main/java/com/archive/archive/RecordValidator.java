package com.archive.archive;

import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

final class RecordValidator {
    private static final Pattern ATTACHMENT_URL = Pattern.compile("/api/attachments/[0-9a-fA-F-]{36}");

    private RecordValidator() {
    }

    static void validate(UiProperty property, Object value) {
        if (!(value instanceof Map<?, ?> record)) {
            throw new IllegalArgumentException(property.label() + "必须是结构化记录");
        }
        Map<String, RecordField> fields = new LinkedHashMap<>();
        for (RecordField field : property.recordFields()) {
            fields.put(field.name(), field);
        }
        for (Map.Entry<?, ?> entry : record.entrySet()) {
            RecordField field = fields.get(String.valueOf(entry.getKey()));
            if (field == null) {
                throw new IllegalArgumentException(property.label() + "包含未知字段：" + entry.getKey());
            }
            if (!isBlank(entry.getValue()) && !typeMatches(field.valueType(), entry.getValue())) {
                throw new IllegalArgumentException(property.label() + "的“" + field.label() + "”格式不正确");
            }
        }
        for (RecordField field : fields.values()) {
            if (field.required() && isBlank(record.get(field.name()))) {
                throw new IllegalArgumentException(property.label() + "的“" + field.label() + "”不能为空");
            }
        }
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private static boolean typeMatches(String type, Object value) {
        if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
            return false;
        }
        String text = String.valueOf(value).trim();
        return switch (type) {
            case "number" -> parses(text, Double::parseDouble);
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
            case "date" -> parses(text, LocalDate::parse);
            case "datetime" -> parses(text, LocalDate::parse) || parses(text, Instant::parse)
                || parses(text, OffsetDateTime::parse) || parses(text, LocalDateTime::parse);
            // 附件可见性按存储原值全等比较，带空格的地址存下后会读不到附件。
            case "file" -> ATTACHMENT_URL.matcher(String.valueOf(value)).matches();
            default -> true;
        };
    }

    private static boolean parses(String text, Function<String, ?> parser) {
        try {
            parser.apply(text);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
