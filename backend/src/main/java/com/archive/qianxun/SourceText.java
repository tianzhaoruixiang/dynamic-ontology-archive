package com.archive.qianxun;

import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SourceText {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SourceText() {
    }

    record Resolved(JsonNode request, String source) {
    }

    static String fileText(String filename, byte[] buffer) {
        byte[] data = buffer == null ? new byte[0] : buffer;
        if (filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".docx")) {
            byte[] xml = readZipEntry(data, "word/document.xml");
            if (xml != null) {
                return new String(xml, StandardCharsets.UTF_8)
                    .replaceAll("<[^>]+>", " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replaceAll("\\s+", " ")
                    .trim();
            }
        }
        return new String(data, StandardCharsets.UTF_8);
    }

    static Resolved resolveSource(String prompt, Map<String, StoredFile> files) {
        JsonNode request = parseRequest(prompt);
        JsonNode fileId = request.get("fileId");
        if (fileId != null && !fileId.isNull() && !fileId.asText("").isBlank()) {
            StoredFile stored = files == null ? null : files.get(fileId.asText());
            if (stored == null) {
                throw new ExtractExpertException("找不到上传文件");
            }
            String source = stored.content() == null ? "" : stored.content().trim();
            if (source.isEmpty()) {
                throw new ExtractExpertException("抽取材料为空");
            }
            return new Resolved(request, source);
        }
        List<String> texts = recordTexts(request.get("records"));
        String source = String.join("\n", texts).trim();
        if (source.isEmpty()) {
            throw new ExtractExpertException("抽取材料为空");
        }
        return new Resolved(request, source);
    }

    static JsonNode parseRequest(String prompt) {
        try {
            JsonNode parsed = MAPPER.readTree(prompt == null ? "" : prompt);
            if (parsed != null && parsed.isObject()) {
                return parsed;
            }
        } catch (Exception ignored) {
            // plain text prompts carry no request fields
        }
        ObjectNode raw = MAPPER.createObjectNode();
        raw.put("raw", prompt == null ? "" : prompt);
        return raw;
    }

    private static List<String> recordTexts(JsonNode records) {
        List<String> texts = new ArrayList<>();
        if (records == null || !records.isArray()) {
            return texts;
        }
        for (JsonNode item : records) {
            String text;
            if (item == null || item.isNull()) {
                text = "";
            } else if (item.isTextual()) {
                text = item.asText();
            } else if (item.isObject() && item.has("text") && item.get("text").isTextual()) {
                text = item.get("text").asText();
            } else {
                try {
                    text = MAPPER.writeValueAsString(item);
                } catch (Exception ex) {
                    text = item.toString();
                }
            }
            if (text != null && !text.trim().isEmpty()) {
                texts.add(text);
            }
        }
        return texts;
    }

    private static byte[] readZipEntry(byte[] buffer, String entryName) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(buffer))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entryName.equals(entry.getName())) {
                    return zip.readAllBytes();
                }
            }
        } catch (IOException ignored) {
            return null;
        }
        return null;
    }
}
