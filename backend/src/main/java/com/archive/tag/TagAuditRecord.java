package com.archive.tag;

import java.time.Instant;

public record TagAuditRecord(
    long operatorUserId,
    String tagId,
    String archiveIri,
    Instant time
) {
}
