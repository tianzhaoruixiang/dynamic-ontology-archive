package com.archive.avatar;

public interface ObjectStore {
    void put(String objectId, byte[] bytes, String contentType);

    StoredObject get(String objectId);

    record StoredObject(byte[] bytes, String contentType) {
    }
}
