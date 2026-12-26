package com.archive.agent;

public record ReviewAssistSuggestion(
    String reviewId,
    String kind,
    String decision,
    String reason,
    double confidence
) {
}
