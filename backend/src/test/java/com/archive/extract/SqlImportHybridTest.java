package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import com.archive.tag.TagService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlImportHybridTest {
    @TempDir
    Path uploads;

    @Test
    void sqlImportPersistsWithoutExecutingUploadedStatements() {
        try (HybridServices hybrid = HybridServices.open()) {
            ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, call -> {
                throw new IllegalStateException("expert must not be called");
            }, null, null, hybrid.store, uploads, 0.9, 1, 60, 0, 100);
            extract.attachTagService(hybrid.tags);
            CurrentUser user = new CurrentUser(1, "admin", "管理员", 1, List.of("ADMIN"), Set.of("*"));
            String existing = hybrid.archives.create("Person", Map.of("https://schema.org/name", "已有"), user);
            String sql = "DROP TABLE archive_subject;\n"
                + "CREATE TABLE tbl_basic_archive_person (id bigint, chinese_name text, email text, college text, business_tags text);\n"
                + "INSERT INTO tbl_basic_archive_person VALUES (1, '甲', '[\\\"a@example.com\\\"]', '示例大学', '[\\\"标签\\\"]');\n"
                + "INSERT INTO tbl_basic_archive_person VALUES (2, NULL, NULL, NULL, NULL);\n";
            String relationsSql = "INSERT INTO tbl_basic_archive_person (chinese_name, relation_person) VALUES "
                + "('乙', '[{\"person_name\":\"甲\",\"relation_type\":\"同事\"}]');\n";
            String batch = extract.submitSql(sql.getBytes(StandardCharsets.UTF_8), "people.sql", "public", user);
            extract.await(batch);
            assertEquals("completed_with_errors", extract.progress(batch).status());
            assertTrue(Files.exists(uploads.resolve(batch + "-people.sql")));

            ArchiveService reloaded = ArchiveService.open(hybrid.ontology, hybrid.store);
            assertTrue(reloaded.hasSubject(existing));
            String person = reloaded.findIrisByProperty("Person", "https://schema.org/email", "a@example.com", user).get(0);
            String org = String.valueOf(reloaded.publicValues(person).get("https://schema.org/alumniOf"));
            assertEquals("示例大学", reloaded.publicValues(org).get("https://schema.org/name"));
            assertEquals(person, reloaded.publicValues(org).get("https://schema.org/alumni"));
            assertEquals(1, TagService.open(reloaded, hybrid.store).visibleTags(person, user).size());

            ExtractService resumed = ExtractService.open(hybrid.ontology, hybrid.archives, call -> {
                throw new IllegalStateException("expert must not be called");
            }, null, null, hybrid.store, uploads, 0.9, 1, 60, 0, 100);
            assertEquals(1, resumed.progress(batch).failed());
            resumed.retryFailed(batch, user);
            resumed.await(batch);
            assertEquals("completed_with_errors", resumed.progress(batch).status());
            assertEquals(1, resumed.progress(batch).success());
            String second = resumed.submitSql(relationsSql.getBytes(StandardCharsets.UTF_8), "more.sql", "public", user);
            resumed.await(second);
            assertEquals(1, resumed.progress(second).success());
            var relations = com.archive.relation.RelationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
            assertEquals(1, relations.listByPerson(person).size());
            extract.shutdown();
            resumed.shutdown();
        }
    }
}
