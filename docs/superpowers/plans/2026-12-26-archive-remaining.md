# 档案剩余能力 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在已完成的档案底座上，补齐设计规格第一期剩余能力，使系统可在本地运行，并通过核心流程自动化测试。

**Architecture:** 继续沿用现有 Spring Boot + Vue 3 结构。运行时把本体、档案、标签、任务落到本地文件/嵌入式库，测试继续可用内存实现。检索用可分页的本地投影，接口按规格过滤可见性。千寻专家通过可配置 `hermes_profile` 调用；本地提供 Qianxun mock，专家失败不降级。

**Tech Stack:** Java 21、Spring Boot 3.3、Jena TDB2、嵌入式 H2 或本地文件库、Vue 3、Ant Design Vue、platform-mocks:11010、本地 Qianxun mock

## Global Constraints

- 场景：人物与组织机构情报 / 知识库
- 部署：组织级，多用户、多角色
- 本体：OWL/RDF，推理，一致性检查，语义互操作
- 技术栈：后端 Java；前端 Vue 3 + Ant Design Vue
- 档案展示：模式驱动。本体发布后，详情、编辑、列表和检索条件自动跟随属性变化
- 身份平台：已有用户平台；本地对照 `platform-mocks`
- 第一期模型：人物复用 Schema.org Person，组织机构复用 Schema.org Organization
- 本地档案命名空间：`https://archive.local/ontology/archive#`
- Schema.org 命名空间：`https://schema.org/`
- 成功响应：`{ "code": 0, "data": ..., "message": "success" }`
- TGT 失效：`code=401`
- 人物实例 IRI：`https://archive.local/id/person/{uuid}`
- 组织机构实例 IRI：`https://archive.local/id/org/{uuid}`
- 抽取/打标/本体建议/审核辅助全部走千寻专家；失败不改走本地规则或通用模型
- 新标签默认仅创建者可见；`ADMIN` 可见全部标签和全部私有补充层
- 自动入库与自动打标默认置信度阈值 `0.90`
- 列表和检索必须分页，默认每页 20 条，最大 100 条
- 本地依赖：`platform-mocks` 端口 `11010`

## File Structure

- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java` — 5.4 修改/停用、版本持久化
- Modify: `backend/src/main/java/com/archive/archive/ArchiveService.java` — 持久化、分页列表
- Create: `backend/src/main/java/com/archive/tag/**` — 标签定义、授权、可见性
- Create: `backend/src/main/java/com/archive/qianxun/**` — 千寻客户端
- Create: `backend/src/main/java/com/archive/extract/**` — 抽取、对齐、审核、批次
- Create: `backend/src/main/java/com/archive/search/**` — 检索投影与分页
- Create: `backend/src/main/java/com/archive/agent/**` — 打标、本体建议、审核辅助
- Create: `qianxun-mocks/**` — 本地专家 mock
- Modify: `frontend/src/**` — 标签、导入、审核、检索、智能体页面
- Create: `scripts/start-local.sh`、`README.md`
- Test: `backend/src/test/java/com/archive/**`、`frontend/src/**/*.spec.ts`

---

### Task 1: 本地持久化与本体 5.4 维护

**Files:**
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Modify: `backend/src/main/java/com/archive/archive/ArchiveService.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/main/java/com/archive/web/OntologyController.java`
- Modify: `frontend/src/pages/OntologyAdminPage.vue`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`
- Test: `backend/src/test/java/com/archive/archive/ArchivePersistenceTest.java`

**Interfaces:**
- Consumes: 现有 `OntologyService`、`ArchiveService`
- Produces:
  - `OntologyService.updateProperty(String iri, Map<String,Object> patch)` 修改显示名/分组/排序/展示开关
  - `OntologyService.deprecateProperty(String iri)`
  - 运行时 `archive.storage=file`，数据目录 `./data`，重启后档案和已发布扩展仍在
  - 测试默认仍可用 `inMemory()` / `loadDefault()`

- [ ] **Step 1: Write the failing test**

```java
@Test
void publishedLocalPropertySurvivesReload() {
    Path dir = Files.createTempDirectory("archive-onto");
    OntologyService first = OntologyService.persistent(dir);
    first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
    first.publish();
    OntologyService second = OntologyService.persistent(dir);
    assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
}

@Test
void deprecateHidesPropertyFromEditSchemaButKeepsHistoryFlag() {
    OntologyService service = OntologyService.loadDefault();
    service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
    service.publish();
    service.deprecateProperty("https://archive.local/ontology/archive#riskLevel");
    service.publish();
    UiProperty prop = service.uiSchema("Person").properties().stream()
        .filter(p -> p.iri().endsWith("riskLevel")).findFirst().orElseThrow();
    assertTrue(prop.deprecated());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=OntologyServiceTest,ArchivePersistenceTest test`
Expected: FAIL，持久化或停用 API 不存在

- [ ] **Step 3: Write minimal implementation**

把已发布本体写到 `data/ontology/`。`ArchiveService` 在 `archive.storage=file` 时把主体、事实、审计写到 `data/archives.json` 或 TDB2。提供：

- `PATCH /api/ontology/properties` 修改展示信息
- `POST /api/ontology/properties/deprecate`

本体管理页增加修改显示名/分组/排序和停用。`schema:name` 创建时必填。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend frontend
git commit -m "feat: persist ontology archives and support property deprecate"
```

---

### Task 2: 标签与可见性授权

**Files:**
- Create: `backend/src/main/java/com/archive/tag/TagService.java`
- Create: `backend/src/main/java/com/archive/web/TagController.java`
- Create: `frontend/src/pages/TagAdminPage.vue`
- Modify: `frontend/src/pages/ArchiveDetailPage.vue`
- Test: `backend/src/test/java/com/archive/tag/TagServiceTest.java`

**Interfaces:**
- Consumes: `CurrentUser`、`ArchiveService.getVisible`
- Produces:
  - `TagService.create(String name, CurrentUser user): Tag`
  - `TagService.grant(String tagId, String subjectType, String subjectId, CurrentUser user)`
  - `TagService.tagArchive(String archiveIri, String tagId, String layer, CurrentUser user)`
  - `TagService.visibleTags(String archiveIri, CurrentUser user): List<Tag>`
  - 新标签默认仅创建者可见；`ADMIN` 可见全部
  - 未授权用户在详情和按标签检索中看不到该标签

- [ ] **Step 1: Write the failing test**

```java
@Test
void newTagIsOwnerOnlyUntilGranted() {
    TagService tags = TagService.inMemory();
    CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read"));
    CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read"));
    Tag tag = tags.create("重点关注", zhangsan);
    assertTrue(tags.canSee(tag.id(), zhangsan));
    assertFalse(tags.canSee(tag.id(), lisi));
    tags.grant(tag.id(), "user", "3", zhangsan);
    assertTrue(tags.canSee(tag.id(), lisi));
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=TagServiceTest test`
Expected: FAIL，`TagService` 不存在

- [ ] **Step 3: Write minimal implementation**

实现标签创建、授权给用户/部门/角色、给可见档案层打标、按用户过滤详情标签。HTTP：

- `POST /api/tags`
- `POST /api/tags/{id}/grants`
- `POST /api/archives/{iri}/tags`
- `GET /api/archives/{iri}/tags`

前端详情展示当前用户可见标签，并提供授权入口。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=TagServiceTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend frontend
git commit -m "feat: add owner-only tags with visibility grants"
```

---

### Task 3: 千寻抽取、对齐、入库与审核

**Files:**
- Create: `qianxun-mocks/server.js`
- Create: `backend/src/main/java/com/archive/qianxun/QianxunClient.java`
- Create: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Create: `backend/src/main/java/com/archive/web/ExtractController.java`
- Create: `frontend/src/pages/ImportPage.vue`
- Create: `frontend/src/pages/ReviewPage.vue`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: 已发布属性清单、`ArchiveService`、配置项 `archive.qianxun.*`
- Produces:
  - `POST /QianXunService/v1/chat/completions`，`model` 为抽取专家 `hermes_profile`，`stream=false`，不传 `spaceId`，请求头 `userId`
  - 非结构化文件先 `POST /QianXunService/data/files/upload`
  - 专家未配置、超时、非 JSON：任务失败，不写档案
  - 高置信度且属性明确、对齐唯一：自动入库；否则进审核
  - 人物对齐键：`schema:identifier`、`schema:email`、`schema:telephone`
  - 机构对齐键：`schema:leiCode`、`schema:taxID`、`schema:duns`、`schema:identifier`

- [ ] **Step 1: Write the failing test**

```java
@Test
void highConfidenceUniqueEmailAutoIngests() {
    ExtractService extract = ExtractService.inMemory(fakeExpertReturningPerson("赵六", "zhao@example.com", 0.95));
    CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
    ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六 zhao@example.com")), "private", user);
    assertEquals(1, result.ingested());
    assertEquals(0, result.pendingReview());
}

@Test
void expertFailureDoesNotFallback() {
    ExtractService extract = ExtractService.inMemory(failingExpert());
    CurrentUser user = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:import"));
    ExtractResult result = extract.importStructured(List.of(Map.of("text", "赵六")), "private", user);
    assertEquals(0, result.ingested());
    assertEquals("failed", result.status());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=ExtractServiceTest test`
Expected: FAIL，`ExtractService` 不存在

- [ ] **Step 3: Write minimal implementation**

本地 mock 监听可配置端口，默认 `18080`，实现 models、chat/completions、files/upload。`application.yml`：

```yaml
archive:
  qianxun:
    base-url: http://127.0.0.1:18080
    extract-profile: extract-expert
    tag-profile: tag-expert
    ontology-profile: ontology-expert
    review-profile: review-expert
    timeout-ms: 30000
    auto-ingest-threshold: 0.90
```

导入接口只创建任务并返回批次号。审核通过后写入对应层。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=ExtractServiceTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend frontend qianxun-mocks
git commit -m "feat: extract archives through configurable Qianxun expert"
```

---

### Task 4: 批量异步抽取、队列与进度

**Files:**
- Create: `backend/src/main/java/com/archive/extract/ExtractQueue.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Modify: `backend/src/main/java/com/archive/web/ExtractController.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractBatchTest.java`

**Interfaces:**
- Consumes: `ExtractService`
- Produces:
  - `POST /api/extract/batches` 在 3 秒内返回 `batchId`
  - `GET /api/extract/batches/{id}` 返回 success/failed/pendingReview/total
  - 单份失败不影响整批
  - 并发数与每分钟上限可配置

- [ ] **Step 1: Write the failing test**

```java
@Test
void batchReturnsIdImmediatelyAndIsolatesFailures() {
    ExtractService extract = ExtractService.inMemory(mixedExpert());
    String batchId = extract.submitBatch(List.of(item("ok"), item("bad")), "private", zhangsan);
    assertNotNull(batchId);
    extract.await(batchId);
    BatchProgress progress = extract.progress(batchId);
    assertEquals(2, progress.total());
    assertEquals(1, progress.failed());
    assertTrue(progress.success() + progress.pendingReview() >= 1);
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=ExtractBatchTest test`
Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

用进程内队列异步处理。导入请求线程不调用专家。提供进度查询和失败重试。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=ExtractBatchTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend
git commit -m "feat: run extraction batches asynchronously with progress"
```

---

### Task 5: 检索投影与分页查询

**Files:**
- Create: `backend/src/main/java/com/archive/search/SearchService.java`
- Create: `backend/src/main/java/com/archive/web/SearchController.java`
- Modify: `frontend/src/pages/ArchiveListPage.vue`
- Test: `backend/src/test/java/com/archive/search/SearchServiceTest.java`

**Interfaces:**
- Consumes: 档案写入、标签可见性、`UiSchema.searchable`
- Produces:
  - `GET /api/search?type=Person|Organization&q=&tag=&page=1&size=20`
  - 默认 size 20，最大 100
  - 普通用户检索不到他人私有补充和未授权标签
  - 写入后刷新投影

- [ ] **Step 1: Write the failing test**

```java
@Test
void searchHidesOthersPrivatePhoneAndUnauthorizedTag() {
    SearchService search = fixtureWithZhangsanPrivatePhoneAndOwnerOnlyTag();
    SearchPage lisi = search.search("Person", "13800000009", null, 1, 20, lisiUser);
    assertEquals(0, lisi.total());
    SearchPage tagged = search.search("Person", null, "owner-tag-id", 1, 20, lisiUser);
    assertEquals(0, tagged.total());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=SearchServiceTest test`
Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

实现本地检索投影，公开字段与按用户隔离的私有摘要分开。列表页改为调用分页检索，检索条件来自 `searchable=true` 的属性。人物可按关联机构过滤，机构可按关联人物过滤。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=SearchServiceTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend frontend
git commit -m "feat: add visibility-filtered paged archive search"
```

---

### Task 6: 增量打标、本体建议与审核辅助

**Files:**
- Create: `backend/src/main/java/com/archive/agent/TaggingJob.java`
- Create: `backend/src/main/java/com/archive/agent/AgentController.java`
- Modify: `qianxun-mocks/server.js`
- Modify: `frontend/src/pages/ReviewPage.vue`
- Test: `backend/src/test/java/com/archive/agent/TaggingJobTest.java`

**Interfaces:**
- Consumes: 四个可配置专家、`TagService`、变更主体集合
- Produces:
  - 定期任务只处理上次成功打标后有变更的主体
  - 置信度 `>= 0.90` 自动打标；新标签默认仅任务身份或 ADMIN 可见
  - 人工删除的自动标签进入抑制名单
  - `POST /api/agents/ontology-suggest` 只返回建议，不发布本体
  - `POST /api/agents/review-assist` 只返回建议，不代替人工审核
  - 专家失败不改走本地打标

- [ ] **Step 1: Write the failing test**

```java
@Test
void incrementalTaggingSkipsUnchangedAndAutoAppliesHighConfidence() {
    TaggingJob job = fixture();
    job.markChanged("https://archive.local/id/person/1");
    TaggingRun run = job.runOnce();
    assertEquals(1, run.processed());
    assertEquals(1, run.autoApplied());
    TaggingRun second = job.runOnce();
    assertEquals(0, second.processed());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=TaggingJobTest test`
Expected: FAIL

- [ ] **Step 3: Write minimal implementation**

实现调度配置 `archive.tagging.cron`，默认每天一次；`agent:run` 可立即触发。mock 为四个专家返回约定 JSON。前端审核页可请求审核辅助建议。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend frontend qianxun-mocks
git commit -m "feat: add incremental tagging and assistive Qianxun agents"
```

---

### Task 7: 本地启动与核心流程验收

**Files:**
- Create: `scripts/start-local.sh`
- Create: `README.md`
- Create: `backend/src/test/java/com/archive/CoreFlowIT.java`
- Modify: `frontend/src/router.ts`

**Interfaces:**
- Consumes: 前述全部本地服务
- Produces: 一条命令拉起 platform-mocks（若未运行）、qianxun-mocks、backend、frontend

- [ ] **Step 1: Write the failing test**

```java
@SpringBootTest
@AutoConfigureMockMvc
class CoreFlowIT {
    @Test
    void loginPublishArchiveTagExtractSearch() {
        // admin 登录 /api/me
        // 发布 riskLevel
        // 创建人物公开档案
        // zhangsan 写私有电话，lisi 详情看不到
        // 创建标签，lisi 不可见，授权后可见
        // 提交结构化抽取，查询批次进度
        // 检索不到他人私有电话
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=CoreFlowIT test`
Expected: FAIL，直到核心接口齐全

- [ ] **Step 3: Write minimal implementation**

`scripts/start-local.sh` 启动 mock 与前后端。README 写明访问地址、测试账号、配置项。补齐前端导入、审核、检索、标签页路由。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn test && cd ../frontend && npm test`
Expected: PASS

手工：浏览器打开前端，用 admin / zhangsan / lisi 跑通登录、动态属性、分层可见、标签授权、导入审核、检索。

- [ ] **Step 5: Commit**

```bash
git add scripts README.md backend frontend
git commit -m "feat: add local startup and core flow verification"
```

---

## Self-Review

- 规格 5.4 修改/停用：Task 1
- 规格 6/7 标签与 ADMIN 审计已有底座，标签授权：Task 2
- 规格 8 抽取对齐审核：Task 3
- 规格 8/16 批量异步：Task 4
- 规格 9 检索分页：Task 5
- 规格 7.4/12 智能体：Task 6
- 规格 14 核心验收与本地运行：Task 7
- 10 万简历与 1000 万档案按异步、分页、增量机制实现，用本地测试验证机制
- 无 TBD / TODO
