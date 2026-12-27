package com.archive.avatar;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryObjectStore implements ObjectStore {
    private final Map<String, StoredObject> objects = new ConcurrentHashMap<>();

    @Override
    public void put(String objectId, byte[] bytes, String contentType) {
        objects.put(objectId, new StoredObject(bytes.clone(), contentType));
    }

    @Override
    public StoredObject get(String objectId) {
        StoredObject stored = objects.get(objectId);
        if (stored == null) {
            return null;
        }
        return new StoredObject(stored.bytes().clone(), stored.contentType());
    }
}
