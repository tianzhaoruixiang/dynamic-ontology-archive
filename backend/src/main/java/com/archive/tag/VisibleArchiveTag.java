package com.archive.tag;

public record VisibleArchiveTag(
    String id,
    String name,
    long ownerUserId,
    boolean auto,
    String layer,
    Long assignmentOwnerUserId
) {
}
