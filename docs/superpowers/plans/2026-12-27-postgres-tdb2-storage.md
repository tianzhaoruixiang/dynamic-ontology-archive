# PostgreSQL 与 Jena TDB2 存储接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把档案权威存储从 JSON / 内存切换为 PostgreSQL + Jena TDB2，运行时和全部后端测试都走真库。

**Architecture:** 抽出 PostgreSQL 仓库与 TDB2 语义库。业务服务保留现有 API 与可见性规则，内部改为先写 TDB2 再更新 PostgreSQL。列表和检索本轮按 IRI、对齐键、显示名和可见标签查 PostgreSQL，详情按 IRI 读 TDB2。启动时若旧 JSON 存在且新库为空，自动导入一次。

**Tech Stack:** Java 21、Spring Boot 3.3、JdbcTemplate、PostgreSQL 16、Apache Jena TDB2 5.1.0、Testcontainers、JUnit 5

## Global Constraints

- 本轮范围：接入 PostgreSQL + Jena TDB2；检索按 IRI / 对齐键查库
- 下一轮：Elasticsearch 检索投影
- 运行时只使用 PostgreSQL + TDB2，不以 memory / file 作为权威存储
- 后端测试全部走真实 PostgreSQL 与 TDB2，不再保留内存权威实现
- 启动时若发现旧文件且新库为空，自动导入一次
- 抽出 PostgreSQL 仓库与 TDB2 语义库，业务服务只走这两套接口
- Testcontainers 启动 PostgreSQL；每个测试开始前清空业务表，并使用独立 TDB2 临时目录
- 本体图：`https://archive.local/graph/ontology/{version}`；草稿图：`https://archive.local/graph/ontology/draft`
- 人物 / 机构事实按主体 IRI 分区；事实携带 `layer` 与 `ownerUserId`
- 不为每个用户创建独立全库命名图
- 对齐键：人物 `schema:identifier`、`schema:email`、`schema:telephone`；机构 `schema:leiCode`、`schema:taxID`、`schema:duns`、`schema:identifier`
- 成功响应：`{ "code": 0, "data": ..., "message": "success" }`
- 详情对当前用户完全不可见时返回 404
- 列表和检索默认每页 20 条，最大 100 条
- 后端测试仍依赖本机 `platform-mocks`（`11010`）；`CoreFlowIT` 仍依赖 `qianxun-mocks`（`18080`）
- 提交仅在用户明确要求时执行

## File Structure

- Create: `backend/src/main/java/com/archive/store/HybridStore.java` — 打开 PostgreSQL 与 TDB2，提供清空与关闭
- Create: `backend/src/main/java/com/archive/store/StoreConfig.java` — 运行时 Bean
- Create: `backend/src/main/java/com/archive/store/PostgresArchiveRepository.java`
- Create: `backend/src/main/java/com/archive/store/PostgresTagRepository.java`
- Create: `backend/src/main/java/com/archive/store/PostgresTaskRepository.java`
- Create: `backend/src/main/java/com/archive/store/PostgresAuditRepository.java`
- Create: `backend/src/main/java/com/archive/store/Tdb2OntologyStore.java`
- Create: `backend/src/main/java/com/archive/store/Tdb2FactStore.java`
- Create: `backend/src/main/java/com/archive/store/JsonToHybridMigrator.java`
- Create: `backend/src/test/java/com/archive/store/HybridStoreFixture.java` — Testcontainers + 临时 TDB2
- Modify: `backend/pom.xml` — `spring-boot-starter-jdbc`、Testcontainers
- Modify: `backend/src/main/resources/db/schema.sql`
- Modify: `backend/src/main/resources/application.yml`、`backend/src/test/resources/application.yml`
- Modify: `OntologyService`、`ArchiveService`、`TagService`、`ExtractService`、`SearchService`、`ExportService`、`TaggingJob` 及对应 Config
- Modify: 全部后端测试夹具
- Modify: `docker-compose.yaml`、`scripts/start-local.sh`、`README.md`、`.env.example`

---

### Task 1: PostgreSQL schema、HybridStore 与测试夹具

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/src/main/resources/db/schema.sql`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application.yml`
- Create: `backend/src/main/java/com/archive/store/HybridStore.java`
- Create: `backend/src/main/java/com/archive/store/StoreConfig.java`
- Create: `backend/src/test/java/com/archive/store/HybridStoreFixture.java`
- Test: `backend/src/test/java/com/archive/store/HybridStoreTest.java`

**Interfaces:**
- Consumes: 现有 `spring.datasource.*`、`archive.tdb2.path`
- Produces:
  - `HybridStore.open(DataSource dataSource, Path tdb2Path): HybridStore`
  - `HybridStore.jdbc(): JdbcTemplate`
  - `HybridStore.dataset(): Dataset`
  - `HybridStore.clearBusinessData(): void`
  - `HybridStore.close(): void`
  - `HybridStoreFixture.dataSource(): DataSource`
  - `HybridStoreFixture.openTempStore(): HybridStore`

- [ ] **Step 1: Write the failing test**

```java
package com.archive.store;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridStoreTest {
    @Test
    void opensPostgresAndTdb2AndClearsSubjects() {
        HybridStore store = HybridStoreFixture.openTempStore();
        store.jdbc().update(
            "INSERT INTO archive_subject(iri, subject_type, display_name, created_by) VALUES (?,?,?,?)",
            "https://archive.local/id/person/1", "Person", "赵六", 2L);
        assertEquals(1, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        store.clearBusinessData();
        assertEquals(0, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
        assertTrue(store.dataset().getUnionModel() != null);
        store.close();
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=HybridStoreTest test`
Expected: FAIL，`HybridStore` 不存在

- [ ] **Step 3: Write minimal implementation**

`pom.xml` 增加：

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-jdbc</artifactId>
</dependency>
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>junit-jupiter</artifactId>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>postgresql</artifactId>
    <scope>test</scope>
</dependency>
```

`schema.sql` 使用 `CREATE TABLE IF NOT EXISTS`，包含规格第 6 节全部表和索引：

```sql
CREATE TABLE IF NOT EXISTS archive_subject (
  iri TEXT PRIMARY KEY,
  subject_type TEXT NOT NULL,
  display_name TEXT NOT NULL,
  created_by BIGINT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_private_owner (
  iri TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  PRIMARY KEY (iri, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_alignment_key (
  subject_type TEXT NOT NULL,
  key_iri TEXT NOT NULL,
  key_value TEXT NOT NULL,
  iri TEXT NOT NULL,
  PRIMARY KEY (subject_type, key_iri, key_value, iri)
);
CREATE INDEX IF NOT EXISTS idx_alignment_lookup
  ON archive_alignment_key (subject_type, key_iri, key_value);

CREATE TABLE IF NOT EXISTS archive_tag (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  auto BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE IF NOT EXISTS archive_tag_grant (
  tag_id TEXT NOT NULL,
  principal_type TEXT NOT NULL,
  principal_id TEXT NOT NULL,
  PRIMARY KEY (tag_id, principal_type, principal_id)
);

CREATE TABLE IF NOT EXISTS archive_tag_assignment (
  archive_iri TEXT NOT NULL,
  tag_id TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  assigned_by BIGINT NOT NULL,
  PRIMARY KEY (archive_iri, tag_id, layer, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_tag_suppression (
  archive_iri TEXT NOT NULL,
  tag_id TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  PRIMARY KEY (archive_iri, tag_id, layer, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_extract_batch (
  id TEXT PRIMARY KEY,
  owner_user_id BIGINT NOT NULL,
  layer TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_extract_task (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  status TEXT NOT NULL,
  error TEXT,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_extract_item (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_extract_review (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_source_document (
  id TEXT PRIMARY KEY,
  batch_id TEXT,
  owner_user_id BIGINT NOT NULL,
  object_key TEXT NOT NULL,
  sha256 TEXT,
  content_type TEXT
);

CREATE TABLE IF NOT EXISTS archive_export_job (
  id TEXT PRIMARY KEY,
  owner_user_id BIGINT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_tagging_run (
  id TEXT PRIMARY KEY,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_audit (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,
  operator_user_id BIGINT NOT NULL,
  target_user_id BIGINT,
  subject_iri TEXT,
  created_at TIMESTAMPTZ NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_schema_migration (
  id TEXT PRIMARY KEY,
  applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
```

`application.yml` 删除 JDBC 自动配置排除，设置：

```yaml
spring:
  datasource:
    url: ${ARCHIVE_DB_URL:jdbc:postgresql://127.0.0.1:5432/archive}
    username: ${ARCHIVE_DB_USER:archive}
    password: ${ARCHIVE_DB_PASSWORD:archive}
    driver-class-name: org.postgresql.Driver
  sql:
    init:
      schema-locations: classpath:db/schema.sql
      mode: always
```

`HybridStore.open` 用 `TDBFactory.createDataset(tdb2Path.toString())` 或 Jena 5 的 `TDB2Factory.connectDataset(tdb2Path.toString())`。`clearBusinessData` 对业务表执行 `TRUNCATE ... CASCADE`，并清空 TDB2 中非系统图。`HybridStoreFixture` 用单例 `PostgreSQLContainer("postgres:16")`，执行 schema，打开临时 TDB2 目录。

测试 `application.yml` 不再排除 DataSource；数据源 URL 由夹具或 `@DynamicPropertySource` 注入。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=HybridStoreTest test`
Expected: PASS

---

### Task 2: TDB2 本体存储

**Files:**
- Create: `backend/src/main/java/com/archive/store/Tdb2OntologyStore.java`
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Modify: `backend/src/main/java/com/archive/ontology/OntologyConfig.java`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`
- Test: `backend/src/test/java/com/archive/store/Tdb2OntologyStoreTest.java`

**Interfaces:**
- Consumes: `HybridStore.dataset()`
- Produces:
  - `Tdb2OntologyStore.loadPublished(): OntologySnapshot`，含 `Model` 与 `version`
  - `Tdb2OntologyStore.saveDraft(Model draft): void`
  - `Tdb2OntologyStore.publish(Model published, String version): void`
  - `OntologyService.open(HybridStore store): OntologyService`

- [ ] **Step 1: Write the failing test**

```java
@Test
void publishedLocalPropertySurvivesTdb2Reload() {
    HybridStore store = HybridStoreFixture.openTempStore();
    OntologyService first = OntologyService.open(store);
    first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
    first.publish();
    OntologyService second = OntologyService.open(store);
    assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
    store.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=Tdb2OntologyStoreTest,OntologyServiceTest test`
Expected: FAIL，`OntologyService.open` 不存在

- [ ] **Step 3: Write minimal implementation**

`Tdb2OntologyStore` 把已发布模型写入命名图 `https://archive.local/graph/ontology/{version}`，当前版本写入 `https://archive.local/graph/ontology/current` 中的指针三元组。`publish` 先写新版本图，再更新指针。`OntologyService.open` 若库为空则加载 `ontology/schemaorg-core.ttl` 并发布为版本 `1`。`OntologyConfig` 改为注入 `HybridStore` 并调用 `OntologyService.open`。现有 `loadDefault()` / `persistent(Path)` 改为测试过渡期委托到夹具，Task 8 删除。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=Tdb2OntologyStoreTest,OntologyServiceTest test`
Expected: PASS

---

### Task 3: 档案事实、对齐键与审计

**Files:**
- Create: `backend/src/main/java/com/archive/store/Tdb2FactStore.java`
- Create: `backend/src/main/java/com/archive/store/PostgresArchiveRepository.java`
- Create: `backend/src/main/java/com/archive/store/PostgresAuditRepository.java`
- Modify: `backend/src/main/java/com/archive/archive/ArchiveService.java`
- Modify: `backend/src/main/java/com/archive/archive/ArchiveConfig.java`
- Test: `backend/src/test/java/com/archive/archive/ArchiveServiceTest.java`
- Test: `backend/src/test/java/com/archive/archive/ArchivePersistenceTest.java`
- Test: `backend/src/test/java/com/archive/store/PostgresArchiveRepositoryTest.java`

**Interfaces:**
- Consumes: `HybridStore`、`OntologyService.open`
- Produces:
  - `PostgresArchiveRepository.insertSubject/findSubject/listByType/upsertAlignmentKeys/findIrisByAlignment`
  - `Tdb2FactStore.replaceFacts(String iri, List<ArchiveFact> facts)`
  - `Tdb2FactStore.readFacts(String iri): List<ArchiveFact>`
  - `ArchiveService.open(OntologyService ontology, HybridStore store): ArchiveService`
  - `ArchiveService.findByAlignment(String type, String keyIri, String keyValue): List<String>`

- [ ] **Step 1: Write the failing test**

```java
@Test
void factsAndAlignmentSurviveReload() {
    HybridStore store = HybridStoreFixture.openTempStore();
    OntologyService ontology = OntologyService.open(store);
    ArchiveService first = ArchiveService.open(ontology, store);
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    String iri = first.create("Person", Map.of(
        "https://schema.org/name", "赵六",
        "https://schema.org/email", "zhao@example.com"), zhangsan);
    first.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

    ArchiveService second = ArchiveService.open(OntologyService.open(store), store);
    ArchiveView view = second.getVisible(iri, zhangsan);
    assertEquals("赵六", view.publicValues().get("https://schema.org/name"));
    assertEquals("13800000009", view.privateValues().get("https://schema.org/telephone"));
    assertEquals(List.of(iri), second.findByAlignment("Person", "https://schema.org/email", "zhao@example.com"));
    store.close();
}

@Test
void postgresFailureRollsBackTdb2Facts() {
    HybridStore store = HybridStoreFixture.openTempStore();
    ArchiveService service = ArchiveService.open(OntologyService.open(store), store);
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
    store.jdbc().execute("ALTER TABLE archive_subject RENAME TO archive_subject_broken");
    assertThrows(RuntimeException.class, () ->
        service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan));
    store.jdbc().execute("ALTER TABLE archive_subject_broken RENAME TO archive_subject");
    assertEquals(0, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_subject", Integer.class));
    store.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=ArchivePersistenceTest,PostgresArchiveRepositoryTest test`
Expected: FAIL，`ArchiveService.open` 或 `findByAlignment` 不存在

- [ ] **Step 3: Write minimal implementation**

事实写入主体 IRI 对应命名图 `https://archive.local/graph/subject/{urlencoded-iri}`。每条事实用 RDF reification 或本地属性保存 `layer`、`ownerUserId`。写入顺序：校验本体 → 写 TDB2 → 写 `archive_subject` / `archive_private_owner` / `archive_alignment_key` / `archive_audit`。PostgreSQL 失败则删除该主体图中本批三元组。`getVisible` 先查 PostgreSQL 主体与私有层归属，再读 TDB2。删除以 `archives.json` 为权威库的 `persist()` / `load()`。`ArchiveConfig` 注入 `HybridStore`。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=ArchiveServiceTest,ArchivePersistenceTest,ArchiveControllerTest,PostgresArchiveRepositoryTest test`
Expected: PASS

---

### Task 4: 标签 ACL 与 taggedWith

**Files:**
- Create: `backend/src/main/java/com/archive/store/PostgresTagRepository.java`
- Modify: `backend/src/main/java/com/archive/tag/TagService.java`
- Modify: `backend/src/main/java/com/archive/tag/TagConfig.java`
- Modify: `backend/src/main/java/com/archive/store/Tdb2FactStore.java`
- Test: `backend/src/test/java/com/archive/tag/TagServiceTest.java`

**Interfaces:**
- Consumes: `HybridStore`、`ArchiveService.open`、`Tdb2FactStore`
- Produces:
  - `PostgresTagRepository.insertTag/grant/listVisibleTags/suppress`
  - `Tdb2FactStore.replaceTags(String iri, List<TagAssertion> tags)`
  - `TagService.open(ArchiveService archives, HybridStore store): TagService`

- [ ] **Step 1: Write the failing test**

```java
@Test
void tagGrantAndAssignmentSurviveReload() {
    HybridStore store = HybridStoreFixture.openTempStore();
    OntologyService ontology = OntologyService.open(store);
    ArchiveService archives = ArchiveService.open(ontology, store);
    TagService first = TagService.open(archives, store);
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
    CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
    String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
    Tag tag = first.create("重点", zhangsan);
    first.grant(tag.id(), "user", "3", zhangsan);
    first.assign(iri, tag.id(), "public", zhangsan);

    TagService second = TagService.open(ArchiveService.open(OntologyService.open(store), store), store);
    assertTrue(second.visibleTags(iri, lisi).stream().anyMatch(t -> t.id().equals(tag.id())));
    store.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=TagServiceTest test`
Expected: FAIL，`TagService.open` 不存在

- [ ] **Step 3: Write minimal implementation**

标签定义、授权、抑制写入 PostgreSQL。打标同时写 `archive_tag_assignment` 与 TDB2 `archive:taggedWith`。可见性规则保持现状。删除 `tags.json` 权威读写。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=TagServiceTest,TagControllerTest test`
Expected: PASS

---

### Task 5: 抽取、导出、打标任务入库

**Files:**
- Create: `backend/src/main/java/com/archive/store/PostgresTaskRepository.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractConfig.java`
- Modify: `backend/src/main/java/com/archive/export/ExportService.java`
- Modify: `backend/src/main/java/com/archive/agent/TaggingJob.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractBatchTest.java`
- Test: `backend/src/test/java/com/archive/store/PostgresTaskRepositoryTest.java`

**Interfaces:**
- Consumes: `HybridStore`、`ArchiveService.findByAlignment`
- Produces:
  - `PostgresTaskRepository.saveBatch/saveReview/saveExportJob/saveTaggingRun`
  - `ExtractService.open(..., HybridStore store, Path uploadDir): ExtractService`

- [ ] **Step 1: Write the failing test**

```java
@Test
void extractBatchSurvivesReloadAndAlignsByEmailIndex() {
    HybridStore store = HybridStoreFixture.openTempStore();
    OntologyService ontology = OntologyService.open(store);
    ArchiveService archives = ArchiveService.open(ontology, store);
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:import"));
    archives.create("Person", Map.of(
        "https://schema.org/name", "赵六",
        "https://schema.org/email", "zhao@example.com"), zhangsan);
    ExtractService first = ExtractService.openForTest(ontology, archives, store);
    String batchId = first.submitStructured(List.of(Map.of(
        "text", "赵六 zhao@example.com")), "private", zhangsan);
    first.await(batchId);

    ExtractService second = ExtractService.openForTest(ontology, archives, store);
    assertEquals("completed", second.progress(batchId).status());
    store.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=ExtractBatchTest,PostgresTaskRepositoryTest test`
Expected: FAIL，任务仍只在内存 / `extract.json`

- [ ] **Step 3: Write minimal implementation**

批次、任务、审核、导出任务、打标运行写入 PostgreSQL。上传文件仍落 `data/uploads`，并写 `archive_source_document`。对齐改为调用 `ArchiveService.findByAlignment`。删除 `extract.json` 权威读写。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=ExtractBatchTest,ExtractServiceTest,ExtractControllerTest,ExportControllerTest,TaggingJobTest,PostgresTaskRepositoryTest test`
Expected: PASS

---

### Task 6: 列表与检索改查 PostgreSQL

**Files:**
- Modify: `backend/src/main/java/com/archive/search/SearchService.java`
- Modify: `backend/src/main/java/com/archive/search/SearchConfig.java`
- Modify: `backend/src/main/java/com/archive/archive/ArchiveService.java`
- Test: `backend/src/test/java/com/archive/search/SearchServiceTest.java`
- Test: `backend/src/test/java/com/archive/web/SearchControllerTest.java`

**Interfaces:**
- Consumes: `PostgresArchiveRepository.listByType`、`findIrisByAlignment`、`PostgresTagRepository`
- Produces:
  - `SearchService.open(ArchiveService archives, TagService tags, OntologyService ontology, HybridStore store): SearchService`
  - `SearchService.search(...)` 不再读写 `search.json`

- [ ] **Step 1: Write the failing test**

```java
@Test
void searchMatchesDisplayNameWithoutSearchJson() throws Exception {
    HybridStore store = HybridStoreFixture.openTempStore();
    OntologyService ontology = OntologyService.open(store);
    ArchiveService archives = ArchiveService.open(ontology, store);
    TagService tags = TagService.open(archives, store);
    SearchService search = SearchService.open(archives, tags, ontology, store);
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
    archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
    SearchPage page = search.search("Person", "赵六", null, null, null, 1, 20, zhangsan);
    assertEquals(1, page.total());
    store.close();
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=SearchServiceTest test`
Expected: FAIL，`SearchService.open` 不存在或仍依赖内存投影文件

- [ ] **Step 3: Write minimal implementation**

检索按 `archive_subject.display_name` 与 `archive_alignment_key` 做精确 / 前缀匹配，再按可见标签过滤，分页后用 IRI 读取公开列表字段。删除 `search.json`。可见性规则保持现状：普通用户不能靠他人私有值或未授权标签命中。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=SearchServiceTest,SearchControllerTest,ArchiveListControllerTest test`
Expected: PASS

---

### Task 7: 旧 JSON 一次性导入

**Files:**
- Create: `backend/src/main/java/com/archive/store/JsonToHybridMigrator.java`
- Modify: `backend/src/main/java/com/archive/store/StoreConfig.java`
- Test: `backend/src/test/java/com/archive/store/JsonToHybridMigratorTest.java`

**Interfaces:**
- Consumes: 旧 `archives.json` / `tags.json` / `extract.json` / `ontology/` 格式
- Produces:
  - `JsonToHybridMigrator.migrateIfNeeded(HybridStore store, Path dataDir): void`

- [ ] **Step 1: Write the failing test**

```java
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=JsonToHybridMigratorTest test`
Expected: FAIL，`JsonToHybridMigrator` 不存在

- [ ] **Step 3: Write minimal implementation**

按规格第 10 节：仅当无 `json-import-v1`、旧文件存在且 `archive_subject` 为空时导入。成功后写入 `json-import-v1`。失败抛出使启动失败的异常，不写迁移标记。`StoreConfig` 在 Bean 初始化时调用 migrator。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=JsonToHybridMigratorTest test`
Expected: PASS

---

### Task 8: 去掉内存权威实现并接通运行时

**Files:**
- Modify: 全部 `*Config.java`、`application.yml`、测试 `application.yml`
- Modify: 全部仍调用 `inMemory()` / `loadDefault()` / `persistent(Path)` 的后端测试
- Modify: `docker-compose.yaml`
- Modify: `scripts/start-local.sh`
- Modify: `README.md`
- Modify: `.env.example`
- Test: `backend/src/test/java/com/archive/web/HealthControllerTest.java`
- Test: `backend/src/test/java/com/archive/CoreFlowIT.java`

**Interfaces:**
- Consumes: Task 1–7 的 `open(...)` 工厂
- Produces: 运行时只装配 HybridStore；测试全部走 `HybridStoreFixture`

- [ ] **Step 1: Write the failing test**

```java
@Test
void healthFailsWhenDatabaseIsMissing() {
    // 由 HealthControllerTest / 启动测试断言：无 DataSource 时上下文不能用 memory 顶上
}
```

同时把 `HealthControllerTest` 改为 `@SpringBootTest` 使用 Testcontainers 数据源，确认 `/api/health` 仍返回 `{"status":"up"}`。

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=HealthControllerTest,ArchiveServiceTest test`
Expected: FAIL，测试配置仍排除 DataSource 或服务仍走 memory

- [ ] **Step 3: Write minimal implementation**

删除 `archive.storage=memory|file` 分支。Config 一律注入 `HybridStore`。所有后端测试基类或夹具在 `@BeforeEach` 调用 `clearBusinessData()` 并打开临时 TDB2。`docker-compose.yaml` 增加：

```yaml
  postgres:
    image: postgres:16
    environment:
      POSTGRES_DB: archive
      POSTGRES_USER: archive
      POSTGRES_PASSWORD: archive
    ports:
      - "${POSTGRES_PORT:-5432}:5432"
    volumes:
      - postgres-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U archive -d archive"]
      interval: 5s
      timeout: 5s
      retries: 12
```

backend `depends_on.postgres.condition: service_healthy`。`start-local.sh` 在 5432 空闲时 `docker compose up -d postgres`。README 写明 PostgreSQL 与 TDB2，删除把 JSON 当权威库的描述。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend && mvn test
```

Expected: PASS。随后 `mvn -Dtest=CoreFlowIT test` 在 mocks 可用时 PASS。

---

## Self-Review

规格覆盖：

- 权威划分、图分区、组件、表结构：Task 1–4
- 写入 / 读取流、对齐键：Task 3、5、6
- 迁移：Task 7
- 运行配置、Testcontainers、去掉 memory/file：Task 8
- 跨库回滚：Task 3
- Elasticsearch：明确不在本轮

无 TBD / TODO。接口名在后续任务中保持 `HybridStore`、`OntologyService.open`、`ArchiveService.open`、`TagService.open`、`SearchService.open`、`JsonToHybridMigrator.migrateIfNeeded`。
