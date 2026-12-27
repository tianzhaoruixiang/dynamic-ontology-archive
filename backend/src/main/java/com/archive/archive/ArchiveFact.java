package com.archive.archive;

public record ArchiveFact(
    String propertyIri,
    Object value,
    String layer,
    Long ownerUserId
) {
    static final String PUBLIC = "public";
    static final String PRIVATE = "private";

    static ArchiveFact publicValue(String propertyIri, Object value) {
        return new ArchiveFact(propertyIri, value, PUBLIC, null);
    }

    static ArchiveFact privateValue(String propertyIri, Object value, long ownerUserId) {
        return new ArchiveFact(propertyIri, value, PRIVATE, ownerUserId);
    }

    boolean isPublic() {
        return PUBLIC.equals(layer);
    }

    boolean isPrivate() {
        return PRIVATE.equals(layer);
    }
}
