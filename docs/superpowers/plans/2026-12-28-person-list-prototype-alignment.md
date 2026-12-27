# 人物列表原型对齐 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 `/persons` 改成原型中的人物列表，并让人物检索支持公开层精确分面。

**Architecture:** `/persons` 改走新的 `PersonListPage`。`/orgs` 和 `/search` 继续使用 `ArchiveListPage`。人物本体在 `person-dossier.ttl` 增加最高学历、婚姻状况、宗教信仰。`SearchService` 在现有关键词和标签过滤之外，按公开层做精确分面，并返回各维数量。导出人物时复用同一套 `facetFilters`。

**Tech Stack:** Java / Spring Boot 3、Apache Jena、PostgreSQL、JUnit 5；Vue 3、Ant Design Vue 4、Vitest。

**Spec:** `docs/superpowers/specs/2026-12-28-person-list-prototype-alignment-design.md`

## Global Constraints

- 只改 `/persons` 的列表内容。整站顶栏、机构列表、综合检索、首页、人物详情布局保持现状。
- 列表、分面过滤和分面计数只看公开层。私有补充不参与。
- 同一分面多选为或，不同分面为且。多个标签仍为且。
- `__unknown__` 表示该人物在公开层没有该属性的非空值，页面显示「未知」。
- 出生年份按公开出生日期文本前四位归入十年段，值为 `1980-1989` 这种形式。
- 不做以图搜图，不新增社交平台字段，不从教育经历记录推算最高学历。
- 本体启动后仍把已发布属性统一成多值。三个新属性按现有多值规则发布；筛选时任一公开值命中即可。
- 模式加载失败时，人物列表不写死筛选项标签以外的业务字段。
- **不要执行 `git commit`。** 用户要求只在明确要求时提交。工作区已有其他未提交改动，不要还原、暂存或清理它们。每个任务以「检查点」结束，只跑测试和看 diff。
- 后端命令在 `backend/` 下运行，前端命令在 `frontend/` 下运行。后端测试依赖本机的 PostgreSQL 和 Fuseki，与现有测试相同。

## 文件结构

后端：

| 文件 | 职责 |
|---|---|
| 改 `backend/src/main/resources/ontology/person-dossier.ttl` | 三个新人物属性 |
| 新建 `backend/src/main/java/com/archive/search/SearchFacet.java` | 分面 |
| 新建 `backend/src/main/java/com/archive/search/SearchFacetOption.java` | 分面选项 |
| 新建 `backend/src/main/java/com/archive/search/FacetFilters.java` | 解析和校验 `facetFilters` |
| 改 `SearchPage.java`、`SearchService.java` | 精确分面、计数、耗时 |
| 改 `SearchController.java` | 接收 `facetFilters` |
| 改 `ExportService.java` | 人物导出使用同一套分面 |

前端：

| 文件 | 职责 |
|---|---|
| 改 `frontend/src/api/archive.ts` | 检索和导出带上 `facetFilters`，读取 `facets`、`elapsedMs` |
| 新建 `frontend/src/archive/personList.ts` | 分面键、卡片字段、机构名解析 |
| 新建 `frontend/src/pages/PersonListPage.vue` | 人物列表页 |
| 改 `frontend/src/router.ts` | `/persons` 指向新页面 |
| 改 `frontend/src/styles.css` | 人物列表深蓝卡片样式 |

`ArchiveListPage` 继续服务机构列表和综合检索，人物检索页仍走旧布局。

---

### Task 1: 人物本体增加三个筛选属性

**Files:**
- Modify: `backend/src/main/resources/ontology/person-dossier.ttl`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`

**Interfaces:**
- Produces: 人物 `uiSchema` 含 `https://archive.local/ontology/archive#highestEducation`、`#maritalStatus`、`#religion`，标签分别为「最高学历」「婚姻状况」「宗教信仰」。机构模式不含这三项。

- [ ] **Step 1: 写失败测试**

加到 `OntologyServiceTest`：

```java
    @Test
    void personSchemaExposesListFacetPropertiesAndOrganizationDoesNot() {
        UiSchema person = hybrid.ontology.uiSchema("Person");
        UiProperty education = property(person, OntologyService.ARCHIVE_NS + "highestEducation");
        assertEquals("最高学历", education.label());
        assertEquals("string", education.valueType());
        assertTrue(education.searchable());
        assertTrue(education.showInDetail());
        assertFalse(education.showInList());
        assertEquals("婚姻状况", property(person, OntologyService.ARCHIVE_NS + "maritalStatus").label());
        assertEquals("宗教信仰", property(person, OntologyService.ARCHIVE_NS + "religion").label());
        assertTrue(hybrid.ontology.uiSchema("Organization").properties().stream()
            .noneMatch(item -> item.iri().endsWith("highestEducation")
                || item.iri().endsWith("maritalStatus")
                || item.iri().endsWith("religion")));
        assertEquals("显示名", property(hybrid.ontology.uiSchema("Organization"), "https://schema.org/name").label());
    }
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `mvn -Dtest=OntologyServiceTest#personSchemaExposesListFacetPropertiesAndOrganizationDoesNot test`

Expected: FAIL，人物模式找不到 `highestEducation`。

- [ ] **Step 3: 写入本体**

在 `person-dossier.ttl` 的 `archive:wechatAccount` 之后加入：

```ttl
archive:highestEducation a owl:DatatypeProperty ;
    rdfs:label "最高学历" ; rdfs:comment "最高学历" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "基本信息" ; archive:order 63 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .

archive:maritalStatus a owl:DatatypeProperty ;
    rdfs:label "婚姻状况" ; rdfs:comment "婚姻状况" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "基本信息" ; archive:order 64 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .

archive:religion a owl:DatatypeProperty ;
    rdfs:label "宗教信仰" ; rdfs:comment "宗教信仰" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "基本信息" ; archive:order 65 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .
```

不要改 `schemaorg-core.ttl`，也不要改人物详情的字段映射。未映射属性会按现有规则出现在详情「其他信息」。

- [ ] **Step 4: 跑本体测试**

Run: `mvn -Dtest=OntologyServiceTest test`

Expected: PASS。

- [ ] **Step 5: 检查点**

确认 diff 只有本体文件和上述测试。不要提交。

---

### Task 2: 人物检索支持精确分面

**Files:**
- Create: `backend/src/main/java/com/archive/search/SearchFacet.java`
- Create: `backend/src/main/java/com/archive/search/SearchFacetOption.java`
- Create: `backend/src/main/java/com/archive/search/FacetFilters.java`
- Modify: `backend/src/main/java/com/archive/search/SearchPage.java`
- Modify: `backend/src/main/java/com/archive/search/SearchService.java`
- Modify: `backend/src/main/java/com/archive/web/SearchController.java`
- Test: `backend/src/test/java/com/archive/search/SearchServiceTest.java`
- Test: `backend/src/test/java/com/archive/web/SearchControllerTest.java`

**Interfaces:**
- Consumes: Task 1 的三个属性 IRI。
- Produces:
  - `record SearchFacetOption(String value, String label, int count)`
  - `record SearchFacet(String key, String label, List<SearchFacetOption> options)`
  - `SearchPage` 增加 `List<SearchFacet> facets` 和 `long elapsedMs`；保留现有四参数构造，默认空分面和 `0`
  - `FacetFilters.parse(String json)` 返回 `Map<String, List<String>>`
  - `SearchService.search(..., Map<String, String> filters, Map<String, List<String>> facetFilters, int page, int size, CurrentUser user)`

- [ ] **Step 1: 写失败测试**

加到 `SearchServiceTest`：

```java
    @Test
    void personFacetsUsePublicValuesUnknownAndBirthDecades() {
        ArchiveService archives = hybrid.archives;
        String male = archives.create("Person", Map.of(
            "https://schema.org/name", "分面男",
            "https://schema.org/gender", "男",
            "https://schema.org/birthDate", "1984-05-01",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        String unknown = archives.create("Person", Map.of(
            "https://schema.org/name", "分面未知"
        ), zhangsan);
        archives.putPrivate(unknown, Map.of("https://schema.org/gender", "女"), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan);
        assertEquals(1, page.total());
        assertEquals(male, page.items().get(0).iri());

        SearchPage unknownGender = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("__unknown__")),
            1, 20, zhangsan);
        assertTrue(unknownGender.items().stream().anyMatch(item -> unknown.equals(item.iri())));
        assertFalse(unknownGender.items().stream().anyMatch(item -> male.equals(item.iri())));

        SearchPage decade = search.search(
            "Person", null, null, null, Map.of(),
            Map.of("birthYear", List.of("1980-1989")),
            1, 20, zhangsan);
        assertEquals(1, decade.total());
        assertEquals(male, decade.items().get(0).iri());

        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertEquals("__unknown__", gender.options().get(0).value());
        assertTrue(gender.options().stream().anyMatch(item -> "男".equals(item.value()) && item.count() >= 1));
        assertTrue(page.elapsedMs() >= 0);
    }

    @Test
    void facetCountsIgnoreTheFacetBeingCounted() {
        ArchiveService archives = hybrid.archives;
        archives.create("Person", Map.of(
            "https://schema.org/name", "计数男",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "计数女",
            "https://schema.org/gender", "女",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", "计数", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan);
        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertTrue(gender.options().stream().anyMatch(item -> "女".equals(item.value()) && item.count() == 1));
        SearchFacet education = page.facets().stream()
            .filter(item -> (OntologyService.ARCHIVE_NS + "highestEducation").equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertEquals(1, education.options().stream()
            .filter(item -> "本科".equals(item.value()))
            .findFirst()
            .orElseThrow()
            .count());
    }

    @Test
    void sameFacetValuesAreOrAndDifferentFacetsAreAnd() {
        ArchiveService archives = hybrid.archives;
        String bachelorMale = archives.create("Person", Map.of(
            "https://schema.org/name", "或且甲",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "本科"
        ), zhangsan);
        String masterFemale = archives.create("Person", Map.of(
            "https://schema.org/name", "或且乙",
            "https://schema.org/gender", "女",
            OntologyService.ARCHIVE_NS + "highestEducation", "硕士"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "或且丙",
            "https://schema.org/gender", "男",
            OntologyService.ARCHIVE_NS + "highestEducation", "硕士"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage eitherGender = search.search(
            "Person", "或且", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男", "女")),
            1, 20, zhangsan);
        assertEquals(3, eitherGender.total());

        SearchPage both = search.search(
            "Person", "或且", null, null, Map.of(),
            Map.of(
                "https://schema.org/gender", List.of("男"),
                OntologyService.ARCHIVE_NS + "highestEducation", List.of("本科")
            ),
            1, 20, zhangsan);
        assertEquals(1, both.total());
        assertEquals(bachelorMale, both.items().get(0).iri());
        assertFalse(both.items().stream().anyMatch(item -> masterFemale.equals(item.iri())));
    }

    @Test
    void selectedZeroCountFacetOptionIsStillReturned() {
        ArchiveService archives = hybrid.archives;
        archives.create("Person", Map.of(
            "https://schema.org/name", "零计数男",
            "https://schema.org/gender", "男"
        ), zhangsan);
        SearchService search = hybrid.search;
        search.refreshAll();

        SearchPage page = search.search(
            "Person", "零计数男", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("女")),
            1, 20, zhangsan);
        assertEquals(0, page.total());
        SearchFacet gender = page.facets().stream()
            .filter(item -> "https://schema.org/gender".equals(item.key()))
            .findFirst()
            .orElseThrow();
        assertTrue(gender.options().stream().anyMatch(item -> "女".equals(item.value()) && item.count() == 0));
        assertTrue(gender.options().stream().anyMatch(item -> "男".equals(item.value()) && item.count() == 1));
    }

    @Test
    void organizationSearchRejectsFacetFiltersAndReturnsNoFacets() {
        SearchService search = hybrid.search;
        SearchPage orgs = search.search("Organization", null, null, null, Map.of(), Map.of(), 1, 20, zhangsan);
        assertTrue(orgs.facets().isEmpty());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
            search.search(
                "Organization", null, null, null, Map.of(),
                Map.of("https://schema.org/gender", List.of("男")),
                1, 20, zhangsan));
    }
```

加到 `SearchControllerTest`：

```java
    @Test
    void personSearchReturnsFacetsAndRejectsInvalidFacetFilters() throws Exception {
        mvc.perform(get("/api/search")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.facets").isArray())
            .andExpect(jsonPath("$.data.elapsedMs").isNumber());

        mvc.perform(get("/api/search")
                .param("type", "Person")
                .param("facetFilters", "[]")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest());

        mvc.perform(get("/api/search")
                .param("type", "Organization")
                .param("facetFilters", "{\"https://schema.org/gender\":[\"男\"]}")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isBadRequest());
    }
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `mvn -Dtest=SearchServiceTest,SearchControllerTest test`

Expected: FAIL，缺少分面类型或 `search` 重载。

- [ ] **Step 3: 增加分面类型和解析**

`SearchFacetOption.java`：

```java
package com.archive.search;

public record SearchFacetOption(String value, String label, int count) {
}
```

`SearchFacet.java`：

```java
package com.archive.search;

import java.util.List;

public record SearchFacet(String key, String label, List<SearchFacetOption> options) {
}
```

`SearchPage.java`：

```java
package com.archive.search;

import com.archive.archive.ArchiveListItem;

import java.util.List;

public record SearchPage(
    List<ArchiveListItem> items,
    int total,
    int page,
    int size,
    List<SearchFacet> facets,
    long elapsedMs
) {
    public SearchPage(List<ArchiveListItem> items, int total, int page, int size) {
        this(items, total, page, size, List.of(), 0L);
    }
}
```

`FacetFilters.java`：

```java
package com.archive.search;

import com.archive.ontology.OntologyService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FacetFilters {
    public static final String UNKNOWN = "__unknown__";
    public static final String BIRTH_YEAR = "birthYear";
    public static final List<String> KEYS = List.of(
        OntologyService.ARCHIVE_NS + "highestEducation",
        OntologyService.ARCHIVE_NS + "maritalStatus",
        "https://schema.org/nationality",
        OntologyService.ARCHIVE_NS + "religion",
        BIRTH_YEAR,
        "https://schema.org/gender"
    );
    public static final Map<String, String> LABELS = Map.of(
        OntologyService.ARCHIVE_NS + "highestEducation", "最高学历",
        OntologyService.ARCHIVE_NS + "maritalStatus", "婚姻状况",
        "https://schema.org/nationality", "国籍",
        OntologyService.ARCHIVE_NS + "religion", "宗教信仰",
        BIRTH_YEAR, "出生年份",
        "https://schema.org/gender", "性别"
    );
    private static final Set<String> ALLOWED = Set.copyOf(KEYS);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FacetFilters() {
    }

    public static Map<String, List<String>> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> raw = MAPPER.readValue(json, new TypeReference<>() {
            });
            return normalize(raw);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("facetFilters must be a JSON object");
        }
    }

    public static Map<String, List<String>> normalize(Map<String, ?> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : raw.entrySet()) {
            String key = entry.getKey();
            if (key == null || !ALLOWED.contains(key)) {
                throw new IllegalArgumentException("facetFilters contains an unknown key");
            }
            if (!(entry.getValue() instanceof List<?> values)) {
                throw new IllegalArgumentException("facetFilters values must be string arrays");
            }
            List<String> selected = new ArrayList<>();
            for (Object value : values) {
                if (!(value instanceof String text)) {
                    throw new IllegalArgumentException("facetFilters values must be string arrays");
                }
                String trimmed = text.trim();
                if (!trimmed.isEmpty() && !selected.contains(trimmed)) {
                    selected.add(trimmed);
                }
            }
            if (!selected.isEmpty()) {
                parsed.put(key, List.copyOf(selected));
            }
        }
        return parsed;
    }
}
```

- [ ] **Step 4: 在 SearchService 实现过滤和计数**

保留现有 `search` 重载，让它们调用新重载并传入 `Map.of()` 作为 `facetFilters`。新重载签名：

```java
    public SearchPage search(
            String type,
            String q,
            String tag,
            String relatedIri,
            Map<String, String> filters,
            Map<String, List<String>> facetFilters,
            int page,
            int size,
            CurrentUser user)
```

实现要点：

1. 记录 `System.nanoTime()` 起点。
2. `facetFilters` 为 `null` 时当作空 map。非人物且 `facetFilters` 非空时抛出 `IllegalArgumentException("facetFilters is only supported for Person")`。
3. 先按现有可见性、关键词、子串 `filters`、标签、关联对象收集候选。这一步不要套用分面条件。
4. 结果列表再套用全部分面条件。同一键的多个值：人物任一公开值命中即可。`__unknown__` 命中公开层没有非空值的人物。`birthYear` 用公开 `https://schema.org/birthDate` 的第一个非空文本；前四位都是数字时，十年段为 `(year / 10) * 10` 到该值加 9，格式 `1980-1989`；否则视为未知。
5. 人物检索始终返回六个分面，顺序与 `FacetFilters.KEYS` 相同。某一维计数时，候选集套用关键词、标签、子串过滤、关联对象和其他维已选分面，不套用本维。
6. 选项：先放 `__unknown__` / 「未知」，其余按 `count` 降序、再按 `label` 升序。`count == 0` 且未被选中的选项丢掉。已选项即使为 0 也保留。非未知选项的 `label` 等于 `value`。
7. 机构检索 `facets` 为空列表。
8. `elapsedMs` 为本次计算毫秒数，最小为 0。
9. 标签不可见时仍返回空页；人物空页也要带六个分面，选项可为空。

公开值读取：只看 `fact.isPublic()`。值为 `List` 时逐项取文本，否则取单个文本。去首尾空白后比较，比较时不要转小写，按规格做精确相等。

现有 `new SearchPage(List.of(), 0, normalizedPage, normalizedSize)` 可继续用四参数构造。成功返回改为六参数，带上分面和耗时。

- [ ] **Step 5: 控制器接收 facetFilters**

`SearchController.search` 增加 `@RequestParam(required = false) String facetFilters`，调用：

```java
        SearchPage result = searchService.search(
            type, q, joinTags(tag), related, parseFilters(filters),
            FacetFilters.parse(facetFilters), page, size, currentUser(request));
```

`SearchExceptionHandler` 已把 `IllegalArgumentException` 映射为 `400`，不用新处理器。

- [ ] **Step 6: 跑检索测试**

Run: `mvn -Dtest=SearchServiceTest,SearchControllerTest test`

Expected: PASS。

- [ ] **Step 7: 检查点**

确认现有子串 `filters` 测试仍通过。不要提交。

---

### Task 3: 人物导出使用同一套分面

**Files:**
- Modify: `backend/src/main/java/com/archive/export/ExportService.java`
- Test: `backend/src/test/java/com/archive/export/ExportHybridPersistenceTest.java`

**Interfaces:**
- Consumes: Task 2 的 `FacetFilters.normalize` 和带 `facetFilters` 的 `SearchService.search`。
- Produces: `POST /api/exports` 接受 `facetFilters` 对象；人物导出总数与同一条件检索一致。

- [ ] **Step 1: 写失败测试**

加到 `ExportHybridPersistenceTest`：

```java
    @Test
    void personExportUsesTheSameFacetFiltersAsSearch() throws Exception {
        HybridStore store = HybridStoreFixture.openTempStore();
        OntologyService ontology = OntologyService.open(store);
        ArchiveService archives = ArchiveService.open(ontology, store);
        TagService tags = TagService.open(archives, store);
        SearchService search = SearchService.open(archives, tags, ontology, store);
        CurrentUser zhangsan = new CurrentUser(
            2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write"));
        archives.create("Person", Map.of(
            "https://schema.org/name", "导出男",
            "https://schema.org/gender", "男"
        ), zhangsan);
        archives.create("Person", Map.of(
            "https://schema.org/name", "导出女",
            "https://schema.org/gender", "女"
        ), zhangsan);
        search.refreshAll();
        var dataDir = Files.createTempDirectory("archive-export-facet");
        ExportService service = ExportService.open(search, archives, tags, ontology, store, dataDir);
        Map<String, Object> facetFilters = Map.of("https://schema.org/gender", List.of("男"));
        ExportJobView submitted = service.submit(Map.of(
            "type", "Person",
            "q", "导出",
            "facetFilters", facetFilters
        ), zhangsan);
        ExportJobView completed = waitUntilDone(service, submitted.jobId(), zhangsan);
        assertEquals("completed", completed.status());
        int searchTotal = search.search(
            "Person", "导出", null, null, Map.of(),
            Map.of("https://schema.org/gender", List.of("男")),
            1, 20, zhangsan).total();
        assertEquals(searchTotal, completed.total());
        service.shutdown();
        store.close();
    }
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `mvn -Dtest=ExportHybridPersistenceTest#personExportUsesTheSameFacetFiltersAsSearch test`

Expected: FAIL，导出总数仍包含未过滤人物，或 `submit` 忽略 `facetFilters`。

- [ ] **Step 3: 导出任务保存并使用分面**

`JobRecord` 增加 `public Map<String, List<String>> facetFilters;`

`submit` 中：

```java
        job.facetFilters = facetFiltersOf(type, request);
```

`collect` 改为：

```java
            SearchPage result = searchService.search(
                job.type, job.q, job.tag, job.related, job.filters, job.facetFilters,
                page, SearchService.MAX_SIZE, job.user);
```

```java
    private static Map<String, List<String>> facetFiltersOf(String type, Map<String, Object> request) {
        if (request == null || request.get("facetFilters") == null) {
            return Map.of();
        }
        if (!(request.get("facetFilters") instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("facetFilters must be a JSON object");
        }
        Map<String, Object> typed = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            typed.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        Map<String, List<String>> parsed = FacetFilters.normalize(typed);
        if (!"Person".equals(type) && !parsed.isEmpty()) {
            throw new IllegalArgumentException("facetFilters is only supported for Person");
        }
        return parsed;
    }
```

`ExportExceptionHandler` 已处理 `IllegalArgumentException`。

- [ ] **Step 4: 跑导出测试**

Run: `mvn -Dtest=ExportHybridPersistenceTest test`

Expected: PASS。

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 4: 前端分面请求和卡片字段

**Files:**
- Modify: `frontend/src/api/archive.ts`
- Create: `frontend/src/archive/personList.ts`
- Test: `frontend/src/archive/personList.spec.ts`

**Interfaces:**
- Consumes: Task 2 的检索响应字段。
- Produces:
  - `SearchFacet`、`SearchFacetOption`
  - `searchArchives` 增加 `facetFilters?: Record<string, string[]>`
  - `submitExport` 增加 `facetFilters?: Record<string, string[]>`
  - `PERSON_FACETS`、`UNKNOWN_FACET_VALUE`、`personCardTitle`、`personCardAvatar`、`personListFields`

- [ ] **Step 1: 写失败测试**

`frontend/src/archive/personList.spec.ts`：

```ts
import { personCardTitle, personListFields } from './personList'

const record = {
  iri: 'https://archive.local/id/person/1',
  type: 'Person',
  displayName: '吴永展',
  publicValues: {
    'https://schema.org/name': '吴永展',
    'https://schema.org/worksFor': 'https://archive.local/id/org/1',
    'https://schema.org/birthDate': '1958-07-17',
    'https://schema.org/identifier': '745220551',
    'https://schema.org/telephone': '13800000001',
    'https://archive.local/ontology/archive#wechatAccount': 'wx-1',
    'https://schema.org/email': 'a@example.com'
  }
}

test('identity tab shows organization name, birth date and identifier', () => {
  expect(personCardTitle(record)).toBe('吴永展')
  expect(personListFields(record, 'identity', {
    'https://archive.local/id/org/1': '朝鲜贸易促进委员会会长代表处'
  })).toEqual([
    { key: 'org', label: '所属组织', value: '朝鲜贸易促进委员会会长代表处' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])
})

test('comms and social tabs switch fields without using private values', () => {
  expect(personListFields(record, 'comms', {}).map((field) => field.label)).toEqual(['手机号', '微信账号'])
  expect(personListFields(record, 'social', {}).map((field) => field.label)).toEqual(['邮箱'])
})
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `npx vitest run src/archive/personList.spec.ts`

Expected: FAIL，模块不存在。

- [ ] **Step 3: 实现字段工具和 API 参数**

`frontend/src/archive/personList.ts`：

```ts
import type { ArchiveListItem } from '../api/archive'

export const UNKNOWN_FACET_VALUE = '__unknown__'

export const PERSON_FACETS = [
  { key: 'https://archive.local/ontology/archive#highestEducation', label: '最高学历' },
  { key: 'https://archive.local/ontology/archive#maritalStatus', label: '婚姻状况' },
  { key: 'https://schema.org/nationality', label: '国籍' },
  { key: 'https://archive.local/ontology/archive#religion', label: '宗教信仰' },
  { key: 'birthYear', label: '出生年份' },
  { key: 'https://schema.org/gender', label: '性别' }
] as const

export type PersonListTab = 'identity' | 'comms' | 'social'

export type PersonListField = {
  key: string
  label: string
  value: string
}

const NAME = 'https://schema.org/name'
const IMAGE = 'https://schema.org/image'
const WORKS_FOR = 'https://schema.org/worksFor'
const AFFILIATION = 'https://schema.org/affiliation'
const BIRTH_DATE = 'https://schema.org/birthDate'
const IDENTIFIER = 'https://schema.org/identifier'
const TELEPHONE = 'https://schema.org/telephone'
const WECHAT = 'https://archive.local/ontology/archive#wechatAccount'
const EMAIL = 'https://schema.org/email'
const URL = 'https://schema.org/url'
const SAME_AS = 'https://schema.org/sameAs'

export function personCardTitle(record: ArchiveListItem) {
  return firstText(record.publicValues?.[NAME]) || record.displayName || '未命名人物'
}

export function personCardAvatar(record: ArchiveListItem) {
  return firstText(record.publicValues?.[IMAGE])
}

export function personListFields(
  record: ArchiveListItem,
  tab: PersonListTab,
  orgNames: Record<string, string>
): PersonListField[] {
  if (tab === 'comms') {
    return present([
      field('telephone', '手机号', record.publicValues?.[TELEPHONE]),
      field('wechat', '微信账号', record.publicValues?.[WECHAT])
    ])
  }
  if (tab === 'social') {
    return present([
      field('email', '邮箱', record.publicValues?.[EMAIL]),
      field('url', '主页', record.publicValues?.[URL]),
      field('sameAs', '外部链接', record.publicValues?.[SAME_AS])
    ])
  }
  const org = organizationName(record, orgNames)
  return present([
    org ? { key: 'org', label: '所属组织', value: org } : null,
    field('birthDate', '出生日期', record.publicValues?.[BIRTH_DATE]),
    field('identifier', '身份证号', record.publicValues?.[IDENTIFIER])
  ])
}

function organizationName(record: ArchiveListItem, orgNames: Record<string, string>) {
  const worksFor = firstText(record.publicValues?.[WORKS_FOR])
  if (worksFor && orgNames[worksFor]) {
    return orgNames[worksFor]
  }
  return joinText(record.publicValues?.[AFFILIATION])
}

function field(key: string, label: string, value: unknown): PersonListField | null {
  const text = joinText(value)
  return text ? { key, label, value: text } : null
}

function present(fields: Array<PersonListField | null>) {
  return fields.filter((item): item is PersonListField => item !== null)
}

function firstText(value: unknown) {
  if (Array.isArray(value)) {
    return value.length ? String(value[0] ?? '').trim() : ''
  }
  return value == null ? '' : String(value).trim()
}

function joinText(value: unknown) {
  if (Array.isArray(value)) {
    return value.map((item) => String(item ?? '').trim()).filter(Boolean).join('、')
  }
  return value == null ? '' : String(value).trim()
}
```

在 `frontend/src/api/archive.ts` 把 `SearchPage` 改成：

```ts
export type SearchFacetOption = {
  value: string
  label: string
  count: number
}

export type SearchFacet = {
  key: string
  label: string
  options: SearchFacetOption[]
}

export type SearchPage = {
  items: ArchiveListItem[]
  total: number
  page: number
  size: number
  facets?: SearchFacet[]
  elapsedMs?: number
}
```

`searchArchives` 参数增加 `facetFilters?: Record<string, string[]>`，非空时：

```ts
  if (params.facetFilters && Object.keys(params.facetFilters).length > 0) {
    query.set('facetFilters', JSON.stringify(params.facetFilters))
  }
```

`submitExport` 的 body 类型增加 `facetFilters?: Record<string, string[]>`。

- [ ] **Step 4: 跑前端单测**

Run: `npx vitest run src/archive/personList.spec.ts`

Expected: PASS。

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 5: 人物列表页和路由

**Files:**
- Create: `frontend/src/pages/PersonListPage.vue`
- Create: `frontend/src/pages/PersonListPage.spec.ts`
- Modify: `frontend/src/router.ts`
- Modify: `frontend/src/styles.css`
- Test: `frontend/src/router.spec.ts`

**Interfaces:**
- Consumes: Task 4 的 `searchArchives`、`PERSON_FACETS`、`personListFields`。
- Produces: `/persons` 渲染 `PersonListPage`。`/search` 仍渲染 `ArchiveListPage`。

- [ ] **Step 1: 写失败测试**

`frontend/src/pages/PersonListPage.spec.ts`：

```ts
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import PersonListPage from './PersonListPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/persons', component: PersonListPage },
      { path: '/archives/:iri(.*)', component: { template: '<div>detail</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } }
    ]
  })
}

function json(data: unknown) {
  return new Response(JSON.stringify({ code: 0, data, message: 'success' }), { status: 200 })
}

test('person list filters by facet, switches card tabs, and keeps create export governance', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return json({ type: 'Person', version: '1', properties: [] })
    }
    if (url.includes('/api/ontology/options') || url.includes('/api/me')) {
      return json(url.includes('/api/me') ? { userId: 1, loginName: 'admin', trueName: '管理员', roles: ['ADMIN'], permissions: ['*'] } : {})
    }
    if (url.includes('/api/tags')) {
      return json([{ id: 'tag-1', name: '人员类别', ownerUserId: 1 }])
    }
    if (url.includes('/api/search') && url.includes('type=Organization')) {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json({
        items: [{
          iri: 'https://archive.local/id/person/1',
          type: 'Person',
          displayName: '吴永展',
          publicValues: {
            'https://schema.org/name': '吴永展',
            'https://schema.org/birthDate': '1958-07-17',
            'https://schema.org/identifier': '745220551',
            'https://schema.org/telephone': '13800000001'
          }
        }],
        total: 1,
        page: 1,
        size: 20,
        elapsedMs: 12,
        facets: [{
          key: 'https://schema.org/gender',
          label: '性别',
          options: [
            { value: '__unknown__', label: '未知', count: 0 },
            { value: '男', label: '男', count: 1 }
          ]
        }]
      })
    }
    if (url.endsWith('/api/exports') && init?.method === 'POST') {
      return json({ jobId: 'job-1', status: 'queued' })
    }
    return json({})
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(PersonListPage, { global: { plugins: [router] } })
  await flushPromises()

  expect(wrapper.text()).toContain('吴永展')
  expect(wrapper.text()).toContain('身份证号')
  expect(wrapper.text()).toContain('745220551')
  expect(wrapper.text().replace(/\s/g, '')).toContain('新建')
  expect(wrapper.text().replace(/\s/g, '')).toContain('导出')
  expect(wrapper.text().replace(/\s/g, '')).toContain('治理')

  const gender = wrapper.findAll('button').find((button) => button.text().includes('男'))
  expect(gender).toBeTruthy()
  await gender!.trigger('click')
  await flushPromises()
  const searchCalls = fetchMock.mock.calls.map((call) => String(call[0])).filter((url) => url.includes('/api/search') && url.includes('type=Person'))
  expect(searchCalls.some((url) => url.includes('facetFilters') && decodeURIComponent(url).includes('"https://schema.org/gender":["男"]'))).toBe(true)

  const beforeTab = fetchMock.mock.calls.length
  const comms = wrapper.findAll('button').find((button) => button.text().includes('通信码址'))
  await comms!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('手机号')
  expect(wrapper.text()).toContain('13800000001')
  expect(fetchMock.mock.calls.length).toBe(beforeTab)
})
```

在 `router.spec.ts` 增加：

```ts
import PersonListPage from './pages/PersonListPage.vue'

test('person archive route uses the prototype list page', () => {
  const persons = router.getRoutes().find((route) => route.path === '/persons')
  expect(persons?.components?.default).toBe(PersonListPage)
})
```

- [ ] **Step 2: 跑测试，确认失败**

Run: `npx vitest run src/pages/PersonListPage.spec.ts src/router.spec.ts`

Expected: FAIL，页面或路由还不存在。

- [ ] **Step 3: 实现页面**

创建 `frontend/src/pages/PersonListPage.vue`。页面状态至少包括：`q`、`selectedFacets`、`selectedTags`、`collapsed`、`tab`、`page`、`size`、`total`、`elapsedMs`、`rows`、`facets`、`tags`、`orgNames`、`schema`、`error`、`loading`、`creating`、`exporting`、`showGovernance`。

关键行为按下面实现，不要另起一套字段名：

```ts
async function runSearch() {
  loading.value = true
  error.value = ''
  try {
    const result = await searchArchives({
      type: 'Person',
      q: q.value || undefined,
      tag: selectedTags.value,
      facetFilters: activeFacetFilters(),
      page: page.value,
      size: size.value
    })
    rows.value = result.items
    total.value = result.total
    page.value = result.page
    size.value = result.size
    facets.value = result.facets ?? []
    elapsedMs.value = result.elapsedMs ?? 0
    loaded.value = true
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '检索失败'
    if (!loaded.value) {
      rows.value = []
      facets.value = []
    }
  } finally {
    loading.value = false
  }
}

function activeFacetFilters() {
  const filters: Record<string, string[]> = {}
  for (const [key, values] of Object.entries(selectedFacets.value)) {
    if (values.length) {
      filters[key] = values
    }
  }
  return filters
}

async function toggleFacet(key: string, value: string) {
  const current = selectedFacets.value[key] ?? []
  selectedFacets.value = {
    ...selectedFacets.value,
    [key]: current.includes(value) ? current.filter((item) => item !== value) : [...current, value]
  }
  page.value = 1
  await runSearch()
}

async function clearFilters() {
  selectedFacets.value = {}
  selectedTags.value = []
  page.value = 1
  await runSearch()
}
```

模板结构：

```vue
<div class="person-list">
  <div class="person-list-hero">
    <a-input v-model:value="q" placeholder="请输入关键词" @pressEnter="searchFromFirstPage" />
    <a-button type="primary" @click="searchFromFirstPage">检索</a-button>
  </div>
  <div class="person-selected">
    <span>筛选标签：</span>
    <!-- 已选分面和标签芯片，点击去掉 -->
    <a-button type="link" @click="clearFilters">清空</a-button>
    <a-button type="link" @click="collapsed = !collapsed">{{ collapsed ? '展开' : '收起' }}</a-button>
  </div>
  <div v-show="!collapsed">
    <div v-for="facet in PERSON_FACETS" :key="facet.key" class="person-facet">
      <span>{{ facet.label }}</span>
      <button
        v-for="option in optionsOf(facet.key)"
        :key="option.value"
        type="button"
        @click="toggleFacet(facet.key, option.value)"
      >{{ option.label }} ({{ option.count }})</button>
    </div>
    <div class="person-facet">
      <span>人员类别</span>
      <button v-for="tag in tags" :key="tag.id" type="button" @click="toggleTag(tag.id)">{{ tag.name }}</button>
    </div>
  </div>
  <div class="person-result-bar">
    <div>搜索结果 （耗时：{{ elapsedMs }}ms 筛选结果：{{ total }}个）</div>
    <a-space>
      <a-button @click="showGovernance = !showGovernance">治理</a-button>
      <a-button :loading="exporting" @click="exportCurrent">导出</a-button>
      <a-button type="primary" @click="openCreate">新建</a-button>
    </a-space>
  </div>
  <GovernanceNav v-if="showGovernance" />
  <div class="person-tabs">
    <button type="button" @click="tab = 'identity'">身份证件</button>
    <button type="button" @click="tab = 'comms'">通信码址</button>
    <button type="button" @click="tab = 'social'">社交码址</button>
  </div>
  <a-alert v-if="error" type="error" :message="error" show-icon />
  <div v-if="rows.length" class="person-result-grid">
    <article
      v-for="record in rows"
      :key="record.iri"
      class="person-result-card"
      @click="router.push(`/archives/${encodeArchiveIri(record.iri)}`)"
    >
      <AvatarImage :src="personCardAvatar(record)" :fallback="personCardTitle(record).slice(0, 1)" :alt="personCardTitle(record)" />
      <h3>{{ personCardTitle(record) }}</h3>
      <div v-for="field in personListFields(record, tab, orgNames)" :key="field.key">
        {{ field.label }}：{{ field.value }}
      </div>
    </article>
  </div>
  <a-empty v-else-if="loaded && !error" description="当前条件下没有可见人物" />
  <a-pagination
    :current="page"
    :page-size="size"
    :total="total"
    :show-size-changer="true"
    :page-size-options="['20', '50', '100']"
    @change="onPageChange"
    @showSizeChange="onPageChange"
  />
  <a-modal v-model:open="creating" title="新建人物" ok-text="创建" cancel-text="取消" :confirm-loading="saving" @ok="create">
    <SchemaForm v-if="schema" :schema="schema" :values="draft" :readonly="false" :options="options" @update:values="draft = $event" />
  </a-modal>
</div>
```

`openCreate` 调用 `fetchSchema('Person')` 和 `fetchOptions('Person')`。`create` 使用现有 `writableValues` 和 `createPerson`。`exportCurrent` 复用现有列表页的异步导出轮询，请求体为：

```ts
await submitExport({
  type: 'Person',
  q: q.value || undefined,
  tag: selectedTags.value,
  facetFilters: activeFacetFilters()
})
```

挂载时加载标签、机构和第一页人物。不要渲染以图搜图按钮。`optionsOf` 从 `facets` 里按 `key` 取选项；接口还没返回时显示空选项，不要在前端编造学历、婚姻或宗教枚举。

`router.ts` 中：

```ts
import PersonListPage from './pages/PersonListPage.vue'
...
{ path: '/persons', name: 'persons', component: PersonListPage },
```

`/search` 继续使用 `ArchiveListPage`。

在 `styles.css` 增加人物列表样式，内容区使用深蓝底、浅色卡片、四列网格。类名使用 `person-list`、`person-list-hero`、`person-facet`、`person-result-card`，避免改掉现有 `.archive-card` 在首页和机构列表上的外观。窄屏改为两列或一列。

- [ ] **Step 4: 跑前端测试**

Run: `npx vitest run src/pages/PersonListPage.spec.ts src/router.spec.ts src/pages/ArchiveListPage.spec.ts src/archive/personList.spec.ts`

Expected: PASS。机构列表测试仍通过。

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 6: 浏览器核对

**Files:**
- 不改业务代码，除非核对发现本计划范围内的缺陷。

- [ ] **Step 1: 确认本地服务**

前端：`http://127.0.0.1:5173/dynamicontologyarchive/persons`  
后端健康检查：`http://127.0.0.1:8080/DynamicOntologyArchiveService/rest/api/health`

若未启动，按 `README.md` 的本地启动方式拉起。使用账号 `admin` / `123456`。

- [ ] **Step 2: 核对人物列表**

打开人物列表，确认：

- 顶栏仍是现有「衡鉴档案 / 人物档案 / 机构档案」
- 能按关键词检索
- 六个分面和人员类别可见，点选后结果和数量变化
- 「未知」可选
- 清空、收起可用
- 三个页签切换卡片字段，人数不变
- 分页可用
- 新建、导出、治理仍在
- 点击卡片进入现有人物详情

- [ ] **Step 3: 核对未改页面**

打开 `/dynamicontologyarchive/orgs` 和 `/dynamicontologyarchive/search`，确认仍是原来的列表布局，没有人物分面。

- [ ] **Step 4: 跑回归**

Run: `mvn test`  
Run: `npx vitest run`

Expected: 全部通过。若浏览器核对发现问题，先修再重跑相关测试。

- [ ] **Step 5: 检查点**

记录核对结果。不要提交。
