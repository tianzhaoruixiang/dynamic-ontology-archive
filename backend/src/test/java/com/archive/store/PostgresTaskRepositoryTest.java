package com.archive.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PostgresTaskRepositoryTest {
    @Test
    void savesAndLoadsExtractSnapshot() throws Exception {
        HybridStore store = HybridStoreFixture.openTempStore();
        PostgresTaskRepository repo = new PostgresTaskRepository(store.jdbc());
        repo.saveSnapshot("extract-snapshot", "active", "{\"batches\":[{\"id\":\"b1\",\"status\":\"completed\"}]}");
        String loaded = repo.loadSnapshot("extract-snapshot");
        assertNotNull(loaded);
        JsonNode json = new ObjectMapper().readTree(loaded);
        assertEquals("b1", json.path("batches").get(0).path("id").asText());
        assertEquals("completed", json.path("batches").get(0).path("status").asText());
        store.close();
    }
}
