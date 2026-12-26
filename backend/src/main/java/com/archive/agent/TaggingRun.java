package com.archive.agent;

public record TaggingRun(
    int processed,
    int autoApplied,
    int pendingReview,
    String status,
    String error
) {
    public TaggingRun(int processed, int autoApplied) {
        this(processed, autoApplied, 0, "completed", null);
    }
}
