package com.archive.extract;

import java.util.List;
import java.util.Map;

public record ExtractCall(
    long userId,
    String sourceKind,
    String payload,
    String fileName,
    String fileId,
    List<Map<String, Object>> properties
) {
}
