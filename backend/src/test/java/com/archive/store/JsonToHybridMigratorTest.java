package com.archive.store;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonToHybridMigratorTest {
    @Test
    void importsLegacyArchivesOnceWhenDatabaseIsEmpty() throws Exception {
        Path dir = Files.createTempDirectory("legacy-data");
        Files.writeString(dir.resolve("archives.json"), """
            {"subjects":[{"iri":"https://archive.local/id/person/legacy","type":"Person","displayName":"赵六","createdBy":2}],
             "facts":{"https://archive.local/id/person/legacy":[{"propertyIri":"https://schema.org/name","value":"赵六","layer":"public","ownerUserId":null}]},
             "audits":[]}
            """);
        HybridStore store = HybridStoreFixture.openTempStore();
        JsonToHybridMigrator.migrateIfNeeded(store, dir);
        ArchiveService archives = ArchiveService.open(OntologyService.open(store), store);
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        assertEquals("赵六", archives.getVisible("https://archive.local/id/person/legacy", admin).publicValues().get("https://schema.org/name"));
        JsonToHybridMigrator.migrateIfNeeded(store, dir);
        assertEquals(1, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        store.close();
    }
}
