package com.archive.extract;

import java.util.List;
import java.util.Map;

public record ExtractCall(
    long userId,
    String sourceKind,
    String payload,
    String fileName,
    String fileId,
    List<Map<String, Object>> properties,
    List<Map<String, Object>> relationTypes,
    List<Map<String, Object>> communicationChannels
) {
    public ExtractCall(
            long userId,
            String sourceKind,
            String payload,
            String fileName,
            String fileId,
            List<Map<String, Object>> properties) {
        this(userId, sourceKind, payload, fileName, fileId, properties, List.of(), List.of());
    }
}
