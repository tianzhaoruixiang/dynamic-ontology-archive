# 抽取专家提出清单外属性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 抽取专家可提出清单外属性；档案服务写入本体草稿和待发布事实；管理员发布后自动转正。

**Architecture:** 新增 `ProposedPropertyService` 负责建议入库、待发布事实、驳回和发布转正。`ExtractService` 解析可选的 `proposedProperties`，已知属性仍走现有入库。`OntologyService` 提供同义映射和幂等草稿写入。发布仍由管理员触发，发布成功后再转正待发布事实。

**Tech Stack:** Java 21、Spring Boot 3、JUnit 5、PostgreSQL、Jena TDB2、Vue 3、Ant Design Vue

## Global Constraints

- 抽取专家可以自造清单外属性名，并提出新属性建议
- 专家只提案；档案服务写入草稿；管理员确认并通过一致性检查后发布
- 值先写入待发布事实；发布后自动转成正式字段，不再复审这些值
- 仍要人物 / 机构对齐唯一、值类型可判定、置信度达标；不满足则进审核
- 发布前档案页不可见；仅审核和本体管理侧可见建议属性与待发布值
- 发布后按公开层 / 私有层规则展示
- 本体建议专家保留
- 不得新建与 Schema.org 同义的本地属性
- 若专家未返回 `proposedProperties`，按空数组处理
- 自动入库阈值默认 `0.90`
- 提交仅在用户明确要求时执行

## File Structure

- Create: `backend/src/main/java/com/archive/ontology/ProposedPropertyService.java` — 建议、待发布事实、转正、驳回
- Create: `backend/src/main/java/com/archive/ontology/OntologyProposal.java` — 建议记录
- Create: `backend/src/main/java/com/archive/ontology/PendingFact.java` — 待发布事实
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java` — 同义映射、幂等草稿写入、判断已发布属性
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java` — 解析建议、分流清单外属性
- Modify: `backend/src/main/resources/db/schema.sql` — 建议表与待发布事实表
- Modify: `backend/src/main/java/com/archive/store/HybridStore.java` — 测试清表
- Modify: `backend/src/main/java/com/archive/web/OntologyController.java` — 建议与待发布事实接口，发布后转正
- Modify: `backend/src/main/java/com/archive/extract/ExtractConfig.java` — 装配服务
- Modify: `backend/src/main/java/com/archive/qianxun/QianxunExtractExpert.java` — 提示允许 proposedProperties
- Modify: `backend/src/main/java/com/archive/extract/FallbackExtractExpert.java` — 同步输出约定
- Modify: `frontend/src/api/archive.ts` — 建议与待发布事实 API
- Modify: `frontend/src/pages/OntologyAdminPage.vue` — 展示并驳回建议
- Modify: `frontend/src/pages/ReviewPage.vue` — 展示待发布事实
- Test: `backend/src/test/java/com/archive/ontology/ProposedPropertyServiceTest.java`
- Test: `backend/src/test/java/com/archive/extract/ExtractServiceTest.java`
- Test: `frontend/src/pages/OntologyAdminPage` 如已有测试则补，否则补页面行为到现有 spec 或手工核对

---

### Task 1: 建议写入草稿，待发布事实对档案页隐藏

**Files:**
- Create: `backend/src/main/java/com/archive/ontology/ProposedPropertyService.java`
- Create: `backend/src/test/java/com/archive/ontology/ProposedPropertyServiceTest.java`
- Modify: `backend/src/main/resources/db/schema.sql`
- Modify: `backend/src/main/java/com/archive/store/HybridStore.java`
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`

**Interfaces:**
- Produces:
  - `OntologyService.resolvePublishedSynonym(String name, String label)`
  - `OntologyService.ensureDraftProperty(String type, String iri, String label, String valueType, boolean multiValued)`
  - `OntologyService.isPublishedProperty(String type, String iri)`
  - `ProposedPropertyService.acceptProposal(...)`
  - `ProposedPropertyService.storePendingFact(...)`
  - `ProposedPropertyService.listProposals()`
  - `ProposedPropertyService.listPendingFacts()`

- [ ] **Step 1: Write the failing test**

```java
@Test
void proposedPropertyWritesDraftAndHidesPendingFactUntilPublish() {
    ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> """
        {"persons":[{"properties":[
          {"iri":"https://schema.org/name","value":"赵六","confidence":0.95,"evidence":"赵六"},
          {"iri":"https://schema.org/email","value":"zhao@example.com","confidence":0.95,"evidence":"mail"},
          {"iri":"riskLevel","value":"高","confidence":0.96,"evidence":"风险高"}
        ]}],"organizations":[],"relations":[],"unaligned":[],
        "proposedProperties":[{"name":"riskLevel","label":"风险等级","type":"Person","valueType":"string","multiValued":false,"evidence":"风险高"}]}
        """, hybrid.store);
    extract.importStructured(List.of(Map.of("text", "赵六")), "private", importer());
    assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
        .noneMatch(p -> p.iri().endsWith("riskLevel")));
    String iri = hybrid.archives.findIrisByProperty("Person", "https://schema.org/email", "zhao@example.com", importer()).get(0);
    ArchiveView view = hybrid.archives.getVisible(iri, importer());
    assertTrue(view.privateValues().get("https://archive.local/ontology/archive#riskLevel") == null);
}
```

- [ ] **Step 2: Run test to verify it fails**
- [ ] **Step 3: Implement parse, draft write, pending fact store**
- [ ] **Step 4: Run test to verify it passes**

### Task 2: 发布转正、驳回作废、同义映射

- [ ] 发布后详情出现风险等级，且不再复审
- [ ] 驳回建议后待发布事实作废
- [ ] `email` / `邮箱` 映射回 `schema:email`，不新建本地属性
- [ ] 低置信度或类型不清进入审核
- [ ] 缺少 `proposedProperties` 时旧流程不变
- [ ] 原 `unknownPropertyGoesToReview` 对无法判定类型的未知属性仍进审核

### Task 3: 管理端与审核端可见

- [ ] `GET /api/ontology/proposals`、`GET /api/ontology/pending-facts`、`POST /api/ontology/proposals/reject`
- [ ] 发布接口成功后调用转正
- [ ] 本体管理页列出建议和待发布值，可驳回
- [ ] 审核页列出待发布事实

### Task 4: 验证

- [ ] `cd backend && mvn -Dtest=ProposedPropertyServiceTest,ExtractServiceTest,OntologyServiceTest test`
- [ ] 前端相关测试
- [ ] 如本地服务可用，打开本体管理和审核页核对
