# 档案全文检索 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让 `/api/search` 的关键词能按子串命中档案全部文本，并用现有 PostgreSQL 的 `pg_trgm` 做索引。

**Architecture:** Fuseki 继续保存事实。每次档案检索刷新时，把可检索文本写入 PostgreSQL `archive_search_chunk`。`q` 非空时先按可见性从投影表取候选 IRI，再做现有标签、关联、属性筛选和人物分面。内存/文件模式没有 PostgreSQL，改用同一套文本抽取做内存子串匹配。

**Tech Stack:** Java 21、Spring Boot 3.3.5、JdbcTemplate、PostgreSQL 16、`pg_trgm`、JUnit 5。

**Spec:** `docs/superpowers/specs/2026-12-28-archive-fulltext-search-design.md`

## Global Constraints

- 检索范围是档案全部文本，不只 `searchable` 属性。
- 匹配方式是子串包含，不区分大小写。
- 只用现有 PostgreSQL，启用 `pg_trgm`；不引入新数据库，不装 `zhparser` / `pg_jieba`。
- `/api/search` 的参数、分页、标签、筛选、分面保持现状。
- `filters` 仍只允许 `searchable=true` 的属性。
- 导入材料、源文件正文、标签名、关系、通联这次不纳入关键词检索。
- 关键词匹配不再读取 `searchable`。列表结果仍只返回公开值和可见显示名。
- 人物分面继续只看公开层。
- 普通用户可搜公开文本和自己的私有文本；管理员可搜全部私有文本。
- **不要执行 `git commit`。** 用户要求只在明确要求时提交。工作区已有其他未提交改动，不要还原、暂存或清理它们。每个任务以检查点结束，只跑测试和看 diff。
- 后端命令在 `backend/` 下运行。先设置：

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
```

## 文件结构

| 文件 | 职责 |
|---|---|
| 改 `backend/src/main/resources/db/schema.sql` | `pg_trgm`、投影表、GIN 索引 |
| 改 `backend/src/main/java/com/archive/store/HybridStore.java` | 清理投影表 |
| 新建 `backend/src/main/java/com/archive/search/SearchTextExtractor.java` | 事实转检索文本 |
| 新建 `backend/src/main/java/com/archive/store/PostgresSearchRepository.java` | 投影读写与候选 IRI 查询 |
| 改 `backend/src/main/java/com/archive/search/SearchService.java` | 刷新投影；`q` 走候选 IRI；关键词不再看 `searchable` |
| 改 `backend/src/main/java/com/archive/search/SearchConfig.java` | 标签变更只刷新标签 |
| 改 `backend/src/test/java/com/archive/store/HybridServices.java` | 测试装配与运行时一致 |
| 新建测试 `SearchTextExtractorTest`、`PostgresSearchRepositoryTest` | 抽取和 SQL |
| 改 `SearchServiceTest`、`SearchHybridPersistenceTest` | 全文命中、权限、重启 |

`SearchController` 不改。前端不改。

---

### Task 1: 建立投影表和 pg_trgm

**Files:**
- Modify: `backend/src/main/resources/db/schema.sql`
- Modify: `backend/src/main/java/com/archive/store/HybridStore.java`
- Test: `backend/src/test/java/com/archive/store/HybridStoreTest.java`

**Interfaces:**
- Produces: 打开 `HybridStore` 后存在扩展 `pg_trgm`、表 `archive_search_chunk`、索引 `idx_search_chunk_text_trgm`。`clearBusinessData()` 会清空该表。

- [ ] **Step 1: 写失败测试**

在 `HybridStoreTest` 增加：

```java
    @Test
    void searchProjectionSchemaIsReadyAndClearedWithBusinessData() {
        HybridStore store = HybridStoreFixture.openTempStore();
        Integer extension = store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM pg_extension WHERE extname = 'pg_trgm'", Integer.class);
        Integer table = store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'archive_search_chunk'",
            Integer.class);
        Integer index = store.jdbc().queryForObject(
            "SELECT COUNT(*) FROM pg_indexes WHERE indexname = 'idx_search_chunk_text_trgm'",
            Integer.class);
        assertEquals(1, extension);
        assertEquals(1, table);
        assertEquals(1, index);

        store.jdbc().update(
            """
            INSERT INTO archive_search_chunk(iri, subject_type, property_iri, layer, owner_user_id, text)
            VALUES ('https://archive.local/id/person/a', 'Person', 'https://schema.org/name', 'public', NULL, 'zhao')
            """);
        store.clearBusinessData();
        assertEquals(0, store.jdbc().queryForObject("SELECT COUNT(*) FROM archive_search_chunk", Integer.class));
        store.close();
    }
```

如果 `HybridStoreTest` 还没有 `assertEquals` 导入，补上 `import static org.junit.jupiter.api.Assertions.assertEquals;`。

- [ ] **Step 2: 跑测试，确认失败**

Run:

```bash
mvn -q -Dtest=HybridStoreTest#searchProjectionSchemaIsReadyAndClearedWithBusinessData test
```

Expected: FAIL。扩展、表或索引计数不是 1，或插入失败。

- [ ] **Step 3: 写 schema 和清理表**

在 `schema.sql` 末尾追加：

```sql
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE IF NOT EXISTS archive_search_chunk (
  id BIGSERIAL PRIMARY KEY,
  iri TEXT NOT NULL,
  subject_type TEXT NOT NULL,
  property_iri TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  text TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_search_chunk_iri
  ON archive_search_chunk (iri);

CREATE INDEX IF NOT EXISTS idx_search_chunk_text_trgm
  ON archive_search_chunk USING GIN (text gin_trgm_ops);
```

在 `HybridStore.BUSINESS_TABLES` 中、`archive_subject` 之前加入 `"archive_search_chunk"`。`TRUNCATE ... CASCADE` 要求被引用表先列出并无妨，这张表没有外键。

- [ ] **Step 4: 再跑测试，确认通过**

Run:

```bash
mvn -q -Dtest=HybridStoreTest#searchProjectionSchemaIsReadyAndClearedWithBusinessData test
```

Expected: PASS

- [ ] **Step 5: 检查点**

确认只改了 schema、`HybridStore` 和对应测试。不要 commit。

---

### Task 2: 抽出档案检索文本

**Files:**
- Create: `backend/src/main/java/com/archive/search/SearchTextExtractor.java`
- Test: `backend/src/test/java/com/archive/search/SearchTextExtractorTest.java`

**Interfaces:**
- Consumes: `ArchiveService.IndexedArchive`、`ArchiveService.IndexedFact`、`UiSchema`、`UiProperty`
- Produces:
  - `public record SearchChunk(String iri, String subjectType, String propertyIri, String layer, Long ownerUserId, String text)`
  - `public static List<SearchChunk> chunks(ArchiveService.IndexedArchive archive, UiSchema schema)`
  - `public static List<String> texts(ArchiveService.IndexedFact fact, UiProperty property)`
  - `public static String normalize(String value)`：`trim` 后 `toLowerCase(Locale.ROOT)`，空值返回 `""`

- [ ] **Step 1: 写失败测试**

创建 `SearchTextExtractorTest`：

```java
package com.archive.search;

import com.archive.archive.ArchiveService;
import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchTextExtractorTest {
    @Test
    void extractsAddressAndRecordFieldsAndSkipsUrls() {
        UiProperty address = property("https://schema.org/address", "string", false);
        UiProperty image = property("https://schema.org/image", "url", false);
        UiProperty worksFor = property("https://schema.org/worksFor", "object", false);
        UiProperty education = new UiProperty(
            "https://archive.local/ontology/archive#educationExperience",
            "educationExperience", "教育经历", "", "record", true, false, false,
            "履历信息", 70, true, false, false,
            List.of(
                new RecordField("school", "学校", "string", true, 1),
                new RecordField("major", "专业", "string", false, 2),
                new RecordField("fileUrl", "附件", "file", false, 3)
            ));
        UiSchema schema = new UiSchema("Person", "1", List.of(address, image, worksFor, education));
        ArchiveService.IndexedArchive archive = new ArchiveService.IndexedArchive(
            "https://archive.local/id/person/1",
            "Person",
            2L,
            List.of(
                new ArchiveService.IndexedFact("https://schema.org/address", "文一西路", "public", null),
                new ArchiveService.IndexedFact("https://schema.org/image", "/api/avatars/abc", "public", null),
                new ArchiveService.IndexedFact(
                    "https://schema.org/worksFor", "https://archive.local/id/org/1", "public", null),
                new ArchiveService.IndexedFact(
                    "https://archive.local/ontology/archive#educationExperience",
                    Map.of("school", "甲大学", "major", "数学", "fileUrl", "/api/attachments/11111111-1111-1111-1111-111111111111"),
                    "private",
                    2L)
            ));

        List<SearchTextExtractor.SearchChunk> chunks = SearchTextExtractor.chunks(archive, schema);
        List<String> texts = chunks.stream().map(SearchTextExtractor.SearchChunk::text).toList();
        assertTrue(texts.contains("文一西路"));
        assertTrue(texts.contains("甲大学 数学"));
        assertFalse(texts.stream().anyMatch(text -> text.contains("avatar") || text.contains("archive.local/id/org")));
        assertEquals("private", chunks.stream()
            .filter(chunk -> chunk.text().contains("甲大学"))
            .findFirst()
            .orElseThrow()
            .layer());
        assertEquals(2L, chunks.stream()
            .filter(chunk -> chunk.text().contains("甲大学"))
            .findFirst()
            .orElseThrow()
            .ownerUserId());
    }

    @Test
    void unknownScalarFactIsIndexedAndBlankIsDropped() {
        UiSchema schema = new UiSchema("Person", "1", List.of());
        ArchiveService.IndexedArchive archive = new ArchiveService.IndexedArchive(
            "https://archive.local/id/person/1",
            "Person",
            2L,
            List.of(
                new ArchiveService.IndexedFact("https://example.org/note", "  Secret Note ", "public", null),
                new ArchiveService.IndexedFact("https://example.org/empty", "  ", "public", null)
            ));
        List<String> texts = SearchTextExtractor.chunks(archive, schema).stream()
            .map(SearchTextExtractor.SearchChunk::text)
            .toList();
        assertEquals(List.of("secret note"), texts);
    }

    private static UiProperty property(String iri, String valueType, boolean searchable) {
        return new UiProperty(iri, iri, iri, "", valueType, false, false, false,
            "", 1, true, false, searchable, List.of());
    }
}
```

如果当前 `UiSchema` 构造器参数不同，按现有 record 签名改测试，不要改生产构造器。

- [ ] **Step 2: 跑测试，确认失败**

Run:

```bash
mvn -q -Dtest=SearchTextExtractorTest test
```

Expected: FAIL，`SearchTextExtractor` 不存在。

- [ ] **Step 3: 实现抽取器**

创建 `SearchTextExtractor.java`：

```java
package com.archive.search;

import com.archive.archive.ArchiveService;
import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SearchTextExtractor {
    private SearchTextExtractor() {
    }

    public record SearchChunk(
            String iri,
            String subjectType,
            String propertyIri,
            String layer,
            Long ownerUserId,
            String text) {
    }

    public static List<SearchChunk> chunks(ArchiveService.IndexedArchive archive, UiSchema schema) {
        Map<String, UiProperty> properties = new LinkedHashMap<>();
        if (schema != null) {
            for (UiProperty property : schema.properties()) {
                properties.put(property.iri(), property);
            }
        }
        List<SearchChunk> chunks = new ArrayList<>();
        for (ArchiveService.IndexedFact fact : archive.facts()) {
            for (String text : texts(fact, properties.get(fact.propertyIri()))) {
                chunks.add(new SearchChunk(
                    archive.iri(),
                    archive.type(),
                    fact.propertyIri(),
                    fact.layer(),
                    fact.ownerUserId(),
                    text));
            }
        }
        return List.copyOf(chunks);
    }

    public static List<String> texts(ArchiveService.IndexedFact fact, UiProperty property) {
        List<String> texts = new ArrayList<>();
        for (Object value : valuesOf(fact.value())) {
            String text = textOf(value, property);
            if (!text.isEmpty()) {
                texts.add(text);
            }
        }
        return texts;
    }

    public static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static List<Object> valuesOf(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection<?> collection) {
            return new ArrayList<>(collection);
        }
        return List.of(value);
    }

    private static String textOf(Object value, UiProperty property) {
        if (value == null) {
            return "";
        }
        String valueType = property == null ? inferType(value) : property.valueType();
        if ("url".equals(valueType) || "file".equals(valueType) || "object".equals(valueType)) {
            return "";
        }
        if (value instanceof Map<?, ?> record) {
            return recordText(record, property);
        }
        String raw = String.valueOf(value).trim();
        if (skipRaw(raw)) {
            return "";
        }
        return normalize(raw);
    }

    private static String recordText(Map<?, ?> record, UiProperty property) {
        List<String> parts = new ArrayList<>();
        if (property != null && property.recordFields() != null && !property.recordFields().isEmpty()) {
            for (RecordField field : property.recordFields()) {
                if (!indexableField(field.valueType())) {
                    continue;
                }
                Object fieldValue = record.get(field.name());
                String text = fieldValue == null ? "" : String.valueOf(fieldValue).trim();
                if (!text.isEmpty() && !skipRaw(text)) {
                    parts.add(normalize(text));
                }
            }
        } else {
            for (Object fieldValue : record.values()) {
                if (fieldValue instanceof Map<?, ?> || fieldValue instanceof Collection<?>) {
                    continue;
                }
                String text = fieldValue == null ? "" : String.valueOf(fieldValue).trim();
                if (!text.isEmpty() && !skipRaw(text)) {
                    parts.add(normalize(text));
                }
            }
        }
        return String.join(" ", parts);
    }

    private static boolean indexableField(String valueType) {
        return "string".equals(valueType)
            || "number".equals(valueType)
            || "date".equals(valueType)
            || "datetime".equals(valueType)
            || "boolean".equals(valueType);
    }

    private static String inferType(Object value) {
        if (value instanceof Map<?, ?>) {
            return "record";
        }
        return "string";
    }

    private static boolean skipRaw(String raw) {
        return raw.startsWith("/api/attachments/")
            || raw.startsWith("/api/avatars/")
            || raw.startsWith("https://archive.local/id/")
            || raw.startsWith("http://")
            || raw.startsWith("https://");
    }
}
```

注意：`https://schema.org/...` 属性 IRI 不会作为事实值出现。事实值若是普通文本里带网站，按规格跳过 `http://` 和 `https://` 前缀。

- [ ] **Step 4: 跑测试，确认通过**

Run:

```bash
mvn -q -Dtest=SearchTextExtractorTest test
```

Expected: PASS

- [ ] **Step 5: 检查点**

不要 commit。

---

### Task 3: 投影仓储

**Files:**
- Create: `backend/src/main/java/com/archive/store/PostgresSearchRepository.java`
- Test: `backend/src/test/java/com/archive/store/PostgresSearchRepositoryTest.java`

**Interfaces:**
- Consumes: `JdbcTemplate`，`SearchTextExtractor.SearchChunk`
- Produces:
  - `public PostgresSearchRepository(JdbcTemplate jdbc)`
  - `public void replaceAll(List<SearchTextExtractor.SearchChunk> chunks)`
  - `public List<String> findIris(String subjectType, String needle, boolean admin, long userId)`
  - `public static String escapeLike(String needle)`：依次把 `\`、`%`、`_` 变成 `\\`、`\%`、`\_`

- [ ] **Step 1: 写失败测试**

```java
package com.archive.store;

import com.archive.search.SearchTextExtractor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostgresSearchRepositoryTest {
    @Test
    void findsVisibleSubstringAndTreatsWildcardsLiterally() {
        HybridStore store = HybridStoreFixture.openTempStore();
        PostgresSearchRepository repository = new PostgresSearchRepository(store.jdbc());
        repository.replaceAll(List.of(
            chunk("p1", "public", null, "文一西路"),
            chunk("p1", "private", 2L, "秘密备注"),
            chunk("p2", "public", null, "100%完成")
        ));

        assertEquals(List.of("p1"), repository.findIris("Person", "西路", false, 3L));
        assertTrue(repository.findIris("Person", "秘密", false, 3L).isEmpty());
        assertEquals(List.of("p1"), repository.findIris("Person", "秘密", false, 2L));
        assertEquals(List.of("p1"), repository.findIris("Person", "秘密", true, 1L));
        assertEquals(List.of("p2"), repository.findIris("Person", "0%完", false, 3L));
        assertTrue(repository.findIris("Person", "0_完", false, 3L).isEmpty());
        store.close();
    }

    private static SearchTextExtractor.SearchChunk chunk(
            String iri, String layer, Long owner, String text) {
        return new SearchTextExtractor.SearchChunk(
            iri, "Person", "https://schema.org/address", layer, owner, text);
    }
}
```

- [ ] **Step 2: 跑测试，确认失败**

Run:

```bash
mvn -q -Dtest=PostgresSearchRepositoryTest test
```

Expected: FAIL，类不存在。

- [ ] **Step 3: 实现仓储**

```java
package com.archive.store;

import com.archive.search.SearchTextExtractor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

public class PostgresSearchRepository {
    private final JdbcTemplate jdbc;

    public PostgresSearchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void replaceAll(List<SearchTextExtractor.SearchChunk> chunks) {
        jdbc.update("DELETE FROM archive_search_chunk");
        if (chunks == null || chunks.isEmpty()) {
            return;
        }
        for (SearchTextExtractor.SearchChunk chunk : chunks) {
            jdbc.update(
                """
                INSERT INTO archive_search_chunk(iri, subject_type, property_iri, layer, owner_user_id, text)
                VALUES (?,?,?,?,?,?)
                """,
                chunk.iri(),
                chunk.subjectType(),
                chunk.propertyIri(),
                chunk.layer(),
                chunk.ownerUserId(),
                chunk.text());
        }
    }

    public List<String> findIris(String subjectType, String needle, boolean admin, long userId) {
        String pattern = "%" + escapeLike(needle) + "%";
        return jdbc.query(
            """
            SELECT DISTINCT iri
            FROM archive_search_chunk
            WHERE subject_type = ?
              AND text LIKE ? ESCAPE '\\'
              AND (
                layer = 'public'
                OR (layer = 'private' AND (? = TRUE OR owner_user_id = ?))
              )
            ORDER BY iri
            """,
            (rs, rowNum) -> rs.getString("iri"),
            subjectType,
            pattern,
            admin,
            userId);
    }

    public static String escapeLike(String needle) {
        if (needle == null || needle.isEmpty()) {
            return "";
        }
        return needle.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
```

- [ ] **Step 4: 跑测试，确认通过**

Run:

```bash
mvn -q -Dtest=PostgresSearchRepositoryTest test
```

Expected: PASS

- [ ] **Step 5: 检查点**

不要 commit。

---

### Task 4: 检索改走投影，关键词覆盖全部文本

**Files:**
- Modify: `backend/src/main/java/com/archive/search/SearchService.java`
- Test: `backend/src/test/java/com/archive/search/SearchServiceTest.java`

**Interfaces:**
- Consumes: `SearchTextExtractor.chunks`、`PostgresSearchRepository.findIris`、`PostgresSearchRepository.replaceAll`
- Produces: `SearchService.open(...)` 在混合存储下持有 `PostgresSearchRepository`。`refreshAll()` 重写投影。`q` 非空时候选 IRI 来自 `findIris`。`matchesQuery` 使用抽取文本，不再过滤 `searchable`。

- [ ] **Step 1: 写失败测试**

加到 `SearchServiceTest`：

```java
    @Test
    void keywordFindsNonSearchableAddressAndEducationSchool() {
        ArchiveService archives = hybrid.archives;
        String addressIri = archives.create("Person", Map.of("https://schema.org/name", "地址人物"), zhangsan);
        archives.putPublic(addressIri, Map.of("https://schema.org/address", "文一西路 969 号"), zhangsan);
        String educationIri = archives.create("Person", Map.of("https://schema.org/name", "学历人物"), zhangsan);
        archives.putPublic(
            educationIri,
            Map.of(
                "https://archive.local/ontology/archive#educationExperience",
                Map.of("school", "甲大学", "major", "数学")
            ),
            zhangsan);

        SearchPage byAddress = hybrid.search.search("Person", "文一西路", null, 1, 20, zhangsan);
        assertEquals(1, byAddress.total());
        assertEquals(addressIri, byAddress.items().get(0).iri());

        SearchPage bySchool = hybrid.search.search("Person", "甲大学", null, 1, 20, lisiUser);
        assertEquals(1, bySchool.total());
        assertEquals(educationIri, bySchool.items().get(0).iri());
    }

    @Test
    void privateRemarkIsHiddenFromOthersAndLiteralPercentDoesNotMatchEverything() {
        ArchiveService archives = hybrid.archives;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "备注人物"), zhangsan);
        archives.putPrivate(iri, Map.of("https://archive.local/ontology/archive#remark", "内部代号 100%完成"), zhangsan);
        archives.create("Person", Map.of("https://schema.org/name", "路人"), zhangsan);

        assertEquals(0, hybrid.search.search("Person", "内部代号", null, 1, 20, lisiUser).total());
        assertEquals(1, hybrid.search.search("Person", "内部代号", null, 1, 20, zhangsan).total());
        assertEquals(1, hybrid.search.search("Person", "内部代号", null, 1, 20, admin).total());
        assertEquals(1, hybrid.search.search("Person", "100%", null, 1, 20, zhangsan).total());
        assertEquals(0, hybrid.search.search("Person", "100_", null, 1, 20, zhangsan).total());
    }
```

`remark` 在 `person-dossier.ttl` 里是 `searchable true`。第二条测试仍能锁住私有可见性和 `%` 字面匹配。地址和教育经历覆盖非 searchable 文本。

- [ ] **Step 2: 跑测试，确认失败**

Run:

```bash
mvn -q -Dtest=SearchServiceTest#keywordFindsNonSearchableAddressAndEducationSchool,SearchServiceTest#privateRemarkIsHiddenFromOthersAndLiteralPercentDoesNotMatchEverything test
```

Expected: FAIL。地址或学校名当前搜不到；`100_` 可能误伤。

- [ ] **Step 3: 改 SearchService**

1. 增加字段：

```java
    private PostgresSearchRepository searchRepository;
```

补 import：`com.archive.store.PostgresSearchRepository`。

2. `open(...)` 在设置 `archiveRepository` 后增加：

```java
        service.searchRepository = new PostgresSearchRepository(store.jdbc());
```

3. `refreshAll()` 在写入内存文档之后、`persist()` 之前重建投影：

```java
            synchronized (this) {
                documents.clear();
                documents.putAll(next);
                rebuildSearchProjection(archives);
                persist();
            }
```

新增方法：

```java
    private void rebuildSearchProjection(List<ArchiveService.IndexedArchive> archives) {
        if (searchRepository == null) {
            return;
        }
        List<SearchTextExtractor.SearchChunk> chunks = new ArrayList<>();
        for (ArchiveService.IndexedArchive archive : archives) {
            chunks.addAll(SearchTextExtractor.chunks(archive, ontologyService.uiSchema(archive.type())));
        }
        searchRepository.replaceAll(chunks);
    }
```

投影失败让异常抛出，不要吞掉。

4. 在完整 `search(...)` 里，删掉用 `findIrisByDisplayNamePrefix` / `findIrisByAlignmentPrefix` 生成 `postgresIris` 的逻辑。改成：

```java
            java.util.Set<String> keywordHits = null;
            if (!needle.isEmpty() && searchRepository != null) {
                keywordHits = new java.util.LinkedHashSet<>(
                    searchRepository.findIris(normalizedType, needle, user.isAdmin(), user.userId()));
            }
            for (SearchDocument document : documents.values()) {
                if (!normalizedType.equals(document.type())) {
                    continue;
                }
                if (keywordHits != null && !keywordHits.contains(document.iri())) {
                    continue;
                }
                if (!isVisible(document, user)) {
                    continue;
                }
                if (keywordHits == null && !matchesQuery(document, needle, searchable, user)) {
                    continue;
                }
                ...
```

混合存储下 `q` 非空时以投影候选为准，不再用显示名预过滤。内存模式 `searchRepository == null`，继续走 `matchesQuery`。

5. 把 `matchesQuery` 改成实例方法，关键词匹配全部可检索文本。`searchable` 参数可留着，调用点不用改过滤签名以外的筛选逻辑：

```java
    private boolean matchesQuery(
            SearchDocument document, String needle, Set<String> searchable, CurrentUser user) {
        return matchesQuery(document, needle, searchable, user, false);
    }

    private boolean matchesQuery(
            SearchDocument document,
            String needle,
            Set<String> searchable,
            CurrentUser user,
            boolean publicOnly) {
        if (needle.isEmpty()) {
            return true;
        }
        UiSchema schema = ontologyService.uiSchema(document.type());
        for (ArchiveService.IndexedFact fact : document.facts()) {
            if (!factVisible(fact, user, publicOnly)) {
                continue;
            }
            UiProperty property = schema.properties().stream()
                .filter(item -> fact.propertyIri().equals(item.iri()))
                .findFirst()
                .orElse(null);
            for (String text : SearchTextExtractor.texts(fact, property)) {
                if (text.contains(needle)) {
                    return true;
                }
            }
        }
        return false;
    }
```

`normalize(q)` 继续用于 `needle`。投影查询使用同一个已小写的 `needle`。

- [ ] **Step 4: 跑新旧检索测试**

Run:

```bash
mvn -q -Dtest=SearchServiceTest,SearchTextExtractorTest,PostgresSearchRepositoryTest test
```

Expected: PASS。若旧测试依赖“地址搜不到”，按新规格更新断言，不要把地址重新排除出关键词检索。

- [ ] **Step 5: 检查点**

不要 commit。

---

### Task 5: 标签变更不再重写投影

**Files:**
- Modify: `backend/src/main/java/com/archive/search/SearchService.java`
- Modify: `backend/src/main/java/com/archive/search/SearchConfig.java`
- Modify: `backend/src/test/java/com/archive/store/HybridServices.java`
- Test: `backend/src/test/java/com/archive/search/SearchServiceTest.java`

**Interfaces:**
- Produces: `public void refreshTags()`。只更新内存文档中的标签列表，不调用 `replaceAll`。档案变更仍走 `refreshAll()`。

- [ ] **Step 1: 写失败测试**

```java
    @Test
    void taggingDoesNotRequireProjectionRewriteToKeepKeywordHits() {
        ArchiveService archives = hybrid.archives;
        TagService tags = hybrid.tags;
        String iri = archives.create("Person", Map.of("https://schema.org/name", "标签人物"), zhangsan);
        archives.putPublic(iri, Map.of("https://schema.org/address", "学院路"), zhangsan);
        hybrid.store.jdbc().execute("ALTER TABLE archive_search_chunk RENAME TO archive_search_chunk_broken");
        try {
            Tag tag = tags.create("临时标签", zhangsan);
            tags.tagArchive(iri, tag.id(), "public", zhangsan);
            SearchPage page = hybrid.search.search("Person", "学院路", tag.id(), 1, 20, zhangsan);
            assertEquals(1, page.total());
            assertEquals(iri, page.items().get(0).iri());
        } finally {
            hybrid.store.jdbc().execute("ALTER TABLE archive_search_chunk_broken RENAME TO archive_search_chunk");
        }
    }
```

当前 `HybridServices` 把标签变更接到 `refreshAll`，投影表改名后打标会失败。

- [ ] **Step 2: 跑测试，确认失败**

Run:

```bash
mvn -q -Dtest=SearchServiceTest#taggingDoesNotRequireProjectionRewriteToKeepKeywordHits test
```

Expected: FAIL，打标时访问已改名的投影表。

- [ ] **Step 3: 实现 refreshTags 并改装配**

在 `SearchService` 增加：

```java
    public void refreshTags() {
        synchronized (refreshLock) {
            List<TagService.IndexedAssignment> assignments = tagService.indexedAssignments();
            Map<String, List<TagService.IndexedAssignment>> tagsByArchive = new LinkedHashMap<>();
            for (TagService.IndexedAssignment assignment : assignments) {
                tagsByArchive.computeIfAbsent(assignment.archiveIri(), key -> new ArrayList<>()).add(assignment);
            }
            synchronized (this) {
                Map<String, SearchDocument> next = new LinkedHashMap<>();
                for (SearchDocument document : documents.values()) {
                    next.put(document.iri(), new SearchDocument(
                        document.iri(),
                        document.type(),
                        document.createdBy(),
                        document.facts(),
                        List.copyOf(tagsByArchive.getOrDefault(document.iri(), List.of()))
                    ));
                }
                documents.clear();
                documents.putAll(next);
                persist();
            }
        }
    }
```

`SearchConfig`：

```java
        archiveService.setChangeListener(searchService::refreshAll);
        tagService.setChangeListener(searchService::refreshTags);
```

`HybridServices.open()` 和 `open(HybridStore store)` 同样改成 `tags.setChangeListener(search::refreshTags);`。

- [ ] **Step 4: 跑测试，确认通过**

Run:

```bash
mvn -q -Dtest=SearchServiceTest,TagServiceTest test
```

Expected: PASS

- [ ] **Step 5: 检查点**

不要 commit。

---

### Task 6: 重启后仍能按投影检索

**Files:**
- Modify: `backend/src/test/java/com/archive/search/SearchHybridPersistenceTest.java`

**Interfaces:**
- Consumes: Task 1-5 的投影和检索行为
- Produces: 重新打开同一 `HybridStore` 后，非 searchable 地址仍能被 `q` 命中

- [ ] **Step 1: 写失败测试**

把现有测试留着，并新增：

```java
    @Test
    void nonSearchableAddressSurvivesReload() {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        archives.setChangeListener(search::refreshAll);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        String iri = archives.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        archives.putPublic(iri, Map.of("https://schema.org/address", "文一西路"), zhangsan);
        search.refreshAll();
        store.jdbc().update("DELETE FROM archive_search_chunk");

        ArchiveService reloadedArchives = ArchiveService.open(ontology, store);
        TagService reloadedTags = TagService.open(reloadedArchives, store);
        SearchService reloaded = SearchService.open(reloadedArchives, reloadedTags, ontology, store);
        SearchPage page = reloaded.search("Person", "文一西路", null, 1, 20, zhangsan);
        assertEquals(1, page.total());
        assertEquals(iri, page.items().get(0).iri());
        store.close();
    }
```

这个测试先删投影再重新 `SearchService.open`。`open` 会 `refreshAll`，应从 Fuseki 事实重建投影。若 Task 4 已让 `open` 重建投影，这一步可能直接通过；仍要保留，防止以后启动漏重建。

- [ ] **Step 2: 跑测试**

Run:

```bash
mvn -q -Dtest=SearchHybridPersistenceTest test
```

Expected: 若启动重建已接好则 PASS。若 FAIL，回到 `SearchService.open` / `refreshAll`，确保打开存储时重写 `archive_search_chunk`。

- [ ] **Step 3: 跑后端全量测试**

Run:

```bash
mvn -q test
```

Expected: 全部通过。

- [ ] **Step 4: 检查点**

对照规格第 10、11 节逐条勾：非 searchable 地址、学校名、私有可见性、`%` 字面匹配、重启、旧用例。不要 commit。

---

## Self-review

规格覆盖：

- 第 4 节架构：Task 2-4
- 第 5 节表结构：Task 1
- 第 6 节文本抽取：Task 2
- 第 7 节同步：Task 4-6
- 第 8 节查询：Task 3-4
- 第 9 节错误处理：schema 启动失败沿用现有 `applySchema`；投影失败不捕获
- 第 10-11 节测试与验收：Task 4-6

未把导入材料、分词、前端改版写入任务。
