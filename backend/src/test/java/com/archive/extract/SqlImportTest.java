package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import com.archive.store.Tdb2RelationStore;
import com.archive.tag.Tag;
import com.archive.tag.TagService;
import org.apache.jena.query.DatasetFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlImportTest {
    private static final String S = "https://schema.org/";
    private static final String A = OntologyService.ARCHIVE_NS;
    private static final OntologyService ONTOLOGY = OntologyService.loadDefault();
    private static final CurrentUser USER = new CurrentUser(1, "admin", "管理员", 1, List.of("ADMIN"), Set.of("*"));

    private ArchiveService archives;
    private ExtractService extract;
    private TagService tags;
    private RelationService relations;
    private AtomicInteger expertCalls;

    @BeforeEach
    void setUp() {
        archives = new ArchiveService(ONTOLOGY);
        expertCalls = new AtomicInteger();
        extract = ExtractService.inMemory(call -> {
            expertCalls.incrementAndGet();
            throw new IllegalStateException("expert must not be called");
        }, archives, ONTOLOGY);
        tags = TagService.inMemory(archives);
        relations = new RelationService(new Tdb2RelationStore(DatasetFactory.createTxnMem()), archives, ONTOLOGY);
        extract.attachTagService(tags);
        extract.attachRelationService(relations);
    }

    @AfterEach
    void tearDown() {
        extract.shutdown();
        assertEquals(0, expertCalls.get());
    }

    @Test
    void importsSampleStyleDumpIntoPersonsAndOrganizations() {
        String sql = """
            SET NAMES utf8mb4;
            DROP TABLE IF EXISTS `tbl_basic_archive_person`;
            CREATE TABLE `tbl_basic_archive_person`  (
              `id` bigint(0) NOT NULL COMMENT '自增唯一编号',
              `domain` varchar(50) NOT NULL COMMENT '领域',
              `chinese_name` text NULL COMMENT '中文名称',
              `birthday` date NULL DEFAULT NULL COMMENT '出生日期',
              `college` varchar(255) NULL DEFAULT NULL COMMENT '最高学历毕业院校',
              `organization` text NULL COMMENT '当前工作单位',
              `passport` array<varchar NULL COMMENT '护照号码列表',
              `mobile_number` array<varchar NULL COMMENT '手机号码列表',
              `business_tags` variant NULL COMMENT '业务标签列表',
              `behavior_score` int(0) NULL DEFAULT 0 COMMENT '行为分值',
              UNIQUE INDEX `idx_person_cname`(`chinese_name`) USING INVERTED
            ) ENGINE = Doris;
            INSERT INTO `tbl_basic_archive_person` VALUES (1, 'D', '测试甲', '2001-07-21', '示例大学', '[\\"示例公司\\"]', '[\\"P1001\\"]', '[\\"13800000001\\"]', '[\\"示例标签\\"]', 0);
            INSERT INTO `tbl_basic_archive_person` VALUES (2, 'D', '测试乙', '1999-01-01', '示例大学', NULL, NULL, NULL, '[\\"示例标签\\"]', 0);
            """;
        ExtractResult result = run(sql);
        assertEquals("completed", result.status());
        assertEquals(2, result.ingested());
        assertEquals(2, result.total());
        BatchTask task = extract.listBatches(USER).get(0);
        assertEquals("sql", task.kind());
        assertEquals("people.sql", task.filename());

        String person = only("Person", S + "name", "测试甲");
        Map<String, Object> values = archives.publicValues(person);
        assertEquals("2001-07-21", values.get(S + "birthDate"));
        assertEquals("P1001", values.get(A + "passport"));
        assertEquals("13800000001", values.get(S + "telephone"));
        String college = only("Organization", S + "name", "示例大学");
        assertEquals(college, values.get(S + "alumniOf"));
        assertEquals(only("Organization", S + "name", "示例公司"), values.get(S + "worksFor"));
        assertEquals(2, archives.listVisible("Organization", USER).size());
        assertEquals(List.of("示例标签"), tags.visibleTags(person, USER).stream().map(Tag::name).toList());

        Map<?, ?> provenance = (Map<?, ?>) values.get(A + "importProvenance");
        assertEquals("people.sql", provenance.get("sourceFile"));
        assertEquals("1", provenance.get("sourceId"));
        assertEquals("测试甲", provenance.get("displayName"));
        assertNotNull(provenance.get("rowNumber"));
        assertNotNull(provenance.get("importedBy"));
        assertNotNull(provenance.get("importedAt"));
        assertTrue(String.valueOf(provenance.get("originalValues")).contains("P1001"));
        assertFalse(String.valueOf(provenance.get("originalValues")).contains("behavior_score"));
        assertFalse(values.toString().contains("domain"));
    }

    @Test
    void identityCodesAlignToExistingPersons() {
        Map<String, String> codes = new LinkedHashMap<>();
        codes.put("id_card", S + "identifier");
        codes.put("passport", A + "passport");
        codes.put("mobile_number", S + "telephone");
        codes.put("email", S + "email");
        codes.put("wechat_account", A + "wechatAccount");
        int index = 0;
        for (Map.Entry<String, String> code : codes.entrySet()) {
            String value = "code" + index + "@x";
            String existing = archives.create("Person", Map.of(S + "name", "原名" + index, code.getValue(), value), USER);
            ExtractResult result = run(insert(Map.of("chinese_name", "新名" + index, code.getKey(), value,
                "gender", "男")));
            assertEquals(1, result.ingested(), code.getKey());
            assertEquals("男", archives.publicValues(existing).get(S + "gender"), code.getKey());
            index++;
        }
        assertEquals(codes.size(), archives.listVisible("Person", USER).size());
    }

    @Test
    void sameCodeWithinBatchMerges() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲", "passport", "P1"))
            + insert(Map.of("chinese_name", "甲", "passport", "P1", "gender", "女")));
        assertEquals(2, result.ingested());
        assertEquals("女", archives.publicValues(only("Person", A + "passport", "P1")).get(S + "gender"));
    }

    @Test
    void conflictingCodesGoToReview() {
        archives.create("Person", Map.of(S + "name", "甲", A + "passport", "P1"), USER);
        archives.create("Person", Map.of(S + "name", "乙", S + "email", "b@example.com"), USER);
        ExtractResult result = run(insert(Map.of("chinese_name", "丙", "passport", "P1", "email", "b@example.com")));
        assertEquals(1, result.pendingReview());
        assertEquals(2, archives.listVisible("Person", USER).size());
    }

    @Test
    void sharedCodeWithDifferentBirthDateGoesToReview() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲", "birthday", "1990-01-01", "mobile_number", "138"))
            + insert(Map.of("chinese_name", "乙", "birthday", "1980-01-01", "mobile_number", "138")));
        assertEquals(1, result.ingested());
        assertEquals(1, result.pendingReview());
    }

    @Test
    void sameNameAndBirthDateWithoutCodeGoesToReview() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲", "birthday", "1990-01-01"))
            + insert(Map.of("chinese_name", "甲", "birthday", "1990-01-01", "business_tags", "[\"标签\"]",
                "college", "示例大学")));
        assertEquals(1, result.ingested());
        assertEquals(1, result.pendingReview());
        ExtractReview review = extract.listReviews(USER).get(0);
        String person = only("Person", S + "name", "甲");
        assertEquals(person, review.candidate().get("existingIri"));
        extract.approve(review.id(), USER);
        assertEquals(only("Organization", S + "name", "示例大学"), archives.publicValues(person).get(S + "alumniOf"));
        assertEquals(1, tags.visibleTags(person, USER).size());
    }

    @Test
    void sameNameWithoutBirthDateCreatesSeparatePersons() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲")) + insert(Map.of("chinese_name", "甲")));
        assertEquals(2, result.ingested());
        assertEquals(2, archives.listVisible("Person", USER).size());
    }

    @Test
    void existingOrganizationIsReusedByName() {
        String org = archives.create("Organization", Map.of(S + "name", "示例公司"), USER);
        run(insert(Map.of("chinese_name", "甲", "organization", " 示例公司 ")));
        assertEquals(org, archives.publicValues(only("Person", S + "name", "甲")).get(S + "worksFor"));
        assertEquals(1, archives.listVisible("Organization", USER).size());
    }

    @Test
    void relationsOnlyLinkExistingPersons() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲", "relation_person",
                "[{\"person_name\":\"乙\",\"relation_type\":\"同事\"},"
                    + "{\"person_name\":\"未披露姓名\",\"relation_type\":\"家庭\",\"remarks\":\"未知亲属\"},"
                    + "{\"person_name\":\"甲母亲\",\"relation_type\":\"家庭\"},"
                    + "{\"person_name\":\"丙\",\"relation_type\":\"同学\"}]"))
            + insert(Map.of("chinese_name", "乙")));
        assertEquals(2, result.ingested());
        assertEquals(2, archives.listVisible("Person", USER).size());
        String from = only("Person", S + "name", "甲");
        List<PersonRelation> links = relations.listByPerson(from);
        assertEquals(1, links.size());
        assertEquals(only("Person", S + "name", "乙"), links.get(0).toIri());
        assertEquals("colleague", links.get(0).type());
        String remark = String.valueOf(archives.publicValues(from).get(A + "remark"));
        assertTrue(remark.contains("未知亲属"));
        assertTrue(remark.contains("甲母亲"));
        assertTrue(remark.contains("丙"));
    }

    @Test
    void failedRowsDoNotStopTheBatchAndCanBeRetried() {
        ExtractResult result = run(insert(Map.of("chinese_name", "甲"))
            + "INSERT INTO tbl_basic_archive_person (chinese_name, birthday) VALUES (NULL, '2000-01-01');\n"
            + "INSERT INTO tbl_basic_archive_person (chinese_name) VALUES ('坏);\n"
            + insert(Map.of("chinese_name", "乙")));
        assertEquals("completed_with_errors", result.status());
        assertEquals(2, result.ingested());
        assertEquals(2, result.failed());
        assertEquals(4, result.total());
        assertTrue(extract.progress(result.batchId()).error().contains("显示名"));
        extract.retryFailed(result.batchId(), USER);
        extract.await(result.batchId());
        BatchProgress progress = extract.progress(result.batchId());
        assertEquals("completed_with_errors", progress.status());
        assertEquals(2, progress.success());
        assertEquals(2, progress.failed());
    }

    @Test
    void retryingFixedRowImportsIt() {
        OntologyService ontology = OntologyService.loadDefault();
        ontology.addLocalProperty("Person", A + "mustHave", "必填", "string", true);
        ontology.updateDraftProperty(A + "mustHave", Map.of("required", true));
        ontology.publish();
        ArchiveService local = new ArchiveService(ontology);
        ExtractService service = ExtractService.inMemory(call -> {
            throw new IllegalStateException("expert must not be called");
        }, local, ontology);
        try {
            String batch = service.submitSql(bytes(insert(Map.of("chinese_name", "甲"))), "people.sql", "public", USER);
            service.await(batch);
            assertEquals(1, service.progress(batch).failed());
            ontology.updateProperty(A + "mustHave", Map.of("required", false));
            ontology.publish();
            service.retryFailed(batch, USER);
            service.await(batch);
            assertEquals("completed", service.progress(batch).status());
            assertEquals(1, service.progress(batch).success());
        } finally {
            service.shutdown();
        }
    }

    @Test
    void invalidDumpFailsWholeBatch() {
        ExtractResult result = run("DROP TABLE archive_subject;");
        assertEquals("failed", result.status());
        assertEquals(1, result.failed());
        assertNotNull(extract.progress(result.batchId()).error());
    }

    @Test
    void privateLayerAndPermissionsAreRespected() {
        CurrentUser importer = new CurrentUser(2, "zhangsan", "张三", 1, List.of("DEV"), Set.of("archive:import"));
        assertThrows(ExtractForbiddenException.class,
            () -> extract.submitSql(bytes(insert(Map.of("chinese_name", "甲"))), "a.sql", "public", importer));
        assertThrows(IllegalArgumentException.class,
            () -> extract.submitSql(bytes("x"), "a.csv", "private", importer));
        String batch = extract.submitSql(bytes(insert(Map.of("chinese_name", "甲", "college", "示例大学"))),
            "a.sql", "private", importer);
        extract.await(batch);
        String person = archives.findIrisByProperty("Person", S + "name", "甲", importer).get(0);
        assertEquals("甲", archives.privateValuesFor(person, 2).get(S + "name"));
        assertTrue(archives.publicValues(person).isEmpty());
    }

    @Test
    void manyRowsAreWrittenInFewCommits() {
        AtomicInteger commits = new AtomicInteger();
        archives.setChangeListener(commits::incrementAndGet);
        StringBuilder sql = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            sql.append(insert(Map.of("chinese_name", "人" + i, "passport", "P" + i, "college", "学校" + (i % 20))));
        }
        ExtractResult result = run(sql.toString());
        assertEquals(600, result.ingested());
        assertEquals(620, archives.subjectCount());
        assertTrue(commits.get() <= 6, "commits=" + commits.get());
    }

    private ExtractResult run(String sql) {
        String batch = extract.submitSql(bytes(sql), "people.sql", "public", USER);
        extract.await(batch);
        return extract.resultOf(batch);
    }

    private String only(String type, String property, String value) {
        List<String> matches = archives.findIrisByProperty(type, property, value, USER);
        assertEquals(1, matches.size(), value);
        return matches.get(0);
    }

    private static byte[] bytes(String sql) {
        return sql.getBytes(StandardCharsets.UTF_8);
    }

    static String insert(Map<String, String> row) {
        List<String> columns = new ArrayList<>();
        List<String> values = new ArrayList<>();
        row.forEach((column, value) -> {
            columns.add(column);
            values.add("'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'");
        });
        return "INSERT INTO tbl_basic_archive_person (" + String.join(", ", columns) + ") VALUES ("
            + String.join(", ", values) + ");\n";
    }
}
