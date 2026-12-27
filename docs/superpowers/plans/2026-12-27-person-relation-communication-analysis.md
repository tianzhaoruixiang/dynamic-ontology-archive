# 人物关系人分析与通联行为分析 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在人物本体和人物详情中支持关系人分析与通联行为分析：关系边进 Jena，通联事件进 PostgreSQL，只对齐已建档人物，分析全部放在人物详情。

**Architecture:** 本体发布固定的关系类型和通联渠道，并送进抽取清单。抽取专家额外返回 `personRelations` 与 `communications`；两端都能唯一对齐到已有人物且置信度足够时自动入库，否则进审核。关系写入两端人物的 TDB2 分区并补反向边；通联事件写入 PostgreSQL。人物详情按当前用户可见性读取 1 跳关系人、关系图、通联分页和频次 / 时段 / 对端统计。

**Tech Stack:** Java 21、Spring Boot 3.3、Jena TDB2、PostgreSQL、JUnit 5、Vue 3、Ant Design Vue、Vitest

## Global Constraints

- 交付深度：本体 + 人物详情查看 + 关系图 + 通联统计
- 数据来源：沿用现有导入，由抽取专家抽出人物关系和通联事件
- 通联含义：通联事件，渠道为 `call` / `sms` / `email` / `im`
- 关系类型：`family` / `colleague` / `classmate` / `superior` / `associate`
- 人物对齐：只挂已有人物档案；对不上的进审核，不自动新建
- 分析入口：全部放在人物详情；机构详情不加这些区块
- 可见性：沿用公开层 / 私有补充层 / `ADMIN`
- 存储：本体定义类型；关系边进 Jena；通联事件进 PostgreSQL
- 自动入库阈值沿用现有默认 `0.90`
- 人物对齐键顺序：本批次已对齐下标，然后 `schema:identifier`、`schema:email`、`schema:telephone`；仅姓名相同不自动合并
- 成功响应：`{ "code": 0, "data": ..., "message": "success" }`
- 详情对当前用户完全不可见时返回 404
- 通联列表默认每页 20 条，最大 100 条
- 主要对端最多 20 名
- 时段小时按服务器本地时区归入 `0–23`；星期按周一到周日
- 后端测试依赖本机 `platform-mocks`（`11010`）和 Testcontainers PostgreSQL
- 提交仅在用户明确要求时执行

## File Structure

- Modify: `backend/src/main/resources/ontology/schemaorg-core.ttl` — 补充 `archive:PersonRelation`、`archive:CommunicationEvent` 及类型个体
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java` — 启动时补齐分析目录；提供 `analysisCatalog()`
- Create: `backend/src/main/java/com/archive/ontology/AnalysisCatalog.java` — 关系类型与通联渠道清单
- Create: `backend/src/main/java/com/archive/store/Tdb2RelationStore.java` — 按人物 IRI 读写关系边
- Create: `backend/src/main/java/com/archive/relation/PersonRelation.java` — 关系记录
- Create: `backend/src/main/java/com/archive/relation/RelationService.java` — 写入正向 / 反向边
- Create: `backend/src/main/java/com/archive/store/PostgresCommunicationRepository.java` — 通联事件读写
- Create: `backend/src/main/java/com/archive/communication/CommunicationEvent.java` — 通联事件记录
- Create: `backend/src/main/java/com/archive/communication/CommunicationService.java` — 写入与按人物查询
- Modify: `backend/src/main/resources/db/schema.sql` — 新增 `archive_communication_event`
- Modify: `backend/src/main/java/com/archive/store/HybridStore.java` — 清空通联表
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java` — 解析、对齐、入库、审核人物关系和通联
- Modify: `backend/src/main/java/com/archive/qianxun/QianxunExtractExpert.java` — 提示要求返回新字段
- Modify: `backend/src/main/java/com/archive/extract/FallbackExtractExpert.java` — 结构化回退提示同步新字段
- Create: `backend/src/main/java/com/archive/analysis/PersonAnalysisService.java` — 可见关系人、1 跳图、通联统计
- Create: `backend/src/main/java/com/archive/analysis/PersonAnalysis.java` — 分析返回结构
- Create: `backend/src/main/java/com/archive/web/PersonAnalysisController.java` — `GET /api/archives/{iri}/analysis`
- Create: `backend/src/main/java/com/archive/analysis/AnalysisConfig.java` — Bean 装配
- Modify: `frontend/src/api/archive.ts` — 分析接口类型与请求
- Create: `frontend/src/components/RelationGraph.vue` — 1 跳 SVG 关系图
- Modify: `frontend/src/pages/ArchiveDetailPage.vue` — 人物详情增加三个分析区块
- Modify: `frontend/src/pages/ReviewPage.vue` — 审核类型显示中文
- Modify: `qianxun-mocks/server.js` — mock 返回空的 `personRelations` / `communications`，避免旧链路缺字段
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`
- Test: `backend/src/test/java/com/archive/relation/RelationServiceTest.java`
- Test: `backend/src/test/java/com/archive/communication/CommunicationServiceTest.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`
- Test: `backend/src/test/java/com/archive/analysis/PersonAnalysisServiceTest.java`
- Test: `backend/src/test/java/com/archive/web/PersonAnalysisControllerTest.java`
- Test: `frontend/src/pages/ArchiveDetailPage.spec.ts`
- Test: `frontend/src/components/RelationGraph.spec.ts`

---

### Task 1: 本体分析目录

**Files:**
- Modify: `backend/src/main/resources/ontology/schemaorg-core.ttl`
- Create: `backend/src/main/java/com/archive/ontology/AnalysisCatalog.java`
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`

**Interfaces:**
- Consumes: 现有 `OntologyService.open(HybridStore)`、`loadDefault()`、`resetToDefaultPublished()`
- Produces:
  - `AnalysisCatalog.relationTypes()` → `List<AnalysisCatalog.Term>`，代码依次为 `family`、`colleague`、`classmate`、`superior`、`associate`
  - `AnalysisCatalog.communicationChannels()` → `List<AnalysisCatalog.Term>`，代码依次为 `call`、`sms`、`email`、`im`
  - `OntologyService.analysisCatalog()` → `AnalysisCatalog`
  - `record AnalysisCatalog.Term(String code, String label, boolean directed)`

- [ ] **Step 1: Write the failing test**

在 `OntologyServiceTest` 末尾、辅助方法之前加入：

```java
@Test
void publishedOntologyExposesFixedRelationTypesAndChannels() {
    OntologyService service = hybrid.ontology;
    AnalysisCatalog catalog = service.analysisCatalog();
    assertEquals(
        List.of("family", "colleague", "classmate", "superior", "associate"),
        catalog.relationTypes().stream().map(AnalysisCatalog.Term::code).toList());
    assertEquals(
        List.of("call", "sms", "email", "im"),
        catalog.communicationChannels().stream().map(AnalysisCatalog.Term::code).toList());
    assertTrue(catalog.relationTypes().stream()
        .anyMatch(term -> "superior".equals(term.code()) && term.directed()));
    assertTrue(service.uiSchema("Person").properties().stream()
        .noneMatch(property -> property.iri().contains("PersonRelation")));
}

@Test
void existingPublishedOntologyWithoutCatalogIsRepairedOnOpen() {
    hybrid.ontology.resetToDefaultPublished();
    OntologyService reopened = OntologyService.open(hybrid.store);
    assertEquals(5, reopened.analysisCatalog().relationTypes().size());
    assertEquals(4, reopened.analysisCatalog().communicationChannels().size());
}
```

补上 import：

```java
import java.util.List;
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=OntologyServiceTest#publishedOntologyExposesFixedRelationTypesAndChannels,OntologyServiceTest#existingPublishedOntologyWithoutCatalogIsRepairedOnOpen test
```

Expected: FAIL，`analysisCatalog` 或 `AnalysisCatalog` 不存在。

- [ ] **Step 3: Write minimal implementation**

在 `schemaorg-core.ttl` 末尾追加：

```turtle
archive:PersonRelation a owl:Class .
archive:CommunicationEvent a owl:Class .

archive:family a archive:PersonRelation ; rdfs:label "亲属" .
archive:colleague a archive:PersonRelation ; rdfs:label "同事" .
archive:classmate a archive:PersonRelation ; rdfs:label "同学" .
archive:superior a archive:PersonRelation ; rdfs:label "上下级" .
archive:associate a archive:PersonRelation ; rdfs:label "其他关联" .

archive:call a archive:CommunicationEvent ; rdfs:label "通话" .
archive:sms a archive:CommunicationEvent ; rdfs:label "短信" .
archive:email a archive:CommunicationEvent ; rdfs:label "邮件" .
archive:im a archive:CommunicationEvent ; rdfs:label "即时通讯" .
```

创建 `AnalysisCatalog.java`：

```java
package com.archive.ontology;

import java.util.List;

public record AnalysisCatalog(List<Term> relationTypes, List<Term> communicationChannels) {
    public record Term(String code, String label, boolean directed) {}

    public static AnalysisCatalog defaults() {
        return new AnalysisCatalog(
            List.of(
                new Term("family", "亲属", false),
                new Term("colleague", "同事", false),
                new Term("classmate", "同学", false),
                new Term("superior", "上下级", true),
                new Term("associate", "其他关联", false)
            ),
            List.of(
                new Term("call", "通话", false),
                new Term("sms", "短信", false),
                new Term("email", "邮件", false),
                new Term("im", "即时通讯", false)
            )
        );
    }

    public boolean hasRelationType(String code) {
        return relationTypes.stream().anyMatch(term -> term.code().equals(code));
    }

    public boolean hasChannel(String code) {
        return communicationChannels.stream().anyMatch(term -> term.code().equals(code));
    }
}
```

在 `OntologyService` 中：

1. 构造函数里把 `ensureAnalysisCatalog(this.published)` 并入 `schemaOrgRepaired`。
2. 新增：

```java
public synchronized AnalysisCatalog analysisCatalog() {
    return AnalysisCatalog.defaults();
}

private boolean ensureAnalysisCatalog(Model model) {
    boolean changed = false;
    Resource relationClass = model.createResource(ARCHIVE_NS + "PersonRelation");
    Resource eventClass = model.createResource(ARCHIVE_NS + "CommunicationEvent");
    if (!model.contains(relationClass, RDF.type, OWL.Class)) {
        model.add(relationClass, RDF.type, OWL.Class);
        changed = true;
    }
    if (!model.contains(eventClass, RDF.type, OWL.Class)) {
        model.add(eventClass, RDF.type, OWL.Class);
        changed = true;
    }
    for (AnalysisCatalog.Term term : AnalysisCatalog.defaults().relationTypes()) {
        Resource node = model.createResource(ARCHIVE_NS + term.code());
        if (!model.contains(node, RDF.type, relationClass)) {
            model.add(node, RDF.type, relationClass);
            model.add(node, RDFS.label, term.label());
            changed = true;
        }
    }
    for (AnalysisCatalog.Term term : AnalysisCatalog.defaults().communicationChannels()) {
        Resource node = model.createResource(ARCHIVE_NS + term.code());
        if (!model.contains(node, RDF.type, eventClass)) {
            model.add(node, RDF.type, eventClass);
            model.add(node, RDFS.label, term.label());
            changed = true;
        }
    }
    return changed;
}
```

`analysisCatalog()` 返回固定默认清单，与规格「本轮写死、不开放管理员增删」一致。`ensureAnalysisCatalog` 只保证已发布图里有这些类和个体，避免旧库启动后缺目录。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=OntologyServiceTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行：

```bash
git add backend/src/main/resources/ontology/schemaorg-core.ttl \
  backend/src/main/java/com/archive/ontology/AnalysisCatalog.java \
  backend/src/main/java/com/archive/ontology/OntologyService.java \
  backend/src/test/java/com/archive/ontology/OntologyServiceTest.java
git commit -m "$(cat <<'EOF'
Add fixed person-relation and communication catalogs to the published ontology.

EOF
)"
```

---

### Task 2: Jena 关系边存储

**Files:**
- Create: `backend/src/main/java/com/archive/relation/PersonRelation.java`
- Create: `backend/src/main/java/com/archive/store/Tdb2RelationStore.java`
- Create: `backend/src/main/java/com/archive/relation/RelationService.java`
- Test: `backend/src/test/java/com/archive/relation/RelationServiceTest.java`

**Interfaces:**
- Consumes: `HybridStore.dataset()`、`ArchiveService.hasSubject(String)`、`OntologyService.analysisCatalog()`
- Produces:
  - `record PersonRelation(String iri, String fromIri, String toIri, String type, String layer, Long ownerUserId, double confidence, String sourceBatchId, boolean reverse)`
  - `RelationService.write(PersonRelation relation)`：写入正向边，并在对端分区写反向边
  - `RelationService.listByPerson(String personIri)` → `List<PersonRelation>`
  - 关系节点类型为 `archive:PersonRelation`，`Tdb2FactStore.replaceFacts` 不得删除这些节点

- [ ] **Step 1: Write the failing test**

创建 `RelationServiceTest.java`：

```java
package com.archive.relation;

import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelationServiceTest {
    private HybridServices hybrid;
    private RelationService relations;
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());

    @BeforeEach
    void open() {
        hybrid = HybridServices.open();
        relations = RelationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
    }

    @AfterEach
    void close() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void writeCreatesReverseEdgeOnBothPersons() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/r1", from, to, "colleague", "public", null, 0.96, "batch-1", false));

        List<PersonRelation> fromEdges = relations.listByPerson(from);
        List<PersonRelation> toEdges = relations.listByPerson(to);
        assertEquals(1, fromEdges.size());
        assertEquals(to, fromEdges.get(0).toIri());
        assertEquals("colleague", fromEdges.get(0).type());
        assertEquals(1, toEdges.size());
        assertEquals(from, toEdges.get(0).toIri());
        assertTrue(toEdges.get(0).reverse());
    }

    @Test
    void rewritingPersonFactsDoesNotDropRelations() {
        ArchiveService archives = hybrid.archives;
        String from = archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String to = archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        relations.write(new PersonRelation(
            "https://archive.local/id/relation/r2", from, to, "family", "public", null, 0.99, "batch-2", false));
        archives.putPublic(from, Map.of("https://schema.org/jobTitle", "分析员"), zhangsan);
        assertEquals(1, relations.listByPerson(from).size());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=RelationServiceTest test
```

Expected: FAIL，`RelationService` 不存在。

- [ ] **Step 3: Write minimal implementation**

`PersonRelation.java`：

```java
package com.archive.relation;

public record PersonRelation(
        String iri,
        String fromIri,
        String toIri,
        String type,
        String layer,
        Long ownerUserId,
        double confidence,
        String sourceBatchId,
        boolean reverse) {
}
```

`Tdb2RelationStore` 关键方法：

```java
public void upsert(PersonRelation relation) {
    dataset.executeWrite(() -> write(relation));
}

public List<PersonRelation> listByPerson(String personIri) {
    List<PersonRelation> relations = new ArrayList<>();
    dataset.executeRead(() -> {
        Model model = dataset.getNamedModel(Tdb2FactStore.subjectGraph(personIri));
        model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "PersonRelation"))
            .forEachRemaining(stmt -> relations.add(toRelation(stmt.getSubject())));
    });
    return relations;
}
```

写入时在人物分区图创建 `relation.iri()` 资源，类型为 `archive:PersonRelation`，并写入 `from`、`to`、`relationType`、`layer`、`ownerUserId`、`confidence`、`sourceBatchId`、`reverse`。覆盖前先 `model.removeAll(resource, null, null)`。

`RelationService.write`：

```java
public void write(PersonRelation relation) {
    if (!archives.hasSubject(relation.fromIri()) || !archives.hasSubject(relation.toIri())) {
        throw new IllegalArgumentException("relation endpoints must be existing persons");
    }
    if (!ontology.analysisCatalog().hasRelationType(relation.type())) {
        throw new IllegalArgumentException("unknown relation type");
    }
    String iri = relation.iri() == null || relation.iri().isBlank()
        ? "https://archive.local/id/relation/" + UUID.randomUUID()
        : relation.iri();
    PersonRelation forward = new PersonRelation(
        iri, relation.fromIri(), relation.toIri(), relation.type(), relation.layer(),
        relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), false);
    PersonRelation reverse = new PersonRelation(
        iri + "#reverse", relation.toIri(), relation.fromIri(), relation.type(), relation.layer(),
        relation.ownerUserId(), relation.confidence(), relation.sourceBatchId(), true);
    store.upsert(forward);
    store.upsert(reverse);
}
```

`Tdb2FactStore.writeFacts` 已只删除 `archive:Fact` 节点和人物主体上的非标签谓词。关系必须作为独立 `archive:PersonRelation` 节点保存，不要把关系谓词写到人物主体上。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=RelationServiceTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 3: PostgreSQL 通联事件存储

**Files:**
- Modify: `backend/src/main/resources/db/schema.sql`
- Modify: `backend/src/main/java/com/archive/store/HybridStore.java`
- Create: `backend/src/main/java/com/archive/communication/CommunicationEvent.java`
- Create: `backend/src/main/java/com/archive/store/PostgresCommunicationRepository.java`
- Create: `backend/src/main/java/com/archive/communication/CommunicationService.java`
- Test: `backend/src/test/java/com/archive/communication/CommunicationServiceTest.java`

**Interfaces:**
- Consumes: `HybridStore.jdbc()`、`OntologyService.analysisCatalog()`、`ArchiveService.hasSubject(String)`
- Produces:
  - `record CommunicationEvent(String id, String subjectIri, String peerIri, String channel, Instant occurredAt, String direction, Integer durationSeconds, Integer size, String layer, Long ownerUserId, double confidence, String sourceBatchId)`
  - `CommunicationService.write(CommunicationEvent event)`
  - `CommunicationService.listByPerson(String personIri)` → `List<CommunicationEvent>`，主体或对端命中都返回，按 `occurredAt` 倒序

- [ ] **Step 1: Write the failing test**

```java
package com.archive.communication;

import com.archive.platform.CurrentUser;
import com.archive.store.HybridServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CommunicationServiceTest {
    private HybridServices hybrid;
    private CommunicationService communications;
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());

    @BeforeEach
    void open() {
        hybrid = HybridServices.open();
        communications = CommunicationService.open(hybrid.store, hybrid.archives, hybrid.ontology);
    }

    @AfterEach
    void close() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void eventIsVisibleFromBothSubjectAndPeer() {
        String subject = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), zhangsan);
        String peer = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), zhangsan);
        communications.write(new CommunicationEvent(
            "evt-1", subject, peer, "call", Instant.parse("2026-12-01T02:15:00Z"),
            "outbound", 42, null, "public", null, 0.97, "batch-1"));

        assertEquals(1, communications.listByPerson(subject).size());
        assertEquals(1, communications.listByPerson(peer).size());
        assertEquals("call", communications.listByPerson(peer).get(0).channel());
        assertEquals(subject, communications.listByPerson(peer).get(0).subjectIri());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=CommunicationServiceTest test
```

Expected: FAIL，`CommunicationService` 不存在。

- [ ] **Step 3: Write minimal implementation**

在 `schema.sql` 末尾追加：

```sql
CREATE TABLE IF NOT EXISTS archive_communication_event (
  id TEXT PRIMARY KEY,
  subject_iri TEXT NOT NULL,
  peer_iri TEXT NOT NULL,
  channel TEXT NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  direction TEXT NOT NULL,
  duration_seconds INTEGER,
  size INTEGER,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  confidence DOUBLE PRECISION NOT NULL,
  source_batch_id TEXT
);
CREATE INDEX IF NOT EXISTS idx_communication_subject
  ON archive_communication_event (subject_iri, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_communication_peer
  ON archive_communication_event (peer_iri, occurred_at DESC);
```

`HybridStore.BUSINESS_TABLES` 增加 `"archive_communication_event"`，放在 `archive_subject` 之前，保证 `TRUNCATE ... CASCADE` 能清掉测试数据。

`CommunicationService.write` 校验两端人物存在、渠道属于目录、`occurredAt` 非空、`direction` 为 `inbound` / `outbound` / `unknown`。`listByPerson` 查询 `subject_iri = ? OR peer_iri = ?`。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=CommunicationServiceTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 4: 抽取人物关系

**Files:**
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractConfig.java`
- Modify: `backend/src/main/java/com/archive/qianxun/QianxunExtractExpert.java`
- Modify: `backend/src/main/java/com/archive/extract/FallbackExtractExpert.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: `RelationService.write(PersonRelation)`、`ArchiveService.findIrisByProperty(...)`、`OntologyService.analysisCatalog()`
- Produces:
  - 专家 JSON 可含 `personRelations`
  - 缺省该字段时按空数组处理
  - 自动入库写入 Jena 正向 / 反向边
  - 对不上、类型未知或低置信度进入审核，类型名为 `PersonRelation`
  - `publishedPropertyList()` 之外，抽取提示增加 `relationTypes` 与 `communicationChannels`

- [ ] **Step 1: Write the failing test**

在 `ExtractServiceTest` 增加辅助方法，使 `ExtractService.open(...)` 能注入 `RelationService`。然后加入：

```java
@Test
void alignedColleagueRelationIsWrittenToBothPersons() {
    ArchiveService archives = hybrid.archives;
    CurrentUser user = importer();
    String left = archives.create("Person", Map.of(
        "https://schema.org/name", "甲",
        "https://schema.org/email", "jia@example.com"), user);
    String right = archives.create("Person", Map.of(
        "https://schema.org/name", "乙",
        "https://schema.org/email", "yi@example.com"), user);
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[
          {"properties":[
            {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
            {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
          ]},
          {"properties":[
            {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
            {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
          ]}
        ],"organizations":[],"relations":[],
        "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"colleague","confidence":0.96,"evidence":"同事"}],
        "communications":[],"unaligned":[]}
        """);
    extract.importStructured(List.of(Map.of("text", "甲与乙是同事")), "private", user);
    RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
    assertEquals(1, relations.listByPerson(left).size());
    assertEquals(1, relations.listByPerson(right).size());
}

@Test
void unmatchedPersonRelationGoesToReviewAndDoesNotCreatePerson() {
    ArchiveService archives = hybrid.archives;
    CurrentUser user = importer();
    archives.create("Person", Map.of(
        "https://schema.org/name", "甲",
        "https://schema.org/email", "jia@example.com"), user);
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[{"properties":[
            {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
            {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
        ]}],"organizations":[],"relations":[],
        "personRelations":[{"fromPersonIndex":0,"toIdentity":{"email":"nobody@example.com"},"type":"family","confidence":0.96,"evidence":"亲属"}],
        "communications":[],"unaligned":[]}
        """);
    ExtractResult result = extract.importStructured(List.of(Map.of("text", "甲的亲属")), "private", user);
    assertTrue(result.pendingReview() >= 1);
    assertTrue(extract.listReviews(reviewer()).stream()
        .anyMatch(review -> "PersonRelation".equals(review.type()) && "pending".equals(review.status())));
    assertEquals(1, archives.findIrisByProperty("Person", "https://schema.org/email", "jia@example.com", user).size());
}

@Test
void missingPersonRelationsFieldKeepsLegacyIngest() {
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[{"properties":[
          {"iri":"https://schema.org/name","value":"丙","confidence":0.99,"evidence":"丙"},
          {"iri":"https://schema.org/email","value":"bing@example.com","confidence":0.99,"evidence":"mail"}
        ]}],"organizations":[],"relations":[],"unaligned":[]}
        """);
    ExtractResult result = extract.importStructured(List.of(Map.of("text", "丙 bing@example.com")), "private", importer());
    assertEquals(1, result.ingested());
}
```

在 `ExtractServiceTest` 增加：

```java
private ExtractService extractWithCatalog(ExtractExpert expert) {
    return ExtractService.open(hybrid.ontology, hybrid.archives, expert, hybrid.store);
}

private static CurrentUser reviewer() {
    return new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
}
```

`ExtractService.open(...)` 必须在内部用 `hybrid.store` 创建 `RelationService` 和后续的 `CommunicationService`。`importer()` 沿用该测试类已有方法。

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest#alignedColleagueRelationIsWrittenToBothPersons,ExtractServiceTest#unmatchedPersonRelationGoesToReviewAndDoesNotCreatePerson,ExtractServiceTest#missingPersonRelationsFieldKeepsLegacyIngest test
```

Expected: FAIL，关系未被写入或审核类型不存在。

- [ ] **Step 3: Write minimal implementation**

1. `parseExpertJson` 在缺少 `personRelations` 时当作空数组；不要把该字段加入必填结构。
2. 读取每项的 `fromPersonIndex`、`toPersonIndex`、`fromIdentity`、`toIdentity`、`type`、`confidence`、`evidence`。
3. 对齐：先用本批次 `personIris` 下标；否则用身份对象的 `identifier`、`email`、`telephone` 调 `findIrisByProperty`。0 个或多个匹配都进审核。
4. `type` 不在目录、置信度 `< threshold`、任一对不齐：`enqueueReview(..., "PersonRelation", ...)`。
5. 成功则 `relationService.write(...)`，`layer` 与导入层一致；私有层 `ownerUserId` 为导入者。
6. `ingestParsed` 在机构关系之后调用 `ingestPersonRelations`。空人物且空机构且空 unaligned 的失败规则保持不变；仅有 `personRelations` 但没有人物时，关系进审核。
7. `QianxunExtractExpert` 与 `FallbackExtractExpert` 的 output 说明改为必须返回 `persons`、`organizations`、`relations`、`personRelations`、`communications`、`unaligned`。
8. `ExtractService` 构造时接入 `RelationService`；`ExtractConfig` 创建该服务。测试用 `ExtractService.open` 同步创建。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest test
```

Expected: PASS，原有抽取测试仍通过。

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 5: 抽取通联事件

**Files:**
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: `CommunicationService.write(CommunicationEvent)`、Task 4 的人物对齐
- Produces:
  - 专家 JSON 可含 `communications`
  - 缺渠道或缺 `occurredAt`、未知渠道、对不上人物、低置信度 → 审核类型 `Communication`
  - 成功写入 PostgreSQL，双方详情可查

- [ ] **Step 1: Write the failing test**

```java
@Test
void alignedCallEventIsStoredForBothPersons() {
    ArchiveService archives = hybrid.archives;
    CurrentUser user = importer();
    String left = archives.create("Person", Map.of(
        "https://schema.org/name", "甲",
        "https://schema.org/telephone", "13800000001"), user);
    String right = archives.create("Person", Map.of(
        "https://schema.org/name", "乙",
        "https://schema.org/telephone", "13800000002"), user);
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[
          {"properties":[
            {"iri":"https://schema.org/name","value":"甲","confidence":0.99,"evidence":"甲"},
            {"iri":"https://schema.org/telephone","value":"13800000001","confidence":0.99,"evidence":"tel"}
          ]},
          {"properties":[
            {"iri":"https://schema.org/name","value":"乙","confidence":0.99,"evidence":"乙"},
            {"iri":"https://schema.org/telephone","value":"13800000002","confidence":0.99,"evidence":"tel"}
          ]}
        ],"organizations":[],"relations":[],"personRelations":[],
        "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"call","occurredAt":"2026-12-01T10:15:00Z","direction":"outbound","durationSeconds":42,"confidence":0.97,"evidence":"通话"}],
        "unaligned":[]}
        """);
    extract.importStructured(List.of(Map.of("text", "甲给乙打电话")), "private", user);
    CommunicationService communications = CommunicationService.open(hybrid.store, archives, hybrid.ontology);
    assertEquals(1, communications.listByPerson(left).size());
    assertEquals(1, communications.listByPerson(right).size());
}

@Test
void communicationMissingTimeGoesToReview() {
    ArchiveService archives = hybrid.archives;
    CurrentUser user = importer();
    archives.create("Person", Map.of(
        "https://schema.org/name", "甲",
        "https://schema.org/email", "jia@example.com"), user);
    archives.create("Person", Map.of(
        "https://schema.org/name", "乙",
        "https://schema.org/email", "yi@example.com"), user);
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[
          {"properties":[
            {"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}
          ]},
          {"properties":[
            {"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}
          ]}
        ],"organizations":[],"relations":[],"personRelations":[],
        "communications":[{"subjectPersonIndex":0,"peerPersonIndex":1,"channel":"sms","confidence":0.97,"evidence":"短信"}],
        "unaligned":[]}
        """);
    extract.importStructured(List.of(Map.of("text", "甲给乙发短信")), "private", user);
    assertTrue(extract.listReviews(reviewer()).stream()
        .anyMatch(review -> "Communication".equals(review.type()) && "pending".equals(review.status())));
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest#alignedCallEventIsStoredForBothPersons,ExtractServiceTest#communicationMissingTimeGoesToReview test
```

Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

解析 `communications`：`subjectPersonIndex`、`peerPersonIndex`、`subjectIdentity`、`peerIdentity`、`channel`、`occurredAt`、`direction`、`durationSeconds`、`size`、`confidence`、`evidence`。`occurredAt` 用 `Instant.parse`。`direction` 缺省为 `unknown`。对齐规则与人物关系相同。写入 `CommunicationService.write`。缺字段时 `personRelations` / `communications` 都按空数组。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 6: 审核通过人物关系与通联

**Files:**
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: 现有 `ExtractService.approve(String id, CurrentUser reviewer)`、`ingestCandidate(...)`
- Produces: 审核类型 `PersonRelation`、`Communication` 可通过并写入对应存储；驳回不写档案

- [ ] **Step 1: Write the failing test**

```java
@Test
void approvingPersonRelationReviewWritesBothSides() {
    ArchiveService archives = hybrid.archives;
    CurrentUser user = importer();
    String left = archives.create("Person", Map.of(
        "https://schema.org/name", "甲",
        "https://schema.org/email", "jia@example.com"), user);
    String right = archives.create("Person", Map.of(
        "https://schema.org/name", "乙",
        "https://schema.org/email", "yi@example.com"), user);
    ExtractService extract = extractWithCatalog(request -> """
        {"persons":[
          {"properties":[{"iri":"https://schema.org/email","value":"jia@example.com","confidence":0.99,"evidence":"mail"}]},
          {"properties":[{"iri":"https://schema.org/email","value":"yi@example.com","confidence":0.99,"evidence":"mail"}]}
        ],"organizations":[],"relations":[],
        "personRelations":[{"fromPersonIndex":0,"toPersonIndex":1,"type":"classmate","confidence":0.40,"evidence":"同学"}],
        "communications":[],"unaligned":[]}
        """);
    extract.importStructured(List.of(Map.of("text", "甲乙同学")), "private", user);
    ExtractReview review = extract.listReviews(reviewer()).stream()
        .filter(item -> "PersonRelation".equals(item.type()) && "pending".equals(item.status()))
        .findFirst()
        .orElseThrow();
    extract.approve(review.id(), reviewer());
    RelationService relations = RelationService.open(hybrid.store, archives, hybrid.ontology);
    assertEquals(1, relations.listByPerson(left).size());
    assertEquals(1, relations.listByPerson(right).size());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest#approvingPersonRelationReviewWritesBothSides test
```

Expected: FAIL，`approve` 仍按人物 / 机构候选处理。

- [ ] **Step 3: Write minimal implementation**

在 `ingestCandidate` 中：

- `PersonRelation`：读取 `fromIri`、`toIri`、`type`；若 IRI 为空则再按身份或下标解析。两端都必须是已有人物。调用 `relationService.write`。
- `Communication`：读取主体、对端、渠道、时间、方向、时长、篇幅，调用 `communicationService.write`。

审核候选人在入队时写入已解析到的 IRI；未解析到则保留 identity，待审核人确认。本轮审核通过仍要求两端最终都有人物 IRI，不在审核通过时新建人物。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 7: 人物分析查询与可见性

**Files:**
- Create: `backend/src/main/java/com/archive/analysis/PersonAnalysis.java`
- Create: `backend/src/main/java/com/archive/analysis/PersonAnalysisService.java`
- Create: `backend/src/main/java/com/archive/analysis/AnalysisConfig.java`
- Create: `backend/src/main/java/com/archive/web/PersonAnalysisController.java`
- Test: `backend/src/test/java/com/archive/analysis/PersonAnalysisServiceTest.java`
- Test: `backend/src/test/java/com/archive/web/PersonAnalysisControllerTest.java`

**Interfaces:**
- Consumes: `ArchiveService.getVisible(String, CurrentUser)`、`RelationService.listByPerson`、`CommunicationService.listByPerson`
- Produces:
  - `PersonAnalysisService.analyze(String personIri, CurrentUser user, int page, int size)` → `PersonAnalysis`
  - `GET /api/archives/{iri}/analysis?page=1&size=20`
  - 返回字段：`relatedPersons`、`graph.nodes`、`graph.edges`、`communications.items`、`communications.total`、`stats.byChannel`、`stats.callDurationSeconds`、`stats.byHour`、`stats.byWeekday`、`stats.topPeers`
  - 对端不可见则整条隐藏
  - `ADMIN` 查看他人私有关系 / 通联时复用 `ArchiveService.getVisible` 已有审计；若分析读取了他人私有事件而详情审计未覆盖该 owner，补写同样的审计记录

- [ ] **Step 1: Write the failing test**

`PersonAnalysisServiceTest`：

```java
@Test
void ordinaryUserDoesNotSeeOthersPrivateRelationOrCommunication() {
    CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
    CurrentUser other = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of());
    String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
    String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
    relations.write(new PersonRelation(
        "https://archive.local/id/relation/priv", left, right, "associate", "private", 2L, 0.99, "b", false));
    communications.write(new CommunicationEvent(
        "evt-priv", left, right, "im", Instant.parse("2026-12-02T01:00:00Z"),
        "unknown", null, 12, "private", 2L, 0.99, "b"));

    PersonAnalysis visibleToOwner = analysis.analyze(left, owner, 1, 20);
    PersonAnalysis visibleToOther = analysis.analyze(left, other, 1, 20);
    assertEquals(1, visibleToOwner.relatedPersons().size());
    assertEquals(1, visibleToOwner.communications().total());
    assertEquals(0, visibleToOther.relatedPersons().size());
    assertEquals(0, visibleToOther.communications().total());
}

@Test
void statsCountVisibleCallsByChannelHourAndPeer() {
    CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
    String left = hybrid.archives.create("Person", Map.of("https://schema.org/name", "甲"), owner);
    String right = hybrid.archives.create("Person", Map.of("https://schema.org/name", "乙"), owner);
    communications.write(new CommunicationEvent(
        "evt-pub", left, right, "call", Instant.parse("2026-12-02T01:00:00Z"),
        "outbound", 30, null, "public", null, 0.99, "b"));
    PersonAnalysis result = analysis.analyze(left, owner, 1, 20);
    assertEquals(1, result.stats().byChannel().get("call"));
    assertEquals(30, result.stats().callDurationSeconds());
    assertEquals(1, result.stats().topPeers().get(0).count());
    assertEquals(1, result.graph().edges().size());
}
```

`PersonAnalysisControllerTest`：

```java
@SpringBootTest
@AutoConfigureMockMvc
class PersonAnalysisControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @Autowired ArchiveService archiveService;

    @Test
    void analysisRequiresLogin() throws Exception {
        mvc.perform(get("/api/person-analysis").param("iri", "https://archive.local/id/person/missing"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void loggedInUserCanReadPersonAnalysis() throws Exception {
        CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));
        String iri = archiveService.create("Person", Map.of("https://schema.org/name", "分析人物"), admin);
        mvc.perform(get("/api/person-analysis")
                .param("iri", iri)
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.relatedPersons").isArray())
            .andExpect(jsonPath("$.data.graph.nodes").isArray())
            .andExpect(jsonPath("$.data.stats.byChannel").exists());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=PersonAnalysisServiceTest,PersonAnalysisControllerTest test
```

Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

`PersonAnalysisService.analyze`：

1. 调用 `archiveService.getVisible(personIri, user)`；不可见则沿用现有 404 异常。
2. 若主体不是 `Person`，返回空分析，不报错。
3. 读取关系边。对端必须 `getVisible` 成功；关系 `layer=private` 时，普通用户仅当 `ownerUserId` 等于本人可见，`ADMIN` 可见全部。
4. 读取通联事件，同样过滤层和对端可见性。
5. `relatedPersons`：对端 IRI、显示名、类型、方向标签、来源层。上下级：当前人物是 `from` 且 `reverse=false` 时对端为下级，否则为上级。
6. 图：中心节点 + 可见对端。有人物关系用关系边；仅有通联则加 `kind=communication` 的边，`channel` 取该对端出现次数最多的渠道。
7. 统计只基于过滤后的事件。`byHour` 用 `ZoneId.systemDefault()`。`byWeekday` 用 `DayOfWeek`，周一为 1。
8. 通联列表按时间倒序分页，`size` 上限 100。

控制器路径必须写在 `/api/archives/**` 详情接口之外，使用：

```java
@GetMapping("/api/person-analysis")
@RequirePermission("archive:read")
public Map<String, Object> analysis(@RequestParam String iri,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size,
        HttpServletRequest request)
```

规格要求按人物 IRI 读取分析数据。为避免与现有 `/api/archives/**` 通配冲突，使用 `/api/person-analysis?iri=`。前端按这个路径调用。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd backend && mvn -Dtest=PersonAnalysisServiceTest,PersonAnalysisControllerTest test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 8: 人物详情分析界面

**Files:**
- Modify: `frontend/src/api/archive.ts`
- Create: `frontend/src/components/RelationGraph.vue`
- Create: `frontend/src/components/RelationGraph.spec.ts`
- Modify: `frontend/src/pages/ArchiveDetailPage.vue`
- Modify: `frontend/src/pages/ArchiveDetailPage.spec.ts`
- Modify: `frontend/src/pages/ReviewPage.vue`

**Interfaces:**
- Consumes: `GET /api/person-analysis?iri=&page=&size=`
- Produces: 人物详情展示关系人、关系图、通联列表和统计；机构详情不请求该接口

- [ ] **Step 1: Write the failing test**

`RelationGraph.spec.ts`：

```ts
import { mount } from '@vue/test-utils'
import RelationGraph from './RelationGraph.vue'

test('renders center person and one-hop colleague edge', () => {
  const wrapper = mount(RelationGraph, {
    props: {
      nodes: [
        { iri: 'p1', label: '甲', center: true },
        { iri: 'p2', label: '乙', center: false }
      ],
      edges: [{ from: 'p1', to: 'p2', label: '同事', kind: 'relation' }]
    }
  })
  expect(wrapper.text()).toContain('甲')
  expect(wrapper.text()).toContain('乙')
  expect(wrapper.text()).toContain('同事')
})
```

`ArchiveDetailPage.spec.ts` 增加：人物详情在 schema 与档案加载成功后请求 `/api/person-analysis`，页面出现「关系人」「关系图」「通联行为」；机构详情不出现这三块。沿用该文件现有 fetch stub，给分析接口返回：

```json
{
  "relatedPersons": [{ "iri": "https://archive.local/id/person/2", "name": "乙", "type": "colleague", "typeLabel": "同事", "directionLabel": "", "layer": "public" }],
  "graph": {
    "nodes": [
      { "iri": "https://archive.local/id/person/1", "label": "甲", "center": true },
      { "iri": "https://archive.local/id/person/2", "label": "乙", "center": false }
    ],
    "edges": [{ "from": "https://archive.local/id/person/1", "to": "https://archive.local/id/person/2", "label": "同事", "kind": "relation" }]
  },
  "communications": { "items": [], "total": 0, "page": 1, "size": 20 },
  "stats": { "byChannel": { "call": 0, "sms": 0, "email": 0, "im": 0 }, "callDurationSeconds": 0, "byHour": [], "byWeekday": [], "topPeers": [] },
  "statsError": null
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd frontend && npm test -- src/components/RelationGraph.spec.ts src/pages/ArchiveDetailPage.spec.ts
```

Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

`archive.ts` 增加 `PersonAnalysis` 类型和：

```ts
export function fetchPersonAnalysis(iri: string, page = 1, size = 20): Promise<PersonAnalysis> {
  return request<PersonAnalysis>(
    `/api/person-analysis?iri=${encodeURIComponent(iri)}&page=${page}&size=${size}`
  )
}
```

`RelationGraph.vue` 用 SVG：中心节点居中，其余节点均匀分布在圆周上，边为直线并标注 `label`。点击非中心节点 `emit('select', iri)`。

`ArchiveDetailPage.vue`：当 `archive.type === 'Person'` 时加载分析数据，在标签区块前插入三个 `layer-card`。关系人姓名和主要对端链到 `/archives/{iri}`。通联区分页切换时重新请求。`statsError` 有值时只在通联分析区显示失败，其他区块仍渲染。机构详情保持原样。

`ReviewPage.vue` 把类型列映射为：`PersonRelation` → `人物关系`，`Communication` → `通联事件`，其余保持原值。

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
cd frontend && npm test
```

Expected: PASS

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

### Task 9: 抽取提示、mock 与回归

**Files:**
- Modify: `qianxun-mocks/server.js`
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: Task 4–7 的抽取与分析接口
- Produces: mock 专家 JSON 含空数组 `personRelations`、`communications`；抽取提示携带目录；旧结构化导入不被新字段破坏

- [ ] **Step 1: Write the failing test**

```java
@Test
void extractPromptIncludesRelationTypesAndChannels() {
    List<ExtractCall> captured = new ArrayList<>();
    ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
        captured.add(request);
        return """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"丁","confidence":0.99,"evidence":"丁"},
              {"iri":"https://schema.org/email","value":"ding@example.com","confidence":0.99,"evidence":"mail"}
            ]}],"organizations":[],"relations":[],"unaligned":[]}
            """;
    }, hybrid.store);
    extract.importStructured(List.of(Map.of("text", "丁 ding@example.com")), "private", importer());
    assertEquals(1, captured.size());
    assertTrue(captured.get(0).relationTypes().stream().anyMatch(item -> "colleague".equals(item.get("code"))));
    assertTrue(captured.get(0).communicationChannels().stream().anyMatch(item -> "call".equals(item.get("code"))));
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd backend && mvn -Dtest=ExtractServiceTest#extractPromptIncludesRelationTypesAndChannels test
```

Expected: FAIL，调用对象还没有目录字段。

- [ ] **Step 3: Write minimal implementation**

1. 把 `ExtractCall` 扩成：

```java
public record ExtractCall(
    long userId,
    String sourceKind,
    String payload,
    String fileName,
    String fileId,
    List<Map<String, Object>> properties,
    List<Map<String, Object>> relationTypes,
    List<Map<String, Object>> communicationChannels
) {
}
```
2. `callExpert` 从 `ontologyService.analysisCatalog()` 填入这两份清单。
3. `QianxunExtractExpert` 把它们写入 prompt。
4. `qianxun-mocks/server.js` 的 `extractFromPrompt` 返回值增加 `personRelations: []`、`communications: []`。
5. 更新所有 `new ExtractCall(...)` 调用点。

- [ ] **Step 4: Run full verification**

Run:

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend && mvn test
cd ../frontend && npm test
```

Expected: 后端与前端测试全部 PASS。若 `CoreFlowIT` 因 mock 未返回新字段失败，确认解析把缺省字段当空数组后重跑：

```bash
cd backend && mvn -Dtest=CoreFlowIT test
```

- [ ] **Step 5: Commit**

仅在用户明确要求时执行。

---

## Spec Coverage

| 规格项 | 任务 |
|---|---|
| 本体补充关系类、通联类、固定类型 | Task 1 |
| 关系进 Jena 并补反向边 | Task 2、Task 4 |
| 通联进 PostgreSQL，双方可查 | Task 3、Task 5 |
| 抽取新字段、对齐、自动入库、缺字段兼容 | Task 4、Task 5、Task 9 |
| 审核人物关系 / 通联事件 | Task 6、Task 8 |
| 详情关系人、1 跳图、通联列表与统计 | Task 7、Task 8 |
| 可见性、对端隐藏、ADMIN | Task 7 |
| 专家提示与 mock | Task 9 |
| 不自动新建人物、不做手工维护、不做机构分析 | Task 4、Task 8 |

## Self-Review Notes

- 分析接口使用 `/api/person-analysis?iri=`，避开现有 `/api/archives/**` 通配；行为仍是按人物 IRI 读取可见分析数据。
- 旧库已发布本体通过 `ensureAnalysisCatalog` 补齐，不依赖手工重置。
- 关系节点不写在人物主体谓词上，避免 `Tdb2FactStore.replaceFacts` 清掉关系。
