package com.archive.tag;

public record Tag(String id, String name, long ownerUserId, boolean auto) {
    public Tag(String id, String name, long ownerUserId) {
        this(id, name, ownerUserId, false);
    }
}
