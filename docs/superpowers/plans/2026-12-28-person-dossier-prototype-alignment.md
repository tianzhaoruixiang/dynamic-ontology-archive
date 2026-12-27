# 人物档案原型对齐 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把人物详情改成原型的三栏卷宗，并让人物本体支持原型中的字段和结构化记录，机构档案保持现状。

**Architecture:** 新增 `ontology/person-dossier.ttl`，启动时合并进已发布本体；新增 `record` 值类型，由 `ArchiveService` 按本体声明的字段校验，仍走现有公开 / 私有层。关系、通联和附件各加一个写入接口。前端把 `ArchiveDetailPage` 变成分发页：机构走原页面，人物走新的 `PersonDossierPage`，区块和字段名由前端展示映射决定。

**Tech Stack:** Java / Spring Boot 3、Apache Jena、PostgreSQL、JUnit 5；Vue 3、Ant Design Vue 4、Vitest。

**Spec:** `docs/superpowers/specs/2026-12-27-person-dossier-prototype-alignment-design.md`

## Global Constraints

- 只改人物详情和人物本体。机构 `uiSchema` 的标签、分组和机构详情页保持现状。
- 已有 Schema.org 事实的 IRI 不变，不改 `schemaorg-core.ttl` 中已有属性的标签和分组。
- 本地命名空间固定为 `https://archive.local/ontology/archive#`。
- 私有值优先：某属性有当前用户的私有值时，只显示私有值，并标记「私有补充」。
- 公开层写入要求 `archive:write`；私有层写入当前用户自己的补充。
- 附件只允许 jpeg、png、webp、gif、pdf，单文件不超过 10MB。
- 不做：人物画像、「帮我分析」、染色身份的数据和页面、空区块的导入抽取、机构页改版。
- 模式加载失败时不渲染写死的业务字段。
- **不要执行 `git commit`。** 用户要求只在明确要求时提交。工作区已有其他未提交改动，不要还原、暂存或清理它们。每个任务以「检查点」结束，只跑测试和看 diff。
- 后端命令在 `backend/` 下运行，前端命令在 `frontend/` 下运行。后端测试依赖本机的 PostgreSQL 和 Fuseki，与现有测试相同。

## 文件结构

后端：

| 文件 | 职责 |
|---|---|
| 新建 `backend/src/main/resources/ontology/person-dossier.ttl` | 人物本地属性和记录字段 |
| 新建 `backend/src/main/java/com/archive/ontology/RecordField.java` | 记录字段定义 |
| 改 `UiProperty.java`、`OntologyService.java` | 输出 `recordFields`，启动合并 |
| 新建 `backend/src/main/java/com/archive/archive/RecordValidator.java` | 校验单条记录 |
| 改 `ArchiveService.java` | 接入 `record` 校验；附件地址查找支持嵌套值 |
| 改 `ExtractService.java`、`ExportService.java` | 抽取清单排除记录；导出可读文本 |
| 新建 `com/archive/attachment/AttachmentService.java`、`AttachmentConfig.java` | 附件存取 |
| 新建 `com/archive/web/AttachmentController.java` | 附件接口 |
| 新建 `com/archive/web/PersonDossierController.java` | 手工新增关系和通联 |

前端：

| 文件 | 职责 |
|---|---|
| 新建 `frontend/src/dossier/sections.ts` | 区块顺序、字段映射、按模式解析区块 |
| 新建 `frontend/src/dossier/overlay.ts` | 私有叠加和取值 |
| 新建 `frontend/src/dossier/recordOps.ts` | 记录增删改 |
| 新建 `frontend/src/archive/useArchiveDetail.ts` | 两个详情页共用的加载逻辑 |
| 新建 `frontend/src/components/TagPanel.vue` | 标签维护，从原页面抽出 |
| 新建 `frontend/src/components/dossier/*.vue` | 区块外框、字段、记录、关系、通联、导航、编辑弹窗 |
| 新建 `frontend/src/pages/OrgDetailPage.vue`、`PersonDossierPage.vue` | 机构 / 人物详情 |
| 改 `frontend/src/pages/ArchiveDetailPage.vue` | 只按 IRI 分发 |

---

### Task 1: 人物本体与 `record` 字段定义

**Files:**
- Create: `backend/src/main/resources/ontology/person-dossier.ttl`
- Create: `backend/src/main/java/com/archive/ontology/RecordField.java`
- Modify: `backend/src/main/java/com/archive/ontology/UiProperty.java`
- Modify: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`

**Interfaces:**
- Produces: `record RecordField(String name, String label, String valueType, boolean required, int order)`；`UiProperty` 末尾新增 `List<RecordField> recordFields`；`UiProperty.valueType()` 可能为 `"record"`。

- [ ] **Step 1: 写失败测试**

加到 `OntologyServiceTest`：

```java
    @Test
    void personSchemaExposesDossierRecordsAndOrganizationDoesNot() {
        UiSchema person = hybrid.ontology.uiSchema("Person");
        UiProperty education = property(person, OntologyService.ARCHIVE_NS + "educationExperience");
        assertEquals("record", education.valueType());
        assertEquals("履历信息", education.group());
        assertEquals(
            List.of("school", "degree", "major", "startDate", "endDate", "description"),
            education.recordFields().stream().map(RecordField::name).toList());
        assertTrue(education.recordFields().get(0).required());
        assertEquals("date", education.recordFields().get(3).valueType());
        assertEquals("file",
            property(person, OntologyService.ARCHIVE_NS + "researchReport").recordFields().get(2).valueType());
        assertEquals("其他工作抓手",
            property(person, OntologyService.ARCHIVE_NS + "otherWorkLeverage").label());
        assertTrue(hybrid.ontology.uiSchema("Organization").properties().stream()
            .noneMatch(item -> "record".equals(item.valueType())));
        assertEquals("显示名", property(hybrid.ontology.uiSchema("Organization"), "https://schema.org/name").label());
    }

    @Test
    void existingOntologyGetsDossierPropertiesAndNewVersionOnce() {
        String version = hybrid.ontology.publishedVersion();
        String graph = "https://archive.local/graph/ontology/" + version;
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        hybrid.store.dataset().executeWrite(() -> {
            Model model = hybrid.store.dataset().getNamedModel(graph);
            model.removeAll(model.createResource(iri), null, null);
        });

        OntologyService reopened = OntologyService.open(hybrid.store);
        assertEquals("record", property(reopened.uiSchema("Person"), iri).valueType());
        assertEquals(Integer.parseInt(version) + 1, Integer.parseInt(reopened.publishedVersion()));

        OntologyService again = OntologyService.open(hybrid.store);
        assertEquals(reopened.publishedVersion(), again.publishedVersion());
        assertEquals(4, property(again.uiSchema("Person"), iri).recordFields().size());
    }

    @Test
    void recordPropertyDisplayCanChangeButTypeCannot() {
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        hybrid.ontology.updateProperty(iri, Map.of("label", "负面信息", "valueType", "record"));
        hybrid.ontology.publish();
        assertEquals("负面信息", property(hybrid.ontology.uiSchema("Person"), iri).label());
        assertThrows(IllegalArgumentException.class,
            () -> hybrid.ontology.updateProperty(iri, Map.of("valueType", "string")));
        assertThrows(IllegalArgumentException.class,
            () -> hybrid.ontology.addLocalProperty("Person", OntologyService.ARCHIVE_NS + "x", "x", "record", true));
    }
```

- [ ] **Step 2: 确认失败**

Run: `mvn -Dtest=OntologyServiceTest test`
Expected: 编译失败，找不到 `RecordField`。

- [ ] **Step 3: 新建 `person-dossier.ttl`**

```turtle
@prefix schema: <https://schema.org/> .
@prefix archive: <https://archive.local/ontology/archive#> .
@prefix owl: <http://www.w3.org/2002/07/owl#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .

archive:recordField a owl:AnnotationProperty .
archive:fieldName a owl:AnnotationProperty .

archive:otherWorkLeverage a owl:DatatypeProperty ;
    rdfs:label "其他工作抓手" ; rdfs:comment "其他工作抓手" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "基本信息" ; archive:order 60 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .

archive:remark a owl:DatatypeProperty ;
    rdfs:label "备注" ; rdfs:comment "备注" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "基本信息" ; archive:order 61 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .

archive:wechatAccount a owl:DatatypeProperty ;
    rdfs:label "微信账号" ; rdfs:comment "微信账号" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "string" ; archive:multiValued true ;
    archive:group "码址信息" ; archive:order 62 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable true .

archive:educationExperience a owl:DatatypeProperty ;
    rdfs:label "教育经历" ; rdfs:comment "教育经历" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "履历信息" ; archive:order 70 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "school" ; rdfs:label "学校" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "degree" ; rdfs:label "学历" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "major" ; rdfs:label "专业" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "startDate" ; rdfs:label "开始日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] ,
        [ archive:fieldName "endDate" ; rdfs:label "结束日期" ; archive:valueType "date" ; archive:required false ; archive:order 5 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 6 ] .

archive:workExperience a owl:DatatypeProperty ;
    rdfs:label "工作经历" ; rdfs:comment "工作经历" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "履历信息" ; archive:order 71 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "organization" ; rdfs:label "单位" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "title" ; rdfs:label "职务" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "startDate" ; rdfs:label "开始日期" ; archive:valueType "date" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "endDate" ; rdfs:label "结束日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 5 ] .

archive:activityTrack a owl:DatatypeProperty ;
    rdfs:label "活动轨迹" ; rdfs:comment "活动轨迹" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "活动轨迹" ; archive:order 72 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "place" ; rdfs:label "地点" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] .

archive:logisticsRecord a owl:DatatypeProperty ;
    rdfs:label "快递物流" ; rdfs:comment "快递物流" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "快递物流" ; archive:order 73 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 1 ] ,
        [ archive:fieldName "trackingNo" ; rdfs:label "单号" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "company" ; rdfs:label "承运公司" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "address" ; rdfs:label "地址" ; archive:valueType "string" ; archive:required false ; archive:order 4 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 5 ] .

archive:eventRecord a owl:DatatypeProperty ;
    rdfs:label "事件动态" ; rdfs:comment "事件动态" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "事件动态" ; archive:order 74 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 1 ] ,
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 2 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] .

archive:socialSpeech a owl:DatatypeProperty ;
    rdfs:label "社交言论" ; rdfs:comment "社交言论" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "社交言论" ; archive:order 75 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 1 ] ,
        [ archive:fieldName "platform" ; rdfs:label "平台" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "content" ; rdfs:label "内容" ; archive:valueType "string" ; archive:required true ; archive:order 3 ] .

archive:stainRecord a owl:DatatypeProperty ;
    rdfs:label "污点劣迹" ; rdfs:comment "污点劣迹" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "污点劣迹" ; archive:order 76 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "summary" ; rdfs:label "污点描述" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "negative" ; rdfs:label "负面记录" ; archive:valueType "boolean" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "source" ; rdfs:label "来源" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 4 ] .

archive:researchReport a owl:DatatypeProperty ;
    rdfs:label "调研报告" ; rdfs:comment "调研报告" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "调研报告" ; archive:order 77 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "fileUrl" ; rdfs:label "附件" ; archive:valueType "file" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "uploadedAt" ; rdfs:label "日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] .

archive:economicRecord a owl:DatatypeProperty ;
    rdfs:label "经济状况" ; rdfs:comment "经济状况" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "经济状况" ; archive:order 78 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "amount" ; rdfs:label "金额" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 4 ] .

archive:interestRecord a owl:DatatypeProperty ;
    rdfs:label "兴趣爱好" ; rdfs:comment "兴趣爱好" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "兴趣爱好" ; archive:order 79 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "name" ; rdfs:label "名称" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] .

archive:highlightRecord a owl:DatatypeProperty ;
    rdfs:label "高光时刻" ; rdfs:comment "高光时刻" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "高光时刻" ; archive:order 80 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "occurredAt" ; rdfs:label "时间" ; archive:valueType "datetime" ; archive:required false ; archive:order 1 ] ,
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 2 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 3 ] .

archive:healthRecord a owl:DatatypeProperty ;
    rdfs:label "健康状况" ; rdfs:comment "健康状况" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "健康状况" ; archive:order 81 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "fileUrl" ; rdfs:label "附件" ; archive:valueType "file" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "uploadedAt" ; rdfs:label "日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] .

archive:biometricRecord a owl:DatatypeProperty ;
    rdfs:label "生物特征" ; rdfs:comment "生物特征" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "生物特征" ; archive:order 82 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "fileUrl" ; rdfs:label "附件" ; archive:valueType "file" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "uploadedAt" ; rdfs:label "日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] .

archive:handwritingRecord a owl:DatatypeProperty ;
    rdfs:label "手写笔迹" ; rdfs:comment "手写笔迹" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "手写笔迹" ; archive:order 83 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "description" ; rdfs:label "说明" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] ,
        [ archive:fieldName "fileUrl" ; rdfs:label "附件" ; archive:valueType "file" ; archive:required false ; archive:order 3 ] ,
        [ archive:fieldName "uploadedAt" ; rdfs:label "日期" ; archive:valueType "date" ; archive:required false ; archive:order 4 ] .

archive:otherRecord a owl:DatatypeProperty ;
    rdfs:label "其他记录" ; rdfs:comment "其他记录" ; rdfs:range xsd:string ;
    archive:appliesTo schema:Person ; archive:valueType "record" ; archive:multiValued true ;
    archive:group "其他信息" ; archive:order 84 ;
    archive:showInDetail true ; archive:showInList false ; archive:searchable false ;
    archive:recordField
        [ archive:fieldName "title" ; rdfs:label "标题" ; archive:valueType "string" ; archive:required true ; archive:order 1 ] ,
        [ archive:fieldName "content" ; rdfs:label "内容" ; archive:valueType "string" ; archive:required false ; archive:order 2 ] .
```

- [ ] **Step 4: 新建 `RecordField`，扩展 `UiProperty`**

```java
package com.archive.ontology;

public record RecordField(String name, String label, String valueType, boolean required, int order) {
}
```

`UiProperty` 在 `boolean searchable` 后加：

```java
    boolean searchable,
    List<RecordField> recordFields
) {
}
```

并加 `import java.util.List;`。

- [ ] **Step 5: 修改 `OntologyService`**

新增常量和字段：

```java
    private static final String DOSSIER_RESOURCE = "ontology/person-dossier.ttl";
    private static final String RECORD = "record";

    private final Property recordFieldProp;
    private final Property fieldNameProp;
    private boolean personDossierMerged;
```

构造函数在 `searchableProp` 赋值后加：

```java
        this.recordFieldProp = seed.createProperty(ARCHIVE_NS, "recordField");
        this.fieldNameProp = seed.createProperty(ARCHIVE_NS, "fieldName");
```

并把修复链改为先合并人物卷宗：

```java
        this.published = seed;
        this.personDossierMerged = ensurePersonDossier(this.published);
        this.schemaOrgRepaired = personDossierMerged
            | restoreSchemaOrgProperties(this.published)
            | ensureAllPropertiesMultiValued(this.published)
            | ensurePersonListBasics(this.published)
            | ensureAnalysisCatalog(this.published);
```

`loadDefault()` 改用共用读取方法：

```java
    public static OntologyService loadDefault() {
        return new OntologyService(readResource(DEFAULT_RESOURCE));
    }

    private static Model readResource(String resource) {
        Model model = ModelFactory.createDefaultModel();
        try (InputStream in = OntologyService.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new OntologyException("missing " + resource);
            }
            RDFDataMgr.read(model, in, Lang.TURTLE);
            return model;
        } catch (OntologyException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OntologyException("failed to load " + resource + ": " + ex.getMessage());
        }
    }
```

合并方法。已声明的属性一律不动，保留管理员改过的展示信息：

```java
    private boolean ensurePersonDossier(Model model) {
        Model dossier = readResource(DOSSIER_RESOURCE);
        boolean changed = false;
        for (Resource annotation : dossier.listSubjectsWithProperty(RDF.type, OWL.AnnotationProperty).toList()) {
            if (!model.contains(annotation, RDF.type, OWL.AnnotationProperty)) {
                model.add(annotation, RDF.type, OWL.AnnotationProperty);
                changed = true;
            }
        }
        for (Resource property : propertiesOf(dossier)) {
            if (isDeclaredProperty(model, model.getResource(property.getURI()))) {
                continue;
            }
            copyWithBlankNodes(property, model);
            changed = true;
        }
        return changed;
    }

    private static void copyWithBlankNodes(Resource source, Model target) {
        for (Statement statement : source.listProperties().toList()) {
            target.add(statement);
            if (statement.getObject().isAnon()) {
                copyWithBlankNodes(statement.getResource(), target);
            }
        }
    }

    private void bumpVersionAfterDossierMerge() {
        if (personDossierMerged) {
            version = Integer.toString(Integer.parseInt(version) + 1);
        }
    }
```

在 `open()` 的 `service.version = snapshot.version();` 之后，以及 `persistent()` 两个读取已有文件的分支设置完 `version` 之后，各调用 `service.bumpVersionAfterDossierMerge();`。全新安装走 `loadDefault()`，版本仍为 `1`。

`toUiProperty` 的返回改为：

```java
        return new UiProperty(iri, name, label, description, valueType, multiValued, required, deprecated,
            group, order, showInDetail, showInList, searchable, recordFields(property));
    }

    private List<RecordField> recordFields(Resource property) {
        List<RecordField> fields = new ArrayList<>();
        for (Statement statement : property.listProperties(recordFieldProp).toList()) {
            if (!statement.getObject().isResource()) {
                continue;
            }
            Resource field = statement.getResource();
            String name = stringValue(field, fieldNameProp, "");
            if (name.isBlank()) {
                continue;
            }
            fields.add(new RecordField(
                name,
                stringValue(field, RDFS.label, name),
                stringValue(field, valueTypeProp, "string"),
                booleanValue(field, requiredProp, false),
                intValue(field, orderProp, 100)));
        }
        fields.sort(Comparator.comparingInt(RecordField::order).thenComparing(RecordField::name));
        return List.copyOf(fields);
    }
```

`changeValueType` 开头改为先比较当前类型。管理页保存展示信息时会原样带上 `valueType`：

```java
    private void changeValueType(Resource property, String iri, String valueType) {
        String current = stringValue(property, valueTypeProp, inferValueType(property));
        if (current.equals(valueType)) {
            return;
        }
        if (RECORD.equals(current)) {
            throw new IllegalArgumentException("record property cannot change type: " + iri);
        }
        if (valueType == null || !ALLOWED_VALUE_TYPES.contains(valueType)) {
            throw new IllegalArgumentException("unsupported valueType: " + valueType);
        }
```

原来的 `current` 赋值和相等判断随之删除。`ALLOWED_VALUE_TYPES` 不加 `record`。

- [ ] **Step 6: 确认通过**

Run: `mvn -Dtest=OntologyServiceTest,ProposedPropertyServiceTest,Tdb2OntologyStoreTest,OntologyControllerTest test`
Expected: PASS。

- [ ] **Step 7: 检查点**

Run: `git diff --stat -- backend/src/main/java/com/archive/ontology`
Expected: 只有 `OntologyService.java` 和 `UiProperty.java`；另有未跟踪的 `RecordField.java` 和 `person-dossier.ttl`。

---

### Task 2: `record` 写入校验及下游

**Files:**
- Create: `backend/src/main/java/com/archive/archive/RecordValidator.java`
- Modify: `backend/src/main/java/com/archive/archive/ArchiveService.java`
- Modify: `backend/src/main/java/com/archive/extract/ExtractService.java`
- Modify: `backend/src/main/java/com/archive/export/ExportService.java`
- Test: `backend/src/test/java/com/archive/archive/ArchiveServiceTest.java`、`ArchiveHybridPersistenceTest.java`、`backend/src/test/java/com/archive/extract/ExtractServiceTest.java`

**Interfaces:**
- Consumes: Task 1 的 `UiProperty.recordFields()`。
- Produces: `ArchiveService.putPublic/putPrivate` 接受 `Map` 记录；`urlReferenced`、`urlVisibleTo` 能找到记录内的地址。

- [ ] **Step 1: 写失败测试**

加到 `ArchiveServiceTest`：

```java
    private static final String STAIN = "https://archive.local/ontology/archive#stainRecord";
    private static final String REPORT = "https://archive.local/ontology/archive#researchReport";

    @Test
    void recordsAreStoredPerLayer() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPublic(iri, Map.of(STAIN, List.of(Map.of("summary", "公开"))), zhangsan);
        service.putPrivate(iri, Map.of(STAIN, List.of(
            Map.of("summary", "私有一", "negative", true),
            Map.of("summary", "私有二", "occurredAt", "2026-01-02T03:04:05Z"))), zhangsan);

        ArchiveView own = service.getVisible(iri, zhangsan);
        assertEquals(Map.of("summary", "公开"), own.publicValues().get(STAIN));
        assertEquals(2, ((List<?>) own.privateValues().get(STAIN)).size());
        assertFalse(service.getVisible(iri, lisi).privateValues().containsKey(STAIN));
    }

    @Test
    void invalidRecordsAreRejected() {
        ArchiveService service = hybrid.archives;
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        List<Map<String, Object>> invalid = List.of(
            Map.of("source", "缺必填"),
            Map.of("summary", "  "),
            Map.of("summary", "x", "unknown", "y"),
            Map.of("summary", "x", "negative", "maybe"),
            Map.of("summary", "x", "occurredAt", "昨天"));
        for (Map<String, Object> record : invalid) {
            assertThrows(IllegalArgumentException.class,
                () -> service.putPublic(iri, Map.of(STAIN, List.of(record)), zhangsan), record.toString());
        }
        assertThrows(IllegalArgumentException.class,
            () -> service.putPublic(iri, Map.of(STAIN, "纯文本"), zhangsan));
        assertThrows(IllegalArgumentException.class, () -> service.putPublic(
            iri, Map.of(REPORT, Map.of("title", "x", "fileUrl", "https://example.com/a.pdf")), zhangsan));
        assertFalse(service.getVisible(iri, zhangsan).publicValues().containsKey(STAIN));
    }

    @Test
    void urlInsideRecordFollowsLayerVisibility() {
        ArchiveService service = hybrid.archives;
        String url = "/api/attachments/7b0c9a52-51a3-4a8e-9f0e-2f2f1b1c0001";
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        assertFalse(service.urlReferenced(url));
        service.putPrivate(iri, Map.of(REPORT, List.of(
            Map.of("title", "报告", "fileUrl", url), Map.of("title", "另一份"))), zhangsan);
        assertTrue(service.urlReferenced(url));
        assertTrue(service.urlVisibleTo(url, zhangsan));
        assertFalse(service.urlVisibleTo(url, lisi));
    }
```

加到 `ArchiveHybridPersistenceTest`（沿用该类已有的开库方式；若字段名不是 `hybrid`，改成该类的名字）：

```java
    @Test
    void recordFactsSurviveReload() {
        com.archive.platform.CurrentUser writer = new com.archive.platform.CurrentUser(
            2, "zhangsan", "张三", 10001, java.util.List.of("DEV"), java.util.Set.of("archive:write"));
        String property = "https://archive.local/ontology/archive#interestRecord";
        try (com.archive.store.HybridServices services = com.archive.store.HybridServices.open()) {
            String iri = services.archives.create(
                "Person", java.util.Map.of("https://schema.org/name", "赵六"), writer);
            services.archives.putPublic(iri, java.util.Map.of(property, java.util.Map.of("name", "围棋")), writer);
            services.archives.reloadFromStore();
            org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Map.of("name", "围棋"),
                services.archives.getVisible(iri, writer).publicValues().get(property));
        }
    }
```

加到 `ExtractServiceTest`：

```java
    @Test
    void extractPropertyListExcludesRecordProperties() {
        List<ExtractCall> captured = new ArrayList<>();
        ExtractService extract = ExtractService.open(hybrid.ontology, hybrid.archives, request -> {
            captured.add(request);
            return "{\"persons\":[],\"organizations\":[],\"relations\":[],\"unaligned\":[]}";
        }, hybrid.store);
        extract.importStructured(List.of(Map.of("text", "丁")), "private", importer());
        assertEquals(1, captured.size());
        assertFalse(captured.get(0).properties().isEmpty());
        assertTrue(captured.get(0).properties().stream()
            .noneMatch(item -> "record".equals(item.get("valueType"))));
    }
```

- [ ] **Step 2: 确认失败**

Run: `mvn -Dtest=ArchiveServiceTest,ArchiveHybridPersistenceTest,ExtractServiceTest#extractPropertyListExcludesRecordProperties test`
Expected: FAIL，提示 `must be a string`，抽取清单含 `record`。

- [ ] **Step 3: 新建 `RecordValidator`**

```java
package com.archive.archive;

import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

final class RecordValidator {
    private static final Pattern ATTACHMENT_URL = Pattern.compile("/api/attachments/[0-9a-fA-F-]{36}");

    private RecordValidator() {
    }

    static void validate(UiProperty property, Object value) {
        if (!(value instanceof Map<?, ?> record)) {
            throw new IllegalArgumentException(property.label() + "必须是结构化记录");
        }
        Map<String, RecordField> fields = new LinkedHashMap<>();
        for (RecordField field : property.recordFields()) {
            fields.put(field.name(), field);
        }
        for (Map.Entry<?, ?> entry : record.entrySet()) {
            RecordField field = fields.get(String.valueOf(entry.getKey()));
            if (field == null) {
                throw new IllegalArgumentException(property.label() + "包含未知字段：" + entry.getKey());
            }
            if (!isBlank(entry.getValue()) && !typeMatches(field.valueType(), entry.getValue())) {
                throw new IllegalArgumentException(property.label() + "的“" + field.label() + "”格式不正确");
            }
        }
        for (RecordField field : fields.values()) {
            if (field.required() && isBlank(record.get(field.name()))) {
                throw new IllegalArgumentException(property.label() + "的“" + field.label() + "”不能为空");
            }
        }
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private static boolean typeMatches(String type, Object value) {
        if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
            return false;
        }
        String text = String.valueOf(value).trim();
        return switch (type) {
            case "number" -> parses(text, Double::parseDouble);
            case "boolean" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
            case "date" -> parses(text, LocalDate::parse);
            case "datetime" -> parses(text, LocalDate::parse) || parses(text, Instant::parse)
                || parses(text, OffsetDateTime::parse) || parses(text, LocalDateTime::parse);
            case "file" -> ATTACHMENT_URL.matcher(text).matches();
            default -> true;
        };
    }

    private static boolean parses(String text, Function<String, ?> parser) {
        try {
            parser.apply(text);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
```

- [ ] **Step 4: 接入 `ArchiveService`**

`validateScalarType` 的 `switch` 在 `default` 前加：

```java
            case "record" -> RecordValidator.validate(property, value);
```

用递归查找替换 `containsUrl`，并让两处直接比较改用它：

```java
    private static boolean containsUrl(Map<String, Object> values, String url) {
        return values != null && valueHasUrl(values, url);
    }

    private static boolean valueHasUrl(Object value, String url) {
        if (value instanceof Map<?, ?> map) {
            return map.values().stream().anyMatch(item -> valueHasUrl(item, url));
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().anyMatch(item -> valueHasUrl(item, url));
        }
        return url.equals(String.valueOf(value));
    }
```

`urlVisibleTo` 和 `urlReferenced` 中的 `url.equals(String.valueOf(fact.value()))` 都改为 `valueHasUrl(fact.value(), url)`。

- [ ] **Step 5: 处理抽取和导出**

`ExtractService.publishedPropertyList()` 的跳过条件改为：

```java
                if (property.deprecated() || "record".equals(property.valueType())) {
                    continue;
                }
```

`ExtractService.typeValid` 的 `switch` 在 `default` 前加，防止专家自行返回：

```java
            case "record" -> false;
```

`ExportService.format` 改为：

```java
    private static String format(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                parts.add(format(item));
            }
            return String.join("、", parts);
        }
        if (value instanceof Map<?, ?> record) {
            List<String> parts = new ArrayList<>();
            for (Object item : record.values()) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    parts.add(String.valueOf(item));
                }
            }
            return String.join(" / ", parts);
        }
        return String.valueOf(value);
    }
```

- [ ] **Step 6: 确认通过**

Run: `mvn -Dtest=ArchiveServiceTest,ArchiveHybridPersistenceTest,ExtractServiceTest,ExportHybridPersistenceTest,ExportControllerTest,SearchServiceTest,AvatarServiceTest test`
Expected: PASS。

- [ ] **Step 7: 检查点**

Run: `git diff -- backend/src/main/java/com/archive/archive/ArchiveService.java`
Expected: 只有校验分支和地址查找的改动。

---

### Task 3: 附件上传和读取

**Files:**
- Create: `backend/src/main/java/com/archive/attachment/AttachmentService.java`
- Create: `backend/src/main/java/com/archive/attachment/AttachmentConfig.java`
- Create: `backend/src/main/java/com/archive/web/AttachmentController.java`
- Modify: `backend/src/main/java/com/archive/web/ArchiveController.java`（加 `extractIri` 重载）
- Modify: `backend/src/main/java/com/archive/web/AvatarController.java`（加 `@PathSuffix("/avatar")`）
- Modify: `backend/src/main/java/com/archive/web/AvatarExceptionHandler.java`
- Test: `backend/src/test/java/com/archive/web/AttachmentControllerTest.java`

**Interfaces:**
- Consumes: Task 2 的 `urlReferenced`、`urlVisibleTo`；现有 `ObjectStore`、`AvatarContent`。
- Produces: `static String ArchiveController.extractIri(HttpServletRequest request, String suffix)`；`POST /api/archives/{iri}/attachments` 返回 `{objectId, url, contentType}`；`GET /api/attachments/{objectId}`。

- [ ] **Step 1: 写失败测试**

```java
package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AttachmentControllerTest extends HybridSpringSupport {
    private static final byte[] PDF = "%PDF-1.4 test".getBytes();
    private static final String REPORT = "https://archive.local/ontology/archive#researchReport";
    private static final CurrentUser ZHANGSAN = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ArchiveService archives;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String name, int id) {
        return request.header("tgt", "mock-tgt-" + name).header("userId", id).header("loginName", name);
    }

    private String upload(String iri) throws Exception {
        String body = mvc.perform(as(multipart("/api/archives/" + iri + "/attachments")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF)), "zhangsan", 2))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("data").path("url").asText();
    }

    @Test
    void attachmentIsReadableOnlyAfterVisibleRecordReferencesIt() throws Exception {
        String iri = archives.create("Person", Map.of("https://schema.org/name", "附件人物"), ZHANGSAN);
        String url = upload(iri);
        mvc.perform(as(get(url), "zhangsan", 2)).andExpect(status().isNotFound());

        archives.putPrivate(iri, Map.of(REPORT, Map.of("title", "报告", "fileUrl", url)), ZHANGSAN);
        mvc.perform(as(get(url), "zhangsan", 2)).andExpect(status().isOk()).andExpect(content().bytes(PDF));
        mvc.perform(as(get(url), "lisi", 3)).andExpect(status().isForbidden());
    }

    @Test
    void rejectsUnsupportedTypeAndUnknownArchive() throws Exception {
        String iri = archives.create("Person", Map.of("https://schema.org/name", "附件人物"), ZHANGSAN);
        MockMultipartFile html = new MockMultipartFile("file", "a.html", "text/html", "<b>x</b>".getBytes());
        mvc.perform(as(multipart("/api/archives/" + iri + "/attachments").file(html), "zhangsan", 2))
            .andExpect(status().isBadRequest());
        MockMultipartFile pdf = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF);
        mvc.perform(as(multipart("/api/archives/https://archive.local/id/person/missing/attachments").file(pdf),
                "zhangsan", 2))
            .andExpect(status().isNotFound());
    }
}
```

- [ ] **Step 2: 确认失败**

Run: `mvn -Dtest=AttachmentControllerTest test`
Expected: FAIL，上传返回 400，提示路径必须以 `/avatar` 结尾。

- [ ] **Step 3: 实现**

`AttachmentService`：

```java
package com.archive.attachment;

import com.archive.archive.ArchiveService;
import com.archive.avatar.AvatarContent;
import com.archive.avatar.AvatarForbiddenException;
import com.archive.avatar.AvatarNotFoundException;
import com.archive.avatar.ObjectStore;
import com.archive.platform.CurrentUser;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class AttachmentService {
    public static final String URL_PREFIX = "/api/attachments/";
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final Set<String> ALLOWED_TYPES = Set.of(
        "image/jpeg", "image/png", "image/webp", "image/gif", "application/pdf");

    private final ArchiveService archives;
    private final ObjectStore objects;

    public AttachmentService(ArchiveService archives, ObjectStore objects) {
        this.archives = archives;
        this.objects = objects;
    }

    public Uploaded upload(String iri, byte[] bytes, String contentType, CurrentUser user) {
        if (!"Person".equals(archives.getVisible(iri, user).type())) {
            throw new IllegalArgumentException("只有人物档案支持上传附件");
        }
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_TYPES.contains(type)) {
            throw new IllegalArgumentException("附件只支持 jpeg、png、webp、gif、pdf");
        }
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("附件不能为空");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("附件不能超过 10MB");
        }
        String objectId = UUID.randomUUID().toString();
        objects.put(objectId, bytes, type);
        return new Uploaded(objectId, URL_PREFIX + objectId, type);
    }

    public AvatarContent read(String objectId, CurrentUser user) {
        String url = URL_PREFIX + objectId;
        if (!archives.urlReferenced(url)) {
            throw new AvatarNotFoundException("attachment not found");
        }
        if (!archives.urlVisibleTo(url, user)) {
            throw new AvatarForbiddenException("permission denied");
        }
        ObjectStore.StoredObject stored = objects.get(objectId);
        if (stored == null) {
            throw new AvatarNotFoundException("attachment not found");
        }
        return new AvatarContent(stored.bytes(), stored.contentType());
    }

    public record Uploaded(String objectId, String url, String contentType) {
    }
}
```

`AttachmentConfig`：

```java
package com.archive.attachment;

import com.archive.archive.ArchiveService;
import com.archive.avatar.ObjectStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AttachmentConfig {
    @Bean
    public AttachmentService attachmentService(ArchiveService archiveService, ObjectStore objectStore) {
        return new AttachmentService(archiveService, objectStore);
    }
}
```

`ArchiveController` 加重载：

```java
    static String extractIri(HttpServletRequest request, String suffix) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        if (!uri.startsWith(ARCHIVES_PREFIX) || !uri.endsWith(suffix)) {
            throw new IllegalArgumentException("invalid archive path");
        }
        String remainder = uri.substring(ARCHIVES_PREFIX.length(), uri.length() - suffix.length());
        return restoreIri(URLDecoder.decode(remainder, StandardCharsets.UTF_8));
    }
```

`AttachmentController`：

```java
package com.archive.web;

import com.archive.attachment.AttachmentService;
import com.archive.avatar.AvatarContent;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AttachmentController {
    private final AttachmentService attachments;

    public AttachmentController(AttachmentService attachments) {
        this.attachments = attachments;
    }

    @PostMapping(value = "/api/archives/**", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PathSuffix("/attachments")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file, HttpServletRequest request) throws Exception {
        String iri = ArchiveController.extractIri(request, "/attachments");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", attachments.upload(iri, file.getBytes(), file.getContentType(), currentUser(request)));
        body.put("message", "success");
        return body;
    }

    @GetMapping("/api/attachments/{objectId}")
    @RequirePermission("archive:read")
    public ResponseEntity<byte[]> read(@PathVariable String objectId, HttpServletRequest request) {
        AvatarContent content = attachments.read(objectId, currentUser(request));
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.contentType()))
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.noStore())
            .body(content.bytes());
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }
}
```

`AvatarController.uploadAvatar` 上加 `@PathSuffix("/avatar")`。`AvatarExceptionHandler` 的注解改为：

```java
@RestControllerAdvice(assignableTypes = {AvatarController.class, AttachmentController.class})
```

- [ ] **Step 4: 确认通过**

Run: `mvn -Dtest=AttachmentControllerTest,AvatarControllerTest,TagControllerTest,ArchiveControllerTest test`
Expected: PASS。

- [ ] **Step 5: 检查点**

Run: `git status --short backend/src/main/java/com/archive/attachment backend/src/main/java/com/archive/web`

---

### Task 4: 手工新增关系和通联

**Files:**
- Create: `backend/src/main/java/com/archive/web/PersonDossierController.java`
- Modify: `backend/src/main/java/com/archive/web/ArchiveExceptionHandler.java`
- Test: `backend/src/test/java/com/archive/web/PersonDossierControllerTest.java`

**Interfaces:**
- Consumes: `ArchiveController.extractIri(request, suffix)`；`RelationService.write/listByPerson`；`CommunicationService.write`。
- Produces: `POST /api/archives/{iri}/relations`、`POST /api/archives/{iri}/communications`。

- [ ] **Step 1: 写失败测试**

```java
package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PersonDossierControllerTest extends HybridSpringSupport {
    private static final CurrentUser ADMIN = new CurrentUser(
        1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Autowired MockMvc mvc;
    @Autowired ArchiveService archives;
    private String person;
    private String peer;

    @BeforeEach
    void createPeople() {
        person = archives.create("Person", Map.of("https://schema.org/name", "甲"), ADMIN);
        peer = archives.create("Person", Map.of("https://schema.org/name", "乙"), ADMIN);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String name, int id) {
        return request.header("tgt", "mock-tgt-" + name).header("userId", id).header("loginName", name);
    }

    private ResultActions send(String suffix, String body, String name, int id) throws Exception {
        return mvc.perform(as(post("/api/archives/" + person + suffix), name, id)
            .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions analysis(String iri, String name, int id) throws Exception {
        return mvc.perform(as(get("/api/person-analysis").param("iri", iri), name, id));
    }

    @Test
    void superiorRelationIsVisibleFromBothSides() throws Exception {
        String body = """
            {"peerIri":"%s","type":"superior","direction":"superior","layer":"public"}
            """.formatted(peer);
        send("/relations", body, "admin", 1).andExpect(status().isOk());
        analysis(person, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("下级"));
        analysis(peer, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("上级"));
        send("/relations", body, "admin", 1).andExpect(status().isBadRequest());
    }

    @Test
    void privateRelationIsHiddenFromOtherUsers() throws Exception {
        send("/relations", """
            {"peerIri":"%s","type":"colleague","layer":"private"}
            """.formatted(peer), "zhangsan", 2).andExpect(status().isOk());
        analysis(person, "zhangsan", 2).andExpect(jsonPath("$.data.relatedPersons.length()").value(1));
        analysis(person, "lisi", 3).andExpect(jsonPath("$.data.relatedPersons.length()").value(0));
    }

    @Test
    void communicationIsStoredAndCounted() throws Exception {
        send("/communications", """
            {"peerIri":"%s","channel":"call","occurredAt":"2026-12-01T08:00:00Z",
             "direction":"outbound","durationSeconds":60,"layer":"public"}
            """.formatted(peer), "admin", 1).andExpect(status().isOk());
        analysis(person, "admin", 1)
            .andExpect(jsonPath("$.data.communications.total").value(1))
            .andExpect(jsonPath("$.data.stats.callDurationSeconds").value(60));
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        String org = archives.create("Organization", Map.of("https://schema.org/name", "机构"), ADMIN);
        for (String target : List.of("https://archive.local/id/person/missing", org, person)) {
            send("/relations", """
                {"peerIri":"%s","type":"colleague","layer":"public"}
                """.formatted(target), "admin", 1).andExpect(status().isBadRequest());
        }
        send("/relations", """
            {"peerIri":"%s","type":"stranger","layer":"public"}
            """.formatted(peer), "admin", 1).andExpect(status().isBadRequest());
        send("/communications", """
            {"peerIri":"%s","channel":"call","direction":"outbound","layer":"public"}
            """.formatted(peer), "admin", 1).andExpect(status().isBadRequest());
        send("/communications", """
            {"peerIri":"%s","channel":"call","occurredAt":"2026-12-01T08:00:00Z",
             "direction":"outbound","durationSeconds":-1,"layer":"public"}
            """.formatted(peer), "admin", 1).andExpect(status().isBadRequest());
        send("/relations", """
            {"peerIri":"%s","type":"colleague","layer":"public"}
            """.formatted(peer), "lisi", 3).andExpect(status().isForbidden());
    }
}
```

最后一条依赖 `lisi` 没有 `archive:write`。若 `platform-mocks` 中该用户的权限不同，换成 `ArchivePermissionTest` 里用于「无写权限」的用户。

- [ ] **Step 2: 确认失败**

Run: `mvn -Dtest=PersonDossierControllerTest test`
Expected: FAIL，接口不存在。

- [ ] **Step 3: 实现控制器**

```java
package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.archive.ArchiveNotFoundException;
import com.archive.archive.ArchiveService;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import com.archive.platform.RequirePermission;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
public class PersonDossierController {
    private static final String MANUAL = "manual";

    private final ArchiveService archives;
    private final RelationService relations;
    private final CommunicationService communications;
    private final PlatformClient platform;

    public PersonDossierController(
            ArchiveService archives,
            RelationService relations,
            CommunicationService communications,
            PlatformClient platform) {
        this.archives = archives;
        this.relations = relations;
        this.communications = communications;
        this.platform = platform;
    }

    public record RelationRequest(String peerIri, String type, String direction, String layer) {
    }

    public record CommunicationRequest(
        String peerIri, String channel, String occurredAt, String direction,
        Integer durationSeconds, Integer size, String layer) {
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/relations")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> addRelation(@RequestBody RelationRequest body, HttpServletRequest request) {
        CurrentUser user = currentUser(request);
        String iri = ArchiveController.extractIri(request, "/relations");
        Long owner = authorize(body.layer(), user);
        requirePeople(iri, body.peerIri(), user);
        boolean currentIsFrom = true;
        if ("superior".equals(body.type())) {
            if (!"superior".equals(body.direction()) && !"subordinate".equals(body.direction())) {
                throw new IllegalArgumentException("上下级关系必须指明当前人物是上级还是下级");
            }
            currentIsFrom = "superior".equals(body.direction());
        }
        boolean duplicate = relations.listByPerson(iri).stream().anyMatch(item ->
            (body.peerIri().equals(item.fromIri()) || body.peerIri().equals(item.toIri()))
                && Objects.equals(item.type(), body.type())
                && Objects.equals(item.layer(), body.layer())
                && Objects.equals(item.ownerUserId(), owner));
        if (duplicate) {
            throw new IllegalArgumentException("该关系已存在");
        }
        String relationIri = relations.write(new PersonRelation(
            null, currentIsFrom ? iri : body.peerIri(), currentIsFrom ? body.peerIri() : iri,
            body.type(), body.layer(), owner, 1.0, MANUAL, false));
        return envelope(Map.of("iri", relationIri));
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/communications")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> addCommunication(
            @RequestBody CommunicationRequest body, HttpServletRequest request) {
        CurrentUser user = currentUser(request);
        String iri = ArchiveController.extractIri(request, "/communications");
        Long owner = authorize(body.layer(), user);
        requirePeople(iri, body.peerIri(), user);
        if ((body.durationSeconds() != null && body.durationSeconds() < 0)
                || (body.size() != null && body.size() < 0)) {
            throw new IllegalArgumentException("时长和篇幅不能为负数");
        }
        boolean call = "call".equals(body.channel());
        String id = UUID.randomUUID().toString();
        communications.write(new CommunicationEvent(
            id, iri, body.peerIri(), body.channel(), parseTime(body.occurredAt()), body.direction(),
            call ? body.durationSeconds() : null, call ? null : body.size(),
            body.layer(), owner, 1.0, MANUAL));
        return envelope(Map.of("id", id));
    }

    private Long authorize(String layer, CurrentUser user) {
        if ("private".equals(layer)) {
            return user.userId();
        }
        if (!"public".equals(layer)) {
            throw new IllegalArgumentException("layer must be public or private");
        }
        if (!platform.hasPermission(user, "archive:write")) {
            throw new ArchiveForbiddenException("permission denied");
        }
        return null;
    }

    private void requirePeople(String iri, String peerIri, CurrentUser user) {
        if (!"Person".equals(archives.getVisible(iri, user).type())) {
            throw new IllegalArgumentException("只有人物档案支持新增关系和通联");
        }
        if (iri.equals(peerIri)) {
            throw new IllegalArgumentException("对端不能是当前人物");
        }
        try {
            if (peerIri != null && "Person".equals(archives.getVisible(peerIri, user).type())) {
                return;
            }
        } catch (ArchiveNotFoundException ignored) {
            // 对端不可见与不存在统一提示，不暴露是否建档
        }
        throw new IllegalArgumentException("对端必须是已建档人物");
    }

    private static Instant parseTime(String raw) {
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("发生时间必须是带时区的 ISO-8601 时间");
        }
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }

    private static Map<String, Object> envelope(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
```

`ArchiveExceptionHandler` 的注解改为：

```java
@RestControllerAdvice(assignableTypes = {ArchiveController.class, PersonDossierController.class})
```

- [ ] **Step 4: 确认通过**

Run: `mvn -Dtest=PersonDossierControllerTest,PersonAnalysisControllerTest,PersonAnalysisServiceTest,RelationServiceTest,TagControllerTest test`
Expected: PASS。

- [ ] **Step 5: 检查点：后端全量测试**

Run: `mvn test`
Expected: BUILD SUCCESS。

---

### Task 5: 前端区块映射、叠加和记录操作

**Files:**
- Modify: `frontend/src/api/archive.ts`
- Modify: `frontend/src/components/SchemaForm.vue`
- Create: `frontend/src/dossier/sections.ts`、`overlay.ts`、`recordOps.ts`
- Test: `frontend/src/dossier/dossier.spec.ts`、`frontend/src/components/SchemaForm.spec.ts`

**Interfaces:**
- Produces:
  - `archive.ts`：`RecordField`、`UiProperty.recordFields?`、`Layer`、`uploadAttachment(iri, file)`、`fetchAttachment(url)`、`addRelation(iri, body)`、`addCommunication(iri, body)`
  - `sections.ts`：`resolveSections(schema): ResolvedSection[]`、`sideProperties(schema): UiProperty[]`、`IRI`
  - `overlay.ts`：`overlay(archive, iri): Overlay`、`asItems(value)`、`layerItems(archive, iri, layer)`
  - `recordOps.ts`：`saveRecord(iri, propertyIri, layer, next, previous?)`、`deleteRecord(iri, propertyIri, layer, record)`

- [ ] **Step 1: 写失败测试**

`frontend/src/dossier/dossier.spec.ts`：

```ts
import type { ArchiveView, UiProperty, UiSchema } from '../api/archive'
import { overlay } from './overlay'
import { deleteRecord, saveRecord } from './recordOps'
import { IRI, resolveSections, sideProperties } from './sections'

const STAIN = 'https://archive.local/ontology/archive#stainRecord'

function prop(iri: string, label: string, extra: Partial<UiProperty> = {}): UiProperty {
  return {
    iri, name: iri, label, valueType: 'string', multiValued: true, required: false, deprecated: false,
    group: '', order: 1, showInDetail: true, showInList: false, searchable: false, ...extra
  }
}

const schema: UiSchema = {
  type: 'Person',
  version: '1',
  properties: [
    prop(IRI.name, '显示名'),
    prop(IRI.identifier, '标识'),
    prop(IRI.jobTitle, '职务'),
    prop(STAIN, '污点劣迹', { valueType: 'record' }),
    prop('https://schema.org/email', '邮箱'),
    prop('https://archive.local/ontology/archive#riskLevel', '风险等级')
  ]
}

function view(partial: Partial<ArchiveView>): ArchiveView {
  return { iri: 'p1', type: 'Person', publicValues: {}, privateValues: {}, ...partial }
}

test('sections follow prototype order and relabel shared properties', () => {
  const sections = resolveSections(schema)
  expect(sections.map((item) => item.title)).toEqual([
    '基本信息', '码址信息', '履历信息', '关系图谱', '通联行为', '活动轨迹', '快递物流', '事件动态', '社交言论',
    '污点劣迹', '调研报告', '经济状况', '兴趣爱好', '高光时刻', '健康状况', '生物特征', '手写笔迹', '其他信息'
  ])
  expect(sections[0].fields.map((item) => item.label)).toEqual(['中文名'])
  expect(sections[1].fields.map((item) => item.label)).toEqual(['身份证号'])
})

test('unmapped properties go to the last section and side-only ones do not', () => {
  const other = resolveSections(schema).at(-1)!
  expect(other.fields.map((item) => item.label)).toEqual(['邮箱', '风险等级'])
  expect(sideProperties(schema).map((item) => item.iri)).toContain(IRI.jobTitle)
})

test('private value replaces public value', () => {
  const archive = view({ publicValues: { a: '公开', b: '仅公开' }, privateValues: { a: ['私有'], b: [] } })
  expect(overlay(archive, 'a')).toEqual({ items: ['私有'], isPrivate: true })
  expect(overlay(archive, 'b')).toEqual({ items: ['仅公开'], isPrivate: false })
})

function stubArchive(archive: ArchiveView) {
  const writes: { url: string; body: unknown }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    if (init?.method === 'PUT') {
      writes.push({ url: String(input), body: JSON.parse(String(init.body)) })
    }
    return new Response(JSON.stringify({ code: 0, data: archive }), { status: 200 })
  }))
  return writes
}

test('saveRecord appends to the latest records of the chosen layer', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: { summary: '旧' } } }))
  await saveRecord('p1', STAIN, 'public', { summary: '新' })
  await saveRecord('p1', STAIN, 'private', { summary: '私' })
  expect(writes[0].body).toEqual({ [STAIN]: [{ summary: '旧' }, { summary: '新' }] })
  expect(writes[1].url).toContain('/private')
  expect(writes[1].body).toEqual({ [STAIN]: [{ summary: '私' }] })
})

test('editing and deleting target one record and detect stale data', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: [{ summary: 'a' }, { summary: 'b' }] } }))
  await saveRecord('p1', STAIN, 'public', { summary: 'c' }, { summary: 'a' })
  await deleteRecord('p1', STAIN, 'public', { summary: 'b' })
  expect(writes[0].body).toEqual({ [STAIN]: [{ summary: 'c' }, { summary: 'b' }] })
  expect(writes[1].body).toEqual({ [STAIN]: [{ summary: 'a' }] })
  await expect(deleteRecord('p1', STAIN, 'public', { summary: 'gone' })).rejects.toThrow('记录已变化')
})
```

加到 `SchemaForm.spec.ts`（沿用该文件已有的 `mount` 导入）：

```ts
test('record properties are not rendered in the generic form', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      readonly: false,
      values: {},
      schema: {
        type: 'Person',
        version: '1',
        properties: [{
          iri: 'r', name: 'r', label: '教育经历', valueType: 'record', multiValued: true, required: false,
          deprecated: false, group: '履历信息', order: 1, showInDetail: true, showInList: false, searchable: false
        }]
      }
    }
  })
  expect(wrapper.text()).not.toContain('教育经历')
})
```

- [ ] **Step 2: 确认失败**

Run: `npx vitest run src/dossier src/components/SchemaForm.spec.ts`
Expected: FAIL，找不到 `./overlay`；`SchemaForm` 渲染了「教育经历」。

- [ ] **Step 3: 扩展 `archive.ts`**

`UiProperty` 前加类型，末尾加字段：

```ts
export type Layer = 'public' | 'private'

export type RecordField = {
  name: string
  label: string
  valueType: string
  required: boolean
  order: number
}
```

```ts
  searchable: boolean
  recordFields?: RecordField[]
}
```

文件末尾加：

```ts
function sessionHeaders(): Headers {
  const session = loadSession()
  const headers = new Headers()
  if (session) {
    headers.set('userId', session.userId)
    headers.set('loginName', session.loginName)
    headers.set('tgt', session.tgt)
  }
  return headers
}

export async function uploadAttachment(iri: string, file: File): Promise<{ url: string }> {
  const body = new FormData()
  body.append('file', file)
  const response = await fetch(apiUrl(`/api/archives/${encodeArchiveIri(iri)}/attachments`), {
    method: 'POST', headers: sessionHeaders(), body
  })
  const payload = await response.json().catch(() => null)
  if (!response.ok || payload?.code !== 0) {
    throw new ApiError(response.status, payload?.code ?? response.status, payload?.message || '附件上传失败')
  }
  return payload.data
}

export async function fetchAttachment(url: string): Promise<Blob> {
  const response = await fetch(apiUrl(url), { headers: sessionHeaders() })
  if (!response.ok) {
    throw new ApiError(response.status, response.status, `附件读取失败 (${response.status})`)
  }
  return response.blob()
}

export function addRelation(
  iri: string,
  body: { peerIri: string; type: string; direction?: string; layer: Layer }
): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}/relations`, {
    method: 'POST',
    body: JSON.stringify(body)
  })
}

export function addCommunication(
  iri: string,
  body: {
    peerIri: string
    channel: string
    occurredAt: string
    direction: string
    durationSeconds?: number
    size?: number
    layer: Layer
  }
): Promise<{ id: string }> {
  return request<{ id: string }>(`/api/archives/${encodeArchiveIri(iri)}/communications`, {
    method: 'POST',
    body: JSON.stringify(body)
  })
}
```

`SchemaForm.vue` 的 `visibleProperties` 过滤条件改为 `if (!p.showInDetail || p.valueType === 'record')`。

- [ ] **Step 4: 新建 `sections.ts`**

```ts
import type { UiProperty, UiSchema } from '../api/archive'

const S = 'https://schema.org/'
const A = 'https://archive.local/ontology/archive#'

export const IRI = {
  name: `${S}name`,
  alternateName: `${S}alternateName`,
  image: `${S}image`,
  worksFor: `${S}worksFor`,
  jobTitle: `${S}jobTitle`,
  birthDate: `${S}birthDate`,
  identifier: `${S}identifier`,
  address: `${S}address`,
  stain: `${A}stainRecord`
}

export type SectionKind = 'values' | 'relations' | 'communications'

type SectionDef = {
  key: string
  title: string
  kind?: SectionKind
  fields?: [iri: string, label: string][]
  records?: string[]
}

export type ResolvedSection = {
  key: string
  title: string
  kind: SectionKind
  fields: UiProperty[]
  records: UiProperty[]
}

const SECTIONS: SectionDef[] = [
  {
    key: 'basic', title: '基本信息', fields: [
      [IRI.alternateName, '外文名'], [IRI.name, '中文名'], [`${S}additionalName`, '英文名'],
      [`${S}gender`, '性别'], [IRI.birthDate, '出生日期'], [`${S}affiliation`, '所属组织'],
      [IRI.worksFor, '服务机构'], [`${A}otherWorkLeverage`, '其他工作抓手'],
      [`${S}description`, '个人简介'], [`${A}remark`, '备注']
    ]
  },
  {
    key: 'codes', title: '码址信息', fields: [
      [IRI.identifier, '身份证号'], [`${A}wechatAccount`, '微信账号'], [`${S}telephone`, '手机号']
    ]
  },
  { key: 'resume', title: '履历信息', records: [`${A}educationExperience`, `${A}workExperience`] },
  { key: 'relations', title: '关系图谱', kind: 'relations' },
  { key: 'communications', title: '通联行为', kind: 'communications' },
  { key: 'tracks', title: '活动轨迹', records: [`${A}activityTrack`] },
  { key: 'logistics', title: '快递物流', records: [`${A}logisticsRecord`] },
  { key: 'events', title: '事件动态', records: [`${A}eventRecord`] },
  { key: 'speech', title: '社交言论', records: [`${A}socialSpeech`] },
  { key: 'stains', title: '污点劣迹', records: [IRI.stain] },
  { key: 'reports', title: '调研报告', records: [`${A}researchReport`] },
  { key: 'economy', title: '经济状况', records: [`${A}economicRecord`] },
  { key: 'interests', title: '兴趣爱好', records: [`${A}interestRecord`] },
  { key: 'highlights', title: '高光时刻', records: [`${A}highlightRecord`] },
  { key: 'health', title: '健康状况', records: [`${A}healthRecord`] },
  { key: 'biometrics', title: '生物特征', records: [`${A}biometricRecord`] },
  { key: 'handwriting', title: '手写笔迹', records: [`${A}handwritingRecord`] },
  { key: 'other', title: '其他信息', records: [`${A}otherRecord`] }
]

const SIDE_FIELDS: [string, string][] = [
  [IRI.worksFor, '服务机构'], [IRI.jobTitle, '职务'], [IRI.birthDate, '出生日期'],
  [IRI.identifier, '证件号码'], [IRI.address, '家庭地址']
]
const SIDE_ONLY = [IRI.jobTitle, IRI.address, IRI.image]

function pick(schema: UiSchema, fields: [string, string][]): UiProperty[] {
  return fields.flatMap(([iri, label]) => {
    const property = schema.properties.find((item) => item.iri === iri)
    return property ? [{ ...property, label, group: '' }] : []
  })
}

export function sideProperties(schema: UiSchema): UiProperty[] {
  return pick(schema, SIDE_FIELDS)
}

export function resolveSections(schema: UiSchema): ResolvedSection[] {
  const mapped = new Set([
    ...SIDE_ONLY,
    ...SECTIONS.flatMap((section) => [...(section.fields ?? []).map(([iri]) => iri), ...(section.records ?? [])])
  ])
  const unmapped = schema.properties
    .filter((item) => item.showInDetail && !mapped.has(item.iri))
    .sort((a, b) => a.order - b.order)
  return SECTIONS.map((section) => {
    const last = section.key === 'other'
    return {
      key: section.key,
      title: section.title,
      kind: section.kind ?? 'values',
      fields: [
        ...pick(schema, section.fields ?? []),
        ...(last ? unmapped.filter((item) => item.valueType !== 'record').map((item) => ({ ...item, group: '' })) : [])
      ],
      records: [
        ...schema.properties.filter((item) => section.records?.includes(item.iri)),
        ...(last ? unmapped.filter((item) => item.valueType === 'record') : [])
      ]
    }
  })
}
```

- [ ] **Step 5: 新建 `overlay.ts` 和 `recordOps.ts`**

```ts
import type { ArchiveView, Layer } from '../api/archive'

export type Overlay = { items: unknown[]; isPrivate: boolean }

export function asItems(value: unknown): unknown[] {
  const items = Array.isArray(value) ? value : [value]
  return items.filter((item) => item !== undefined && item !== null && String(item).trim() !== '')
}

export function layerItems(archive: ArchiveView | null | undefined, iri: string, layer: Layer): unknown[] {
  return asItems((layer === 'private' ? archive?.privateValues : archive?.publicValues)?.[iri])
}

export function overlay(archive: ArchiveView | null | undefined, iri: string): Overlay {
  const own = layerItems(archive, iri, 'private')
  return own.length
    ? { items: own, isPrivate: true }
    : { items: layerItems(archive, iri, 'public'), isPrivate: false }
}
```

```ts
import { fetchArchive, putPrivate, putPublic, type Layer } from '../api/archive'
import { layerItems } from './overlay'

export type RecordValue = Record<string, unknown>

// 接口按属性整体替换，所以每次都先取最新值，再改其中一条。
async function rewrite(
  iri: string, propertyIri: string, layer: Layer, change: (items: unknown[]) => unknown[]
): Promise<void> {
  const current = layerItems(await fetchArchive(iri), propertyIri, layer)
  const write = layer === 'private' ? putPrivate : putPublic
  await write(iri, { [propertyIri]: change(current) })
}

function indexOf(items: unknown[], record: RecordValue): number {
  const canonical = (value: unknown) =>
    JSON.stringify(Object.entries(value as RecordValue).sort(([a], [b]) => a.localeCompare(b)))
  const index = items.findIndex((item) => canonical(item) === canonical(record))
  if (index < 0) {
    throw new Error('记录已变化，请刷新后重试')
  }
  return index
}

export function saveRecord(
  iri: string, propertyIri: string, layer: Layer, next: RecordValue, previous?: RecordValue
): Promise<void> {
  return rewrite(iri, propertyIri, layer, (items) => {
    if (!previous) {
      return [...items, next]
    }
    const index = indexOf(items, previous)
    return items.map((item, i) => (i === index ? next : item))
  })
}

export function deleteRecord(
  iri: string, propertyIri: string, layer: Layer, record: RecordValue
): Promise<void> {
  return rewrite(iri, propertyIri, layer, (items) => {
    const index = indexOf(items, record)
    return items.filter((_, i) => i !== index)
  })
}
```

- [ ] **Step 6: 确认通过**

Run: `npx vitest run src/dossier src/components/SchemaForm.spec.ts && npx vue-tsc --noEmit`
Expected: PASS，无类型错误。

---

### Task 6: 拆分详情页，人物三栏只读展示

**Files:**
- Create: `frontend/src/archive/useArchiveDetail.ts`、`frontend/src/components/TagPanel.vue`
- Create: `frontend/src/components/dossier/DossierSection.vue`、`FieldList.vue`、`RecordList.vue`、`RelationPanel.vue`、`CommunicationPanel.vue`、`DossierNav.vue`
- Create: `frontend/src/pages/OrgDetailPage.vue`、`frontend/src/pages/PersonDossierPage.vue`
- Modify: `frontend/src/pages/ArchiveDetailPage.vue`、`frontend/src/styles.css`
- Test: `frontend/src/pages/ArchiveDetailPage.spec.ts`、`frontend/src/pages/PersonDossierPage.spec.ts`

**Interfaces:**
- Consumes: Task 5 的 `resolveSections`、`sideProperties`、`overlay`。
- Produces: `useArchiveDetail(iri: Ref<string>, afterLoad?: () => Promise<void>)` 返回 `{ schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load }`；`RecordList` 的 `edit`、`remove` 事件；`DossierSection` 的 `actions` 插槽。

- [ ] **Step 1: 写失败测试**

`frontend/src/pages/PersonDossierPage.spec.ts`：

```ts
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

export const PERSON = 'https://archive.local/id/person/1'
const A = 'https://archive.local/ontology/archive#'
const base = {
  multiValued: true, required: false, deprecated: false, group: '', order: 1,
  showInDetail: true, showInList: false, searchable: false
}
const properties = [
  { ...base, iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string' },
  { ...base, iri: 'https://schema.org/telephone', name: 'telephone', label: '电话', valueType: 'string' },
  { ...base, iri: 'https://schema.org/jobTitle', name: 'jobTitle', label: '职务', valueType: 'string' },
  {
    ...base, iri: `${A}stainRecord`, name: 'stainRecord', label: '污点劣迹', valueType: 'record',
    recordFields: [
      { name: 'summary', label: '污点描述', valueType: 'string', required: true, order: 1 },
      { name: 'negative', label: '负面记录', valueType: 'boolean', required: false, order: 2 }
    ]
  }
]

export async function mountPerson(archive: Record<string, unknown>, roles = ['ADMIN']) {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const fetchMock = vi.fn(async (input: RequestInfo, _init?: RequestInit) => {
    const url = String(input)
    let data: unknown = { iri: PERSON, type: 'Person', publicValues: {}, privateValues: {}, ...archive }
    if (url.includes('/api/ontology/schema')) data = { type: 'Person', version: '1', properties }
    else if (url.includes('/api/ontology/options')) data = {}
    else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles, permissions: [] }
    } else if (url.includes('/tags')) data = []
    else if (url.includes('/api/search')) data = { items: [], total: 0, page: 1, size: 20 }
    else if (url.includes('/api/person-analysis')) {
      data = {
        relatedPersons: [], graph: { nodes: [], edges: [] },
        communications: { items: [], total: 0, page: 1, size: 20 }, stats: null, statsError: null
      }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: { template: '<div />' } }]
  })
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(PERSON) },
    global: { plugins: [router] }
  })
  await flushPromises()
  return { wrapper, fetchMock }
}

test('person page shows prototype sections without portrait analysis', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  expect(wrapper.findAll('.dossier-section')).toHaveLength(18)
  expect(wrapper.text()).toContain('染色身份')
  expect(wrapper.text()).toContain('暂无数据')
  expect(wrapper.text()).not.toContain('帮我分析')
  expect(wrapper.text()).not.toContain('人物画像')
})

test('private value hides the public value and is marked', async () => {
  const { wrapper } = await mountPerson({
    publicValues: { 'https://schema.org/name': '甲', 'https://schema.org/telephone': '公开号码' },
    privateValues: { 'https://schema.org/telephone': '私有号码' }
  })
  const codes = wrapper.find('#dossier-codes')
  expect(codes.text()).toContain('私有号码')
  expect(codes.text()).toContain('私有补充')
  expect(codes.text()).not.toContain('公开号码')
})

test('switching off empty panels keeps only sections with values', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  await wrapper.find('.dossier-nav .ant-switch').trigger('click')
  expect(wrapper.findAll('.dossier-section').map((item) => item.attributes('id'))).toEqual(['dossier-basic'])
})

test('stain records can be filtered by tag and keyword', async () => {
  const { wrapper } = await mountPerson({
    publicValues: { [`${A}stainRecord`]: [{ summary: '记录一' }, { summary: '记录二', negative: false }] }
  })
  const stains = wrapper.find('#dossier-stains')
  await stains.find('[data-test="negative-only"]').trigger('click')
  expect(stains.text()).toContain('记录一')
  expect(stains.text()).not.toContain('记录二')
  await stains.find('[data-test="all-stains"]').trigger('click')
  await stains.find('input').setValue('二')
  expect(stains.text()).not.toContain('记录一')
  expect(stains.text()).toContain('记录二')
})

test('other users private records are shown apart from own overlay', async () => {
  const { wrapper } = await mountPerson({
    adminPrivateByUser: { 7: { [`${A}stainRecord`]: { summary: '他人记录' } } }
  })
  expect(wrapper.find('#dossier-stains').text()).not.toContain('他人记录')
  expect(wrapper.find('.dossier-others').text()).toContain('他人记录')
})
```

`ArchiveDetailPage.spec.ts` 中只改「refetches schema when ontology version is behind」这条：把该用例里的 `person/1` 全部改为 `org/1`，`type: 'Person'` 改为 `type: 'Organization'`。它验证的是「编辑公开层」，现在只属于机构页。其余用例保持不变，用来保证拆分没有丢功能。

- [ ] **Step 2: 确认失败**

Run: `npx vitest run src/pages/PersonDossierPage.spec.ts`
Expected: FAIL，没有 `.dossier-section`。

- [ ] **Step 3: 抽出 `useArchiveDetail.ts`**

```ts
import { computed, onMounted, ref, watch, type Ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ApiError, fetchArchive, fetchArchiveTags, fetchMe, fetchOptions, fetchSchema, listTags, loadSession,
  type ArchiveTag, type ArchiveView, type CurrentUser, type SchemaOption, type UiSchema
} from '../api/archive'
import { canWriteArchives } from '../auth/access'

export function useArchiveDetail(iri: Ref<string>, afterLoad?: () => Promise<void>) {
  const router = useRouter()
  const schema = ref<UiSchema | null>(null)
  const archive = ref<ArchiveView | null>(null)
  const options = ref<Record<string, SchemaOption[]>>({})
  const currentUser = ref<CurrentUser | null>(null)
  const archiveTags = ref<ArchiveTag[]>([])
  const availableTags = ref<ArchiveTag[]>([])
  const loading = ref(false)
  const error = ref('')
  const canWrite = computed(() => canWriteArchives(currentUser.value))
  const adminEntries = computed(() =>
    Object.entries(archive.value?.adminPrivateByUser || {})
      .filter(([userId]) => userId !== loadSession()?.userId)
      .map(([userId, values]) => ({ userId, values }))
  )

  async function load() {
    loading.value = true
    error.value = ''
    try {
      const type = iri.value.includes('/id/org/') ? 'Organization' : 'Person'
      let nextSchema = await fetchSchema(type)
      const nextArchive = await fetchArchive(iri.value)
      const known = new Set(nextSchema.properties.map((item) => item.iri))
      const used = [...Object.keys(nextArchive.publicValues || {}), ...Object.keys(nextArchive.privateValues || {})]
      const outdated = nextArchive.ontologyVersion && nextArchive.ontologyVersion !== nextSchema.version
      if (outdated || used.some((item) => !known.has(item))) {
        nextSchema = await fetchSchema(type)
      }
      options.value = await fetchOptions(type)
      currentUser.value = await fetchMe().catch(() => null)
      archiveTags.value = await fetchArchiveTags(iri.value)
      availableTags.value = await listTags()
      schema.value = nextSchema
      archive.value = nextArchive
      await afterLoad?.()
    } catch (ex) {
      schema.value = null
      archive.value = null
      if (ex instanceof ApiError && ex.status === 401) {
        await router.replace('/login')
        return
      }
      error.value = ex instanceof Error ? `加载失败：${ex.message}` : '加载失败'
    } finally {
      loading.value = false
    }
  }

  onMounted(load)
  watch(iri, load)

  return {
    schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load
  }
}
```

- [ ] **Step 4: 抽出 `TagPanel.vue`**

把原 `ArchiveDetailPage.vue` 中标题为「标签」的整个 `<section class="layer-card">` 原样移入模板。脚本：

```vue
<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  createTag, grantTag, tagArchive, untagArchive,
  type ArchiveTag, type CurrentUser, type Layer
} from '../api/archive'
import { canGrantTag } from '../auth/access'

const props = defineProps<{
  iri: string
  archiveTags: ArchiveTag[]
  availableTags: ArchiveTag[]
  currentUser: CurrentUser | null
}>()
const emit = defineEmits<{ changed: []; error: [message: string] }>()

const selectedTagId = ref<string | undefined>()
const tagLayer = ref<Layer>('public')
const newTagName = ref('')
const tagging = ref(false)
const creatingTag = ref(false)
const grantingId = ref('')
const grantType = ref<Record<string, string>>({})
const grantSubjectId = ref<Record<string, string>>({})
const layerOptions = [
  { value: 'public', label: '公开层' },
  { value: 'private', label: '私有补充层' }
]
const subjectTypeOptions = [
  { value: 'user', label: '用户' },
  { value: 'department', label: '部门' },
  { value: 'role', label: '角色' },
  { value: 'userGroup', label: '用户组' }
]
const tagOptions = computed(() => props.availableTags.map((tag) => ({ value: tag.id, label: tag.name })))
const grantableTags = computed(() => props.archiveTags.filter((tag) => canGrantTag(props.currentUser, tag)))

async function run(action: () => Promise<unknown>, fallback: string, reload = true) {
  emit('error', '')
  try {
    await action()
    if (reload) emit('changed')
  } catch (ex) {
    emit('error', ex instanceof Error ? ex.message : fallback)
  }
}

function removeTag(tag: ArchiveTag) {
  const layer = tag.layer === 'private' ? 'private' : 'public'
  return run(() => untagArchive(props.iri, tag.id, layer, tag.assignmentOwnerUserId ?? null), '删除标签失败')
}

async function applyTag() {
  if (!selectedTagId.value) return
  tagging.value = true
  await run(() => tagArchive(props.iri, selectedTagId.value!, tagLayer.value), '打标失败')
  tagging.value = false
}

async function createAndMaybeApply() {
  const name = newTagName.value.trim()
  if (!name) return
  creatingTag.value = true
  await run(async () => {
    const tag = await createTag(name)
    newTagName.value = ''
    selectedTagId.value = tag.id
    await tagArchive(props.iri, tag.id, tagLayer.value)
  }, '创建标签失败')
  creatingTag.value = false
}

async function grant(tag: ArchiveTag) {
  grantingId.value = tag.id
  await run(async () => {
    await grantTag(tag.id, grantType.value[tag.id] || 'user', grantSubjectId.value[tag.id] || '')
    grantSubjectId.value[tag.id] = ''
  }, '授权失败', false)
  grantingId.value = ''
}
</script>
```

模板中授权类型选择框改为 `:value="grantType[tag.id] || 'user'"` 加 `@update:value="grantType[tag.id] = $event"`，因为不再预先填默认值。

- [ ] **Step 5: `OrgDetailPage.vue` 和分发页**

把现有 `ArchiveDetailPage.vue` 复制为 `OrgDetailPage.vue`，再做以下删改，其余模板原样保留：

- 删除 `<template v-if="archive.type === 'Person'">` 整块、头像上传 `avatar-actions` 整块。
- 标签 `<section>` 换成 `<TagPanel :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />`。
- 脚本删除分析、通联、头像、标签相关的状态和函数，以及 `load`、`unknownIris`、`onMounted`、`watch`；改用：

```ts
const { schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load } =
  useArchiveDetail(decodedIri, async () => {
    publicDraft.value = { ...(archive.value?.publicValues || {}) }
    privateDraft.value = { ...(archive.value?.privateValues || {}) }
    editingPublic.value = false
    editingPrivate.value = false
  })
```

- 保留 `title`、`avatarSrc`、`sideFacts`、`hasPrivateValues`、`savePublic`、`savePrivate` 和两个取消函数。
- 删除 `<style scoped>` 中的 `.analysis-list` 和 `.comm-stats`。

`ArchiveDetailPage.vue` 全文替换为：

```vue
<template>
  <OrgDetailPage v-if="isOrganization" :iri="iri" />
  <PersonDossierPage v-else :iri="iri" />
</template>
<script setup lang="ts">
import { computed } from 'vue'
import OrgDetailPage from './OrgDetailPage.vue'
import PersonDossierPage from './PersonDossierPage.vue'

const props = defineProps<{ iri: string }>()
const isOrganization = computed(() => decodeURIComponent(props.iri).includes('/id/org/'))
</script>
```

- [ ] **Step 6: 区块基础组件**

`DossierSection.vue`：

```vue
<template>
  <section :id="`dossier-${sectionKey}`" class="dossier-section">
    <header>
      <h3>{{ title }}</h3>
      <span v-if="empty" class="muted">暂无数据</span>
      <div class="dossier-section-actions"><slot name="actions" /></div>
    </header>
    <slot />
  </section>
</template>
<script setup lang="ts">
defineProps<{ sectionKey: string; title: string; empty: boolean }>()
</script>
```

`FieldList.vue`：

```vue
<template>
  <dl v-if="rows.length" class="dossier-fields">
    <div v-for="row in rows" :key="row.property.iri" :class="{ private: row.isPrivate }">
      <dt>{{ row.property.label }}：</dt>
      <dd>
        <template v-for="(item, index) in row.items" :key="index">
          <a v-if="isArchive(item)" :href="appHref(`/archives/${encodeArchiveIri(String(item))}`)">{{ text(row.property.iri, item) }}</a>
          <span v-else>{{ text(row.property.iri, item) }}</span>
          <span v-if="index < row.items.length - 1">、</span>
        </template>
        <span v-if="row.isPrivate" class="private-mark">私有补充</span>
      </dd>
    </div>
  </dl>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import { encodeArchiveIri, type ArchiveView, type SchemaOption, type UiProperty } from '../../api/archive'
import { appHref } from '../../api/paths'
import { overlay } from '../../dossier/overlay'

const props = defineProps<{
  properties: UiProperty[]
  archive: ArchiveView
  options: Record<string, SchemaOption[]>
}>()

const rows = computed(() =>
  props.properties
    .map((property) => ({ property, ...overlay(props.archive, property.iri) }))
    .filter((row) => row.items.length > 0)
)

function isArchive(value: unknown) {
  return typeof value === 'string' && value.startsWith('https://archive.local/id/')
}

function text(iri: string, value: unknown) {
  return props.options[iri]?.find((option) => option.value === value)?.label ?? String(value)
}
</script>
```

`RecordList.vue`：

```vue
<template>
  <div v-if="records.length" class="dossier-records">
    <h4 v-if="showTitle">{{ property.label }}</h4>
    <div v-if="filterable" class="record-filter">
      <span>标签</span>
      <a-button data-test="all-stains" size="small" :type="negativeOnly ? 'default' : 'primary'" @click="negativeOnly = false">全部</a-button>
      <a-button data-test="negative-only" size="small" :type="negativeOnly ? 'primary' : 'default'" @click="negativeOnly = true">负面记录</a-button>
      <span>污点描述</span>
      <a-input v-model:value="keyword" size="small" placeholder="请输入关键字" allow-clear style="width: 200px" />
    </div>
    <article v-for="(record, index) in visible" :key="index" :class="{ private: isPrivate }">
      <span v-if="isPrivate" class="private-mark">私有补充</span>
      <p v-for="field in filled(record)" :key="field.name">
        <span class="muted">{{ field.label }}：</span>
        <a v-if="field.valueType === 'file'" href="#" @click.prevent="open(String(record[field.name]))">查看附件</a>
        <span v-else>{{ display(field, record[field.name]) }}</span>
      </p>
      <a-tag v-if="filterable && isNegative(record)" color="orange">负面记录</a-tag>
      <a-space v-if="editable" class="record-actions">
        <a-button size="small" type="link" @click="emit('edit', record)">编辑</a-button>
        <a-popconfirm title="确定删除这条记录？" @confirm="emit('remove', record)">
          <a-button size="small" type="link" danger>删除</a-button>
        </a-popconfirm>
      </a-space>
    </article>
    <p v-if="error" class="record-error">{{ error }}</p>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { fetchAttachment, type RecordField, type UiProperty } from '../../api/archive'
import type { RecordValue } from '../../dossier/recordOps'
import { IRI } from '../../dossier/sections'

const props = defineProps<{
  property: UiProperty
  items: unknown[]
  isPrivate: boolean
  showTitle?: boolean
  editable?: boolean
}>()
const emit = defineEmits<{ edit: [record: RecordValue]; remove: [record: RecordValue] }>()

const negativeOnly = ref(false)
const keyword = ref('')
const error = ref('')
const filterable = computed(() => props.property.iri === IRI.stain)
const records = computed(() => props.items.filter((item): item is RecordValue => typeof item === 'object' && item !== null))
const visible = computed(() =>
  records.value.filter((record) =>
    !filterable.value ||
    ((!negativeOnly.value || isNegative(record)) && String(record.summary ?? '').includes(keyword.value.trim()))
  )
)

function isNegative(record: RecordValue) {
  return String(record.negative ?? 'true') !== 'false'
}

function filled(record: RecordValue): RecordField[] {
  return (props.property.recordFields ?? []).filter((field) => {
    const value = record[field.name]
    return value !== undefined && value !== null && value !== '' && !(filterable.value && field.name === 'negative')
  })
}

function display(field: RecordField, value: unknown) {
  if (field.valueType === 'boolean') {
    return String(value) === 'true' ? '是' : '否'
  }
  if (field.valueType === 'datetime' && String(value).includes('T')) {
    return new Date(String(value)).toLocaleString()
  }
  return String(value)
}

async function open(url: string) {
  error.value = ''
  try {
    const objectUrl = URL.createObjectURL(await fetchAttachment(url))
    window.open(objectUrl, '_blank', 'noopener')
    setTimeout(() => URL.revokeObjectURL(objectUrl), 60_000)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '附件读取失败'
  }
}
</script>
```

`DossierNav.vue`：

```vue
<template>
  <nav class="dossier-nav">
    <label>显示空面板 <a-switch size="small" :checked="showEmpty" @update:checked="emit('update:showEmpty', Boolean($event))" /></label>
    <template v-for="item in items" :key="item.key">
      <button type="button" :class="{ empty: item.empty, active: active === item.key }" @click="go(item.key)">{{ item.title }}</button>
      <button v-if="item.key === 'resume'" type="button" class="empty" disabled>染色身份</button>
    </template>
  </nav>
</template>
<script setup lang="ts">
import { ref } from 'vue'

defineProps<{ items: { key: string; title: string; empty: boolean }[]; showEmpty: boolean }>()
const emit = defineEmits<{ 'update:showEmpty': [value: boolean] }>()
const active = ref('basic')

function go(key: string) {
  active.value = key
  document.getElementById(`dossier-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}
</script>
```

- [ ] **Step 7: 关系和通联面板**

`RelationPanel.vue`：

```vue
<template>
  <a-alert v-if="error" type="error" :message="error" show-icon />
  <template v-if="analysis && analysis.relatedPersons.length">
    <h4>关系人</h4>
    <ul class="analysis-list">
      <li v-for="(person, index) in analysis.relatedPersons" :key="`${person.iri}-${person.type}-${index}`">
        <a :href="appHref(`/archives/${encodeArchiveIri(person.iri)}`)">{{ person.name }}</a>
        <span>{{ person.typeLabel }}</span>
        <span v-if="person.directionLabel">{{ person.directionLabel }}</span>
        <span v-if="person.layer === 'private'" class="private-mark">私有补充</span>
      </li>
    </ul>
  </template>
  <RelationGraph
    v-if="analysis && analysis.graph.edges.length"
    :nodes="analysis.graph.nodes"
    :edges="analysis.graph.edges"
    @select="emit('select', $event)"
  />
</template>
<script setup lang="ts">
import { encodeArchiveIri, type PersonAnalysis } from '../../api/archive'
import { appHref } from '../../api/paths'
import RelationGraph from '../RelationGraph.vue'

defineProps<{ analysis: PersonAnalysis | null; error: string }>()
const emit = defineEmits<{ select: [iri: string] }>()
</script>
```

原用例要求分析失败时页面仍出现「关系人」。把该断言改为「关系图谱」：失败时没有关系人列表，区块标题仍在。

`CommunicationPanel.vue`：

```vue
<template>
  <a-alert v-if="error || analysis?.statsError" type="error" :message="error || analysis?.statsError || ''" show-icon />
  <div v-if="analysis?.stats && analysis.communications.total" class="comm-stats">
    <div>
      <h4>频次</h4>
      <p>{{ channels.map((item) => `${item.label} ${analysis!.stats!.byChannel[item.value] ?? 0}`).join(' · ') }}</p>
      <p>通话时长 {{ analysis.stats.callDurationSeconds }} 秒</p>
    </div>
    <div>
      <h4>时段</h4>
      <p>小时：{{ buckets(analysis.stats.byHour, hours) }}</p>
      <p>星期：{{ buckets(analysis.stats.byWeekday, weekdays) }}</p>
    </div>
    <div>
      <h4>主要对端</h4>
      <ul class="analysis-list">
        <li v-for="peer in analysis.stats.topPeers" :key="peer.iri">
          <a :href="path(peer.iri)">{{ peer.name }}</a><span>{{ peer.count }} 次</span>
        </li>
      </ul>
    </div>
  </div>
  <ul v-if="analysis?.communications.items.length" class="analysis-list">
    <li v-for="item in analysis.communications.items" :key="item.id">
      <span>{{ new Date(item.occurredAt).toLocaleString() }}</span>
      <span>{{ channels.find((channel) => channel.value === item.channel)?.label ?? item.channel }}</span>
      <span>{{ directions[item.direction] ?? '未知' }}</span>
      <a :href="path(item.peerIri)">{{ item.peerName }}</a>
      <span v-if="item.durationSeconds != null">{{ item.durationSeconds }} 秒</span>
      <span v-else-if="item.size != null">{{ item.size }}</span>
      <span v-if="item.layer === 'private'" class="private-mark">私有补充</span>
    </li>
  </ul>
  <a-pagination
    v-if="analysis && analysis.communications.total > analysis.communications.size"
    :current="analysis.communications.page"
    :page-size="analysis.communications.size"
    :total="analysis.communications.total"
    :show-size-changer="false"
    @change="emit('page', $event)"
  />
</template>
<script setup lang="ts">
import { encodeArchiveIri, type PersonAnalysis } from '../../api/archive'
import { appHref } from '../../api/paths'

defineProps<{ analysis: PersonAnalysis | null; error: string }>()
const emit = defineEmits<{ page: [page: number] }>()

const channels = [
  { value: 'call', label: '通话' },
  { value: 'sms', label: '短信' },
  { value: 'email', label: '邮件' },
  { value: 'im', label: '即时通讯' }
]
const directions: Record<string, string> = { inbound: '呼入', outbound: '呼出' }
const hours = Array.from({ length: 24 }, (_, hour) => `${hour}时`)
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

function buckets(values: number[], labels: string[]) {
  return labels.filter((_, index) => values[index]).map((label) => `${label} ${values[labels.indexOf(label)]}`).join(' · ') || '暂无'
}

function path(iri: string) {
  return appHref(`/archives/${encodeArchiveIri(iri)}`)
}
</script>
```

时段只列出有记录的小时和星期。

- [ ] **Step 8: `PersonDossierPage.vue`**

```vue
<template>
  <div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive && schema" class="person-dossier">
        <aside class="dossier-side">
          <a-button size="small" @click="router.push('/persons')">返回列表</a-button>
          <AvatarImage :src="first(IRI.image)" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <div class="avatar-actions">
            <label v-if="canWrite" class="avatar-upload">上传头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" @change="onAvatar($event, 'public')" />
            </label>
            <label class="avatar-upload">上传私有头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" @change="onAvatar($event, 'private')" />
            </label>
          </div>
          <h2>{{ title }}</h2>
          <p class="muted">{{ first(IRI.alternateName) }}</p>
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label" :class="{ private: fact.isPrivate }">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value || '-' }}<em v-if="fact.isPrivate" class="private-mark">私有补充</em></strong>
            </div>
          </div>
          <TagPanel :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
        </aside>
        <main class="dossier-main">
          <DossierSection v-for="section in shownSections" :key="section.key" :section-key="section.key" :title="section.title" :empty="isEmpty(section)">
            <RelationPanel v-if="section.kind === 'relations'" :analysis="analysis" :error="analysisError" @select="openArchive" />
            <CommunicationPanel v-else-if="section.kind === 'communications'" :analysis="analysis" :error="analysisError" @page="loadAnalysis" />
            <template v-else>
              <FieldList :properties="section.fields" :archive="archive" :options="options" />
              <RecordList v-for="property in section.records" :key="property.iri" :property="property" v-bind="overlay(archive, property.iri)" :show-title="section.records.length > 1 || section.fields.length > 0" />
            </template>
          </DossierSection>
          <section v-if="adminEntries.length" class="dossier-others">
            <h3>他人私有补充</h3>
            <div v-for="entry in adminEntries" :key="entry.userId">
              <h4>用户 {{ entry.userId }}</h4>
              <FieldList :properties="scalarProperties" :archive="othersView(entry.values)" :options="options" />
              <RecordList v-for="property in recordProperties" :key="property.iri" :property="property" :items="asItems(entry.values[property.iri])" :is-private="true" show-title />
            </div>
          </section>
        </main>
        <DossierNav v-model:show-empty="showEmpty" :items="navItems" />
      </div>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ApiError, encodeArchiveIri, fetchPersonAnalysis, uploadAvatar,
  type ArchiveView, type Layer, type PersonAnalysis
} from '../api/archive'
import { useArchiveDetail } from '../archive/useArchiveDetail'
import AvatarImage from '../components/AvatarImage.vue'
import TagPanel from '../components/TagPanel.vue'
import CommunicationPanel from '../components/dossier/CommunicationPanel.vue'
import DossierNav from '../components/dossier/DossierNav.vue'
import DossierSection from '../components/dossier/DossierSection.vue'
import FieldList from '../components/dossier/FieldList.vue'
import RecordList from '../components/dossier/RecordList.vue'
import RelationPanel from '../components/dossier/RelationPanel.vue'
import { asItems, overlay } from '../dossier/overlay'
import { IRI, resolveSections, type ResolvedSection } from '../dossier/sections'

const props = defineProps<{ iri: string }>()
const router = useRouter()
const decodedIri = computed(() => decodeURIComponent(props.iri))
const analysis = ref<PersonAnalysis | null>(null)
const analysisError = ref('')
const showEmpty = ref(true)

const {
  schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load
} = useArchiveDetail(decodedIri, async () => {
  analysis.value = null
  await loadAnalysis(1)
})

const sections = computed(() => (schema.value ? resolveSections(schema.value) : []))
const shownSections = computed(() => sections.value.filter((item) => showEmpty.value || !isEmpty(item)))
const navItems = computed(() =>
  shownSections.value.map((item) => ({ key: item.key, title: item.title, empty: isEmpty(item) }))
)
const scalarProperties = computed(() => schema.value?.properties.filter((item) => item.valueType !== 'record') ?? [])
const recordProperties = computed(() => schema.value?.properties.filter((item) => item.valueType === 'record') ?? [])
const title = computed(() =>
  first(IRI.name)
  || adminEntries.value.map((entry) => String(asItems(entry.values[IRI.name])[0] ?? '')).find(Boolean)
  || '档案详情'
)
const sideFacts = computed(() => [
  fact('机构与职务', [IRI.worksFor, IRI.jobTitle]),
  fact('出生日期', [IRI.birthDate]),
  fact('证件号码', [IRI.identifier]),
  fact('家庭地址', [IRI.address])
])

function first(iri: string) {
  return String(overlay(archive.value, iri).items[0] ?? '')
}

function fact(label: string, iris: string[]) {
  const values = iris.map((iri) => ({ iri, ...overlay(archive.value, iri) }))
  return {
    label,
    isPrivate: values.some((item) => item.isPrivate),
    value: values
      .flatMap(({ iri, items }) => items.map((item) =>
        options.value[iri]?.find((option) => option.value === item)?.label ?? String(item)))
      .join(' ')
  }
}

function isEmpty(section: ResolvedSection) {
  if (section.kind === 'relations') {
    return !analysisError.value && !analysis.value?.graph.edges.length && !analysis.value?.relatedPersons.length
  }
  if (section.kind === 'communications') {
    return !analysisError.value && !analysis.value?.statsError && !analysis.value?.communications.total
  }
  return [...section.fields, ...section.records].every((item) => !overlay(archive.value, item.iri).items.length)
}

function othersView(values: Record<string, unknown>): ArchiveView {
  return { iri: decodedIri.value, type: 'Person', publicValues: {}, privateValues: values }
}

function openArchive(iri: string) {
  router.push(`/archives/${encodeArchiveIri(iri)}`)
}

async function loadAnalysis(page: number) {
  try {
    analysis.value = await fetchPersonAnalysis(decodedIri.value, page, 20)
    analysisError.value = ''
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    analysisError.value = ex instanceof Error ? `分析加载失败：${ex.message}` : '分析加载失败'
  }
}

async function onAvatar(event: Event, layer: Layer) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  try {
    await uploadAvatar(decodedIri.value, file, layer)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '头像上传失败'
  }
}
</script>
```

- [ ] **Step 9: 样式**

追加到 `styles.css` 的媒体查询之前：

```css
.person-dossier {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr) 132px;
  gap: 16px;
  align-items: start;
}
.person-dossier .dossier-side,
.person-dossier .dossier-nav {
  position: sticky;
  top: 16px;
  max-height: calc(100vh - 32px);
  overflow-y: auto;
}
.person-dossier .dossier-side .layer-card { padding: 12px 0; border: 0; text-align: left; }
.person-dossier .dossier-section { scroll-margin-top: 16px; padding: 0 0 18px; overflow: hidden; }
.dossier-section > header { display: flex; align-items: center; gap: 16px; border-bottom: 1px solid var(--line); }
.dossier-section > header h3 {
  margin: 0;
  padding: 8px 32px 8px 18px;
  color: #fff;
  font-size: 16px;
  background: linear-gradient(90deg, #0f56b3, #4c9bef);
  clip-path: polygon(0 0, calc(100% - 18px) 0, 100% 100%, 0 100%);
}
.dossier-section-actions { margin-left: auto; padding-right: 14px; }
.dossier-section > :not(header) { margin: 14px 18px 0; }
.dossier-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 24px; }
.dossier-fields > div { display: flex; padding: 4px 6px; }
.dossier-fields dt { flex: none; font-weight: 600; }
.dossier-fields dd { margin: 0; overflow-wrap: anywhere; }
.dossier-records article { position: relative; padding: 10px 12px; border-bottom: 1px solid var(--line); }
.dossier-records article p { margin: 0 0 4px; white-space: pre-wrap; overflow-wrap: anywhere; }
.record-filter { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 8px; }
.record-error { color: var(--danger); }
.dossier-fields > .private,
.dossier-facts > .private,
.dossier-records article.private { background: #fff4e0; border-left: 3px solid #e08a00; }
.private-mark {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #e08a00;
  color: #fff;
  font-size: 12px;
  font-style: normal;
}
.dossier-nav { display: grid; gap: 2px; padding: 10px; background: var(--card); border: 1px solid var(--line); border-radius: 16px; }
.dossier-nav label { padding-bottom: 8px; font-size: 12px; }
.dossier-nav button { padding: 7px 8px; border: 0; border-radius: 6px; background: none; text-align: left; font-weight: 600; cursor: pointer; }
.dossier-nav button.empty { color: #a3a9b3; font-weight: 400; }
.dossier-nav button.active { background: #0f56b3; color: #fff; }
.dossier-nav button:disabled { cursor: not-allowed; }
.analysis-list { display: grid; gap: 8px; margin: 0; padding: 0; list-style: none; }
.analysis-list li { display: flex; flex-wrap: wrap; gap: 10px; }
.comm-stats { display: grid; gap: 12px; }
```

在 `@media (max-width: 1100px)` 内加：

```css
  .person-dossier { grid-template-columns: 1fr; }
  .person-dossier .dossier-side,
  .person-dossier .dossier-nav { position: static; max-height: none; }
  .dossier-fields { grid-template-columns: 1fr; }
```

- [ ] **Step 10: 确认通过**

Run: `npm test && npm run build`
Expected: 全部 PASS，构建成功。`ArchiveDetailPage.spec.ts` 只有 Step 1 和 Step 7 写明的改动；其他用例若失败，修实现，不改断言。

---

### Task 7: 字段和记录的编辑

**Files:**
- Create: `frontend/src/components/dossier/FieldEditor.vue`、`RecordEditor.vue`
- Modify: `frontend/src/pages/PersonDossierPage.vue`
- Test: `frontend/src/components/dossier/editors.spec.ts`

**Interfaces:**
- Consumes: `saveRecord`、`deleteRecord`、`layerItems`、`uploadAttachment`、`SchemaForm`。
- Produces: 两个编辑器都接收 `iri`、`canWritePublic`，发出 `saved` 和 `close`。

- [ ] **Step 1: 写失败测试**

```ts
import { flushPromises, mount } from '@vue/test-utils'
import type { UiProperty } from '../../api/archive'
import SchemaForm from '../SchemaForm.vue'
import FieldEditor from './FieldEditor.vue'
import RecordEditor from './RecordEditor.vue'

const base = {
  multiValued: true, required: false, deprecated: false, group: '', order: 1,
  showInDetail: true, showInList: false, searchable: false
}
const interest: UiProperty = {
  ...base, iri: 'interest', name: 'interest', label: '兴趣爱好', valueType: 'record',
  recordFields: [
    { name: 'name', label: '名称', valueType: 'string', required: true, order: 1 },
    { name: 'description', label: '说明', valueType: 'string', required: false, order: 2 }
  ]
}
const archive = { iri: 'p1', type: 'Person', publicValues: { phone: '1' }, privateValues: {} }

function stubWrites() {
  const writes: { url: string; body: unknown }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    if (init?.method === 'PUT') writes.push({ url: String(input), body: JSON.parse(String(init.body)) })
    return new Response(JSON.stringify({ code: 0, data: archive }), { status: 200 })
  }))
  return writes
}

test('record editor requires mandatory fields and writes the chosen layer', async () => {
  const writes = stubWrites()
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: true } })
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('名称不能为空')
  expect(writes).toHaveLength(0)

  await wrapper.find('input[type="radio"][value="private"]').setValue(true)
  expect(wrapper.text()).toContain('只显示私有记录')
  await wrapper.find('[data-field="name"]').setValue('围棋')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].url).toContain('/private')
  expect(writes[0].body).toEqual({ interest: [{ name: '围棋' }] })
  expect(wrapper.emitted('saved')).toHaveLength(1)
})

test('users without public permission can only write private', () => {
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: false } })
  expect(wrapper.find('input[value="public"]').attributes('disabled')).toBeDefined()
  expect((wrapper.find('input[value="private"]').element as HTMLInputElement).checked).toBe(true)
})

test('field editor submits only changed properties', async () => {
  const writes = stubWrites()
  const properties = [
    { ...base, iri: 'phone', name: 'phone', label: '手机号', valueType: 'string' },
    { ...base, iri: 'remark', name: 'remark', label: '备注', valueType: 'string' }
  ]
  const wrapper = mount(FieldEditor, { props: { title: '编辑', properties, archive, options: {}, canWritePublic: true } })
  wrapper.findComponent(SchemaForm).vm.$emit('update:values', { phone: ['1'], remark: ['新备注'] })
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].body).toEqual({ remark: ['新备注'] })
})
```

- [ ] **Step 2: 确认失败**

Run: `npx vitest run src/components/dossier/editors.spec.ts`
Expected: FAIL，找不到组件。

- [ ] **Step 3: 实现 `RecordEditor.vue`**

编辑器直接渲染在页面内，由页面决定何时挂载，不使用全局弹窗。

```vue
<template>
  <form class="dossier-editor" @submit.prevent="save">
    <h4>{{ record ? '编辑' : '新增' }}{{ property.label }}</h4>
    <a-radio-group v-model:value="layer" :disabled="Boolean(record)">
      <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      <a-radio value="private">私有补充层</a-radio>
    </a-radio-group>
    <p v-if="layer === 'private' && !record" class="muted">保存后，你在这里只显示私有记录，公开记录不再并列显示。</p>
    <label v-for="field in property.recordFields" :key="field.name">
      <span>{{ field.label }}<em v-if="field.required"> *</em></span>
      <input v-if="field.valueType === 'boolean'" v-model="draft[field.name]" :data-field="field.name" type="checkbox" />
      <template v-else-if="field.valueType === 'file'">
        <input :data-field="field.name" type="file" accept="image/png,image/jpeg,image/webp,image/gif,application/pdf" @change="upload($event, field.name)" />
        <span v-if="draft[field.name]" class="muted">附件已上传</span>
      </template>
      <textarea v-else-if="longFields.includes(field.name)" v-model="draft[field.name]" :data-field="field.name" rows="3" />
      <input v-else v-model="draft[field.name]" :data-field="field.name" :type="inputType(field.valueType)" />
    </label>
    <p v-if="error" class="record-error">{{ error }}</p>
    <a-space>
      <a-button data-test="save" type="primary" :loading="busy" @click="save">保存</a-button>
      <a-button @click="emit('close')">取消</a-button>
    </a-space>
  </form>
</template>
<script setup lang="ts">
import { reactive, ref } from 'vue'
import { uploadAttachment, type Layer, type UiProperty } from '../../api/archive'
import { saveRecord, type RecordValue } from '../../dossier/recordOps'

const props = defineProps<{
  iri: string
  property: UiProperty
  canWritePublic: boolean
  record?: RecordValue
  recordLayer?: Layer
}>()
const emit = defineEmits<{ saved: []; close: [] }>()

const longFields = ['description', 'content', 'summary']
const layer = ref<Layer>(props.recordLayer ?? (props.canWritePublic ? 'public' : 'private'))
const draft = reactive<Record<string, any>>(initialDraft())
const busy = ref(false)
const error = ref('')

function initialDraft(): RecordValue {
  const values: RecordValue = {}
  for (const field of props.property.recordFields ?? []) {
    const value = props.record?.[field.name]
    if (field.valueType === 'boolean') {
      values[field.name] = String(value ?? 'true') !== 'false'
    } else if (field.valueType === 'datetime' && value) {
      values[field.name] = toLocalInput(String(value))
    } else {
      values[field.name] = value ?? ''
    }
  }
  return values
}

function toLocalInput(value: string) {
  const date = new Date(value.includes('T') ? value : `${value}T00:00`)
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}

function inputType(type: string) {
  return type === 'date' ? 'date' : type === 'datetime' ? 'datetime-local' : type === 'number' ? 'number' : 'text'
}

function payload(): RecordValue {
  const result: RecordValue = {}
  for (const field of props.property.recordFields ?? []) {
    const value = draft[field.name]
    const blank = value === undefined || value === null || String(value).trim() === ''
    if (blank) {
      if (field.required) throw new Error(`${field.label}不能为空`)
      continue
    }
    result[field.name] = field.valueType === 'datetime' ? new Date(String(value)).toISOString() : value
  }
  return result
}

async function upload(event: Event, name: string) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  busy.value = true
  error.value = ''
  try {
    draft[name] = (await uploadAttachment(props.iri, file)).url
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '附件上传失败'
  } finally {
    busy.value = false
  }
}

async function save() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await saveRecord(props.iri, props.property.iri, layer.value, payload(), props.record)
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>
```

- [ ] **Step 4: 实现 `FieldEditor.vue`**

```vue
<template>
  <div class="dossier-editor">
    <h4>{{ title }}</h4>
    <a-radio-group v-model:value="layer">
      <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      <a-radio value="private">私有补充层</a-radio>
    </a-radio-group>
    <p v-if="hasPrivate && layer === 'public'" class="muted">部分字段已有私有补充，保存公开值后，页面仍优先显示私有值。</p>
    <SchemaForm
      :key="layer"
      :schema="{ type: 'Person', version: '', properties: editable }"
      :values="original"
      :readonly="false"
      :options="options"
      @update:values="draft = $event"
    />
    <p v-if="error" class="record-error">{{ error }}</p>
    <a-space>
      <a-button data-test="save" type="primary" :loading="busy" @click="save">保存</a-button>
      <a-button @click="emit('close')">取消</a-button>
    </a-space>
  </div>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  putPrivate, putPublic, type ArchiveView, type Layer, type SchemaOption, type UiProperty
} from '../../api/archive'
import { asItems, layerItems } from '../../dossier/overlay'
import SchemaForm from '../SchemaForm.vue'

const props = defineProps<{
  title: string
  properties: UiProperty[]
  archive: ArchiveView
  options: Record<string, SchemaOption[]>
  canWritePublic: boolean
}>()
const emit = defineEmits<{ saved: []; close: [] }>()

const layer = ref<Layer>(props.canWritePublic ? 'public' : 'private')
const editable = computed(() => props.properties.filter((item) => !item.deprecated))
const original = computed(() =>
  Object.fromEntries(editable.value.map((item) => [item.iri, layerItems(props.archive, item.iri, layer.value)]))
)
const hasPrivate = computed(() => editable.value.some((item) => layerItems(props.archive, item.iri, 'private').length))
const draft = ref<Record<string, unknown>>({ ...original.value })
const busy = ref(false)
const error = ref('')

watch(layer, () => {
  draft.value = { ...original.value }
})

async function save() {
  const changed = Object.fromEntries(
    editable.value
      .map((item) => [item.iri, asItems(draft.value[item.iri])] as const)
      .filter(([iri, items]) => JSON.stringify(items) !== JSON.stringify(original.value[iri]))
  )
  if (!Object.keys(changed).length) {
    emit('close')
    return
  }
  busy.value = true
  error.value = ''
  try {
    await (layer.value === 'private' ? putPrivate : putPublic)(props.archive.iri, changed)
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>
```

- [ ] **Step 5: 接入人物页**

脚本新增：

```ts
type Editing =
  | { kind: 'fields'; key: string; title: string; properties: UiProperty[] }
  | { kind: 'record'; key: string; property: UiProperty; record?: RecordValue; layer?: Layer }
const editing = ref<Editing | null>(null)

async function onSaved() {
  editing.value = null
  await load()
}

async function removeRecord(property: UiProperty, record: RecordValue) {
  try {
    const layer: Layer = overlay(archive.value, property.iri).isPrivate ? 'private' : 'public'
    await deleteRecord(decodedIri.value, property.iri, layer, record)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

function editRecord(key: string, property: UiProperty, record: RecordValue) {
  const layer: Layer = overlay(archive.value, property.iri).isPrivate ? 'private' : 'public'
  editing.value = { kind: 'record', key, property, record, layer }
}

function canEdit(property: UiProperty) {
  return canWrite.value || overlay(archive.value, property.iri).isPrivate
}

const uploads = ['reports', 'health', 'biometrics', 'handwriting']
```

并补导入：`UiProperty` 类型、`deleteRecord` 和 `RecordValue`、`sideProperties`、两个编辑器。

侧栏的 `<TagPanel` 之前加：

```vue
          <a-button size="small" @click="editing = { kind: 'fields', key: 'side', title: '编辑身份信息', properties: sideProperties(schema) }">编辑身份信息</a-button>
          <FieldEditor v-if="editing?.kind === 'fields' && editing.key === 'side'" :title="editing.title" :properties="editing.properties" :archive="archive" :options="options" :can-write-public="canWrite" @saved="onSaved" @close="editing = null" />
```

`DossierSection` 内，在 `RelationPanel` 之前加操作和编辑器：

```vue
            <template #actions>
              <a-space v-if="section.kind === 'values'">
                <a-button v-if="section.fields.length" size="small" @click="editing = { kind: 'fields', key: section.key, title: `编辑${section.title}`, properties: section.fields }">编辑</a-button>
                <a-button v-for="property in section.records" :key="property.iri" size="small" type="primary" @click="editing = { kind: 'record', key: section.key, property }">
                  {{ uploads.includes(section.key) ? '上传' : '新增' }}{{ section.records.length > 1 ? property.label : '' }}
                </a-button>
              </a-space>
            </template>
            <FieldEditor v-if="editing?.kind === 'fields' && editing.key === section.key" :title="editing.title" :properties="editing.properties" :archive="archive" :options="options" :can-write-public="canWrite" @saved="onSaved" @close="editing = null" />
            <RecordEditor v-if="editing?.kind === 'record' && editing.key === section.key" :key="editing.property.iri + JSON.stringify(editing.record ?? '')" :iri="archive.iri" :property="editing.property" :record="editing.record" :record-layer="editing.layer" :can-write-public="canWrite" @saved="onSaved" @close="editing = null" />
```

因为下面用的是 `v-if / v-else-if / v-else` 链，编辑器必须放在 `RelationPanel` 之前，不能插进链中间。

区块内的 `RecordList` 加：

```vue
:editable="canEdit(property)" @edit="editRecord(section.key, property, $event)" @remove="removeRecord(property, $event)"
```

`styles.css` 追加：

```css
.dossier-editor { display: grid; gap: 10px; padding: 14px; border: 1px solid var(--line); border-radius: 10px; background: #f6f9fe; text-align: left; }
.dossier-editor label { display: grid; gap: 4px; }
.dossier-editor label em { color: var(--danger); }
.dossier-editor input:not([type='checkbox']):not([type='radio']):not([type='file']):not(.ant-select-selection-search-input),
.dossier-editor textarea { padding: 6px 8px; border: 1px solid #cdd5e0; border-radius: 6px; }
.dossier-editor input[type='checkbox'] { justify-self: start; }
```

- [ ] **Step 6: 确认通过**

Run: `npm test && npm run build`
Expected: PASS，构建成功。

---

### Task 8: 新增关系和通联的界面

**Files:**
- Create: `frontend/src/components/dossier/PeerEditor.vue`
- Modify: `frontend/src/pages/PersonDossierPage.vue`
- Test: `frontend/src/components/dossier/PeerEditor.spec.ts`

**Interfaces:**
- Consumes: `addRelation`、`addCommunication`、`searchArchives`。

- [ ] **Step 1: 写失败测试**

```ts
import { flushPromises, mount } from '@vue/test-utils'
import PeerEditor from './PeerEditor.vue'

function stub() {
  const posts: { url: string; body: Record<string, unknown> }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    if (init?.method === 'POST') posts.push({ url: String(input), body: JSON.parse(String(init.body)) })
    return new Response(JSON.stringify({
      code: 0,
      data: { items: [{ iri: 'p1', displayName: '自己' }, { iri: 'p2', displayName: '乙' }], total: 2, page: 1, size: 20 }
    }), { status: 200 })
  }))
  return posts
}

test('relation editor excludes self and posts direction only for superior', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  expect(wrapper.findAll('[data-field="peer"] option').map((item) => item.text())).toEqual(['请选择', '乙'])
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('请选择对端人物')

  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-field="type"]').setValue('superior')
  await wrapper.find('[data-field="relation-direction"]').setValue('subordinate')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[0].url).toContain('/relations')
  expect(posts[0].body).toEqual({ peerIri: 'p2', type: 'superior', direction: 'subordinate', layer: 'public' })
  expect(wrapper.emitted('saved')).toHaveLength(1)
})

test('communication editor requires time and posts ISO time', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'communications', canWritePublic: false } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('请填写发生时间')
  await wrapper.find('[data-field="occurredAt"]').setValue('2026-12-01T08:00')
  await wrapper.find('[data-field="amount"]').setValue('60')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[0].url).toContain('/communications')
  expect(posts[0].body).toEqual({
    peerIri: 'p2', channel: 'call', direction: 'outbound', durationSeconds: 60, layer: 'private',
    occurredAt: new Date('2026-12-01T08:00').toISOString()
  })
})
```

- [ ] **Step 2: 确认失败**

Run: `npx vitest run src/components/dossier/PeerEditor.spec.ts`
Expected: FAIL，找不到组件。

- [ ] **Step 3: 实现 `PeerEditor.vue`**

```vue
<template>
  <form class="dossier-editor" @submit.prevent="save">
    <h4>{{ kind === 'relations' ? '新增关系' : '新增通联' }}</h4>
    <a-radio-group v-model:value="layer">
      <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      <a-radio value="private">私有补充层</a-radio>
    </a-radio-group>
    <label><span>查找人物</span>
      <input v-model="keyword" data-field="keyword" placeholder="输入姓名后回车" @keydown.enter.prevent="search" />
    </label>
    <label><span>对端人物 *</span>
      <select v-model="peerIri" data-field="peer">
        <option value="">请选择</option>
        <option v-for="peer in peers" :key="peer.iri" :value="peer.iri">{{ peer.displayName || peer.iri }}</option>
      </select>
    </label>
    <template v-if="kind === 'relations'">
      <label><span>关系类型</span>
        <select v-model="type" data-field="type">
          <option value="family">亲属</option>
          <option value="colleague">同事</option>
          <option value="classmate">同学</option>
          <option value="superior">上下级</option>
          <option value="associate">其他关联</option>
        </select>
      </label>
      <label v-if="type === 'superior'"><span>当前人物是</span>
        <select v-model="relationDirection" data-field="relation-direction">
          <option value="superior">上级</option>
          <option value="subordinate">下级</option>
        </select>
      </label>
    </template>
    <template v-else>
      <label><span>渠道</span>
        <select v-model="channel" data-field="channel">
          <option value="call">通话</option>
          <option value="sms">短信</option>
          <option value="email">邮件</option>
          <option value="im">即时通讯</option>
        </select>
      </label>
      <label><span>发生时间 *</span><input v-model="occurredAt" data-field="occurredAt" type="datetime-local" /></label>
      <label><span>方向</span>
        <select v-model="direction" data-field="direction">
          <option value="outbound">呼出</option>
          <option value="inbound">呼入</option>
          <option value="unknown">未知</option>
        </select>
      </label>
      <label><span>{{ channel === 'call' ? '时长（秒）' : '篇幅' }}</span>
        <input v-model="amount" data-field="amount" type="number" min="0" step="1" />
      </label>
    </template>
    <p v-if="error" class="record-error">{{ error }}</p>
    <a-space>
      <a-button data-test="save" type="primary" :loading="busy" @click="save">保存</a-button>
      <a-button @click="emit('close')">取消</a-button>
    </a-space>
  </form>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import {
  addCommunication, addRelation, searchArchives, type ArchiveListItem, type Layer
} from '../../api/archive'

const props = defineProps<{ iri: string; kind: 'relations' | 'communications'; canWritePublic: boolean }>()
const emit = defineEmits<{ saved: []; close: [] }>()

const layer = ref<Layer>(props.canWritePublic ? 'public' : 'private')
const keyword = ref('')
const peers = ref<ArchiveListItem[]>([])
const peerIri = ref('')
const type = ref('colleague')
const relationDirection = ref('superior')
const channel = ref('call')
const occurredAt = ref('')
const direction = ref('outbound')
const amount = ref<string | number>('')
const busy = ref(false)
const error = ref('')

async function search() {
  error.value = ''
  try {
    const page = await searchArchives({ type: 'Person', q: keyword.value.trim() || undefined, page: 1, size: 20 })
    peers.value = page.items.filter((item) => item.iri !== props.iri)
    if (!peers.value.some((item) => item.iri === peerIri.value)) {
      peerIri.value = ''
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '查找人物失败'
  }
}

async function save() {
  if (busy.value) return
  error.value = ''
  if (!peerIri.value) {
    error.value = '请选择对端人物'
    return
  }
  if (props.kind === 'communications' && !occurredAt.value) {
    error.value = '请填写发生时间'
    return
  }
  busy.value = true
  try {
    if (props.kind === 'relations') {
      await addRelation(props.iri, {
        peerIri: peerIri.value,
        type: type.value,
        ...(type.value === 'superior' ? { direction: relationDirection.value } : {}),
        layer: layer.value
      })
    } else {
      const measure = amount.value === '' ? {} : { [channel.value === 'call' ? 'durationSeconds' : 'size']: Number(amount.value) }
      await addCommunication(props.iri, {
        peerIri: peerIri.value,
        channel: channel.value,
        occurredAt: new Date(occurredAt.value).toISOString(),
        direction: direction.value,
        ...measure,
        layer: layer.value
      })
    }
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}

onMounted(search)
</script>
```

- [ ] **Step 4: 接入人物页**

`Editing` 类型加一项：

```ts
  | { kind: 'peer'; key: string; target: 'relations' | 'communications' }
```

`#actions` 插槽中的 `<a-space v-if="section.kind === 'values'">` 后加：

```vue
              <a-button v-else size="small" type="primary" @click="editing = { kind: 'peer', key: section.key, target: section.kind }">新增</a-button>
```

两个编辑器之后、`RelationPanel` 之前加：

```vue
            <PeerEditor v-if="editing?.kind === 'peer' && editing.key === section.key" :iri="archive.iri" :kind="editing.target" :can-write-public="canWrite" @saved="onSaved" @close="editing = null" />
```

`styles.css` 的 `.dossier-editor textarea` 选择器后补 `.dossier-editor select`，使用同一组样式。

- [ ] **Step 5: 确认通过**

Run: `npm test && npm run build`
Expected: PASS，构建成功。

---

### Task 9: 整体验证

**Files:** 无新增；只修验证中发现的问题。

- [ ] **Step 1: 全量测试**

Run: `cd backend && mvn test`，再 `cd ../frontend && npm test && npm run build`
Expected: 全部通过。

- [ ] **Step 2: 重启本地后端**

先用 `lsof -nP -iTCP:8080 -sTCP:LISTEN` 确认当前进程属于本项目，再停止并按 `scripts/start-local.sh` 的方式启动。
Run: `curl -s http://127.0.0.1:8080/DynamicOntologyArchiveService/rest/api/health`
Expected: 返回正常。首次启动后本体版本加 1；再次重启版本不变。

- [ ] **Step 3: 浏览器核对**

打开 `http://127.0.0.1:5173/dynamicontologyarchive/persons`，新建一个测试人物，在它上面检查，不改动现有人物：

- 三栏布局，18 个区块的顺序与原型一致；没有「人物画像」和「帮我分析」
- 导航点击定位；关闭「显示空面板」后只剩有值的区块
- 公开层写手机号，再写私有手机号：只显示私有值，标记醒目
- 新增、编辑、删除一条教育经历；上传一份 PDF 调研报告并打开
- 给测试人物新增一条关系和一条通联，图谱和统计随之更新
- 用无公开写权限的账号打开：公开层不可选，看不到他人的私有值
- 机构详情与改动前一致；列表页「新建人物」表单没有结构化记录字段
- 窗口缩到 1100px 以下时变为单栏，内容不溢出

每项截图留存。浏览器不可用时如实说明哪些没有核对。

- [ ] **Step 4: 检查点**

Run: `git status --short`
Expected: 只多出本计划列出的文件；原有未提交改动仍在。向用户汇报结果，由用户决定是否提交。
