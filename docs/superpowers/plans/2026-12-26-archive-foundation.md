# 档案基础能力 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 先交付可运行的人物与组织机构档案底座：平台登录鉴权、Schema.org 本体与页面模式、公开/私有分层读写，以及按模式自动渲染的前端。

**Architecture:** Spring Boot 服务通过平台适配层对接 `platform-mocks` 或真实用户平台。本体以 Schema.org Person / Organization 为核心，页面模式由已发布本体生成。档案事实写入 Jena TDB2，业务元数据写入 PostgreSQL。前端 Vue 3 + Ant Design Vue 只消费模式和 IRI，不写死业务字段。

**Tech Stack:** Java 21、Spring Boot 3.3、Maven、JUnit 5、PostgreSQL 16、Apache Jena 5、Vue 3、Ant Design Vue 4、Vite、platform-mocks:11010

## Global Constraints

- 场景：人物与组织机构情报 / 知识库
- 部署：组织级，多用户、多角色
- 本体：OWL/RDF，推理，一致性检查，语义互操作
- 技术栈：后端 Java；前端 Vue 3 + Ant Design Vue
- 档案展示：模式驱动。本体发布后，详情、编辑、列表和检索条件自动跟随属性变化
- 身份平台：已有用户平台；本地对照 `platform-mocks`
- 第一期模型：人物复用 Schema.org Person，组织机构复用 Schema.org Organization；Wikidata 第一期只做对齐预留；本地只补档案业务类
- 本体来源：Schema.org 为主词汇；Wikidata 属性放到后续；业务扩展用本地命名空间
- 组织机构档案：与人物档案同构：动态属性、公开/私有分层、标签授权、智能体抽取、模式驱动页面
- 档案分层：同一人物主体；公开层共享，导入内容作为私有补充层
- 超管：`ADMIN` 可见全部标签，且可查看所有用户私有补充层
- 平台部门树只用于身份和授权，不作为情报组织机构档案
- 本地依赖：`platform-mocks` 端口 `11010`
- 成功响应：`{ "code": 0, "data": ..., "message": "success" }`
- TGT 失效：`code=401`
- 人物实例 IRI：`https://archive.local/id/person/{uuid}`
- 组织机构实例 IRI：`https://archive.local/id/org/{uuid}`
- 本地档案命名空间：`https://archive.local/ontology/archive#`
- Schema.org 命名空间：`https://schema.org/`
- 本计划不实现标签、抽取专家、Elasticsearch、自动打标；这些分别进入后续计划

## Scope Split

规格包含多个可独立交付的子系统。本计划只覆盖建设顺序 1–4，完成后应能登录、维护本体扩展属性、读写分层档案，并在前端看到动态字段。后续计划：

1. `docs/superpowers/plans/2026-12-26-archive-tags.md`：标签与可见性授权
2. `docs/superpowers/plans/2026-12-26-archive-extraction.md`：千寻抽取、批量队列、审核入库
3. `docs/superpowers/plans/2026-12-26-archive-search-agents.md`：Elasticsearch 投影、增量打标、本体建议与审核辅助

## File Structure

- Create: `backend/pom.xml` — 后端依赖与测试配置
- Create: `backend/src/main/resources/application.yml` — 平台、数据库、TDB2 路径
- Create: `backend/src/main/java/com/archive/ArchiveApplication.java` — 启动类
- Create: `backend/src/main/java/com/archive/platform/PlatformClient.java` — 用户平台 HTTP 适配
- Create: `backend/src/main/java/com/archive/platform/AuthInterceptor.java` — TGT 校验与当前用户
- Create: `backend/src/main/java/com/archive/platform/CurrentUser.java` — 当前用户模型
- Create: `backend/src/main/java/com/archive/ontology/OntologyService.java` — 本体加载、扩展、发布、页面模式
- Create: `backend/src/main/java/com/archive/ontology/UiSchema.java` — 页面模式 DTO
- Create: `backend/src/main/java/com/archive/archive/ArchiveService.java` — 人物/机构分层读写
- Create: `backend/src/main/java/com/archive/archive/VisibilityFilter.java` — 公开层与私有层过滤
- Create: `backend/src/main/java/com/archive/web/*.java` — REST 接口
- Create: `backend/src/main/resources/ontology/schemaorg-core.ttl` — 第一期 Schema.org 核心属性
- Create: `backend/src/main/resources/db/schema.sql` — 主体索引与分层归属
- Create: `frontend/package.json`、`frontend/src/**` — 模式驱动页面
- Test: `backend/src/test/java/com/archive/**`

---

### Task 1: 后端工程骨架与健康检查

**Files:**
- Create: `backend/pom.xml`
- Create: `backend/src/main/java/com/archive/ArchiveApplication.java`
- Create: `backend/src/main/resources/application.yml`
- Create: `backend/src/main/java/com/archive/web/HealthController.java`
- Test: `backend/src/test/java/com/archive/web/HealthControllerTest.java`

**Interfaces:**
- Consumes: 无
- Produces: `GET /api/health` 返回 `{"status":"up"}`；Spring Boot 应用可启动

- [ ] **Step 1: Write the failing test**

```java
package com.archive.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class HealthControllerTest {
    @Autowired MockMvc mvc;

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/api/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("up"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=HealthControllerTest test`
Expected: FAIL，原因是工程或接口尚不存在

- [ ] **Step 3: Write minimal implementation**

`backend/pom.xml` 使用 Spring Boot 3.3.5、Java 21、`spring-boot-starter-web`、`spring-boot-starter-test`。

```java
package com.archive;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ArchiveApplication {
    public static void main(String[] args) {
        SpringApplication.run(ArchiveApplication.class, args);
    }
}
```

```java
package com.archive.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
public class HealthController {
    @GetMapping("/api/health")
    public Map<String, String> health() {
        return Map.of("status", "up");
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=HealthControllerTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend
git commit -m "chore: scaffold archive backend health endpoint"
```

---

### Task 2: 平台适配与登录校验

**Files:**
- Create: `backend/src/main/java/com/archive/platform/CurrentUser.java`
- Create: `backend/src/main/java/com/archive/platform/PlatformClient.java`
- Create: `backend/src/main/java/com/archive/platform/AuthInterceptor.java`
- Create: `backend/src/main/java/com/archive/web/AuthController.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/pom.xml`
- Test: `backend/src/test/java/com/archive/platform/PlatformClientTest.java`
- Test: `backend/src/test/java/com/archive/web/AuthControllerTest.java`

**Interfaces:**
- Consumes: `platform-mocks` 的 `POST /CloudUserManagement/rest/UserManageRestService/loginVerify`、`POST /CloudAuthorization/rest/CloudAuthorizationRestService/checkPermissions`
- Produces:
  - `CurrentUser(long userId, String loginName, String trueName, long departmentId, List<String> roles, Set<String> permissions)`
  - `PlatformClient.loginVerify(String tgt, String userId, String loginName): CurrentUser`
  - `PlatformClient.hasPermission(CurrentUser user, String permission): boolean`
  - 请求头：`userId`、`loginName`、`tgt`
  - 无权限返回 403；TGT 失效返回 401

- [ ] **Step 1: Write the failing test**

```java
package com.archive.platform;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;

class PlatformClientTest {
    @Test
    void loginVerifyReadsAdminProfile() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        CurrentUser user = client.loginVerify("mock-tgt-admin", "1", "admin");
        assertEquals(1L, user.userId());
        assertEquals("admin", user.loginName());
        assertTrue(user.roles().contains("ADMIN"));
    }

    @Test
    void expiredTgtThrowsUnauthorized() {
        PlatformClient client = new PlatformClient(
            RestClient.builder().baseUrl("http://127.0.0.1:11010").build()
        );
        assertThrows(UnauthorizedException.class,
            () -> client.loginVerify("expired", "1", "admin"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

先启动 mock：

```bash
cd platform-mocks
javac -encoding UTF-8 -d out src/mock/PlatformMockServer.java
java -cp out mock.PlatformMockServer 11010 data/users.json
```

Run: `cd backend && mvn -q -Dtest=PlatformClientTest test`
Expected: FAIL，`PlatformClient` 不存在

- [ ] **Step 3: Write minimal implementation**

```java
package com.archive.platform;

import java.util.List;
import java.util.Set;

public record CurrentUser(
    long userId,
    String loginName,
    String trueName,
    long departmentId,
    List<String> roles,
    Set<String> permissions
) {
    public boolean isAdmin() {
        return roles.contains("ADMIN") || permissions.contains("*");
    }
}
```

`PlatformClient` 核心实现：

```java
public CurrentUser loginVerify(String tgt, String userId, String loginName) {
    Map<?, ?> body = rest.post()
        .uri("/CloudUserManagement/rest/UserManageRestService/loginVerify")
        .header("userId", userId)
        .header("loginName", loginName)
        .body(Map.of("tgt", tgt, "userId", userId, "loginName", loginName))
        .retrieve()
        .body(Map.class);
    int code = ((Number) body.get("code")).intValue();
    if (code == 401) throw new UnauthorizedException("tgt expired");
    Map<?, ?> data = (Map<?, ?>) body.get("data");
    return new CurrentUser(
        ((Number) data.get("userId")).longValue(),
        String.valueOf(data.get("loginName")),
        String.valueOf(data.get("trueName")),
        ((Number) data.get("departmentId")).longValue(),
        ((List<?>) data.get("roles")).stream()
            .map(r -> String.valueOf(((Map<?, ?>) r).get("roleCode")))
            .toList(),
        Set.of()
    );
}
```

`AuthInterceptor` 从请求头读取 `tgt`、`userId`、`loginName`，失败写 401。`application.yml`：

```yaml
archive:
  platform:
    base-url: http://127.0.0.1:11010
```

本地 mock 用户默认权限尚未包含 `archive:read`。测试里对 `ADMIN` 的 `*` 视为拥有全部功能权限；非管理员在后续任务接入真实权限码前，先把 `archive:read`、`archive:write`、`archive:import`、`ontology:manage` 作为本地开发开关 `archive.platform.dev-grant-all=true` 授予已登录用户。生产关闭该开关。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=PlatformClientTest,AuthControllerTest test`
Expected: PASS。`expired` 得到 401；`admin` 可访问 `/api/me`

- [ ] **Step 5: Commit**

```bash
git add backend
git commit -m "feat: authenticate archive requests through platform mocks"
```

---

### Task 3: Schema.org 本体与页面模式

**Files:**
- Create: `backend/src/main/resources/ontology/schemaorg-core.ttl`
- Create: `backend/src/main/java/com/archive/ontology/UiSchema.java`
- Create: `backend/src/main/java/com/archive/ontology/OntologyService.java`
- Create: `backend/src/main/java/com/archive/web/OntologyController.java`
- Modify: `backend/pom.xml`
- Test: `backend/src/test/java/com/archive/ontology/OntologyServiceTest.java`

**Interfaces:**
- Consumes: 已发布本体文件
- Produces:
  - `OntologyService.uiSchema(String type)`，`type` 为 `Person` 或 `Organization`
  - `UiSchema(String type, String version, List<UiProperty> properties)`
  - `UiProperty(String iri, String name, String label, String valueType, boolean multiValued, boolean required, boolean deprecated, String group, int order, boolean showInDetail, boolean showInList, boolean searchable)`
  - `POST /api/ontology/properties` 新增本地扩展属性，需要 `ontology:manage`
  - `POST /api/ontology/publish` 发布并做一致性检查
  - `GET /api/ontology/schema?type=Person|Organization`

- [ ] **Step 1: Write the failing test**

```java
package com.archive.ontology;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OntologyServiceTest {
    @Test
    void personSchemaUsesSchemaOrgName() {
        OntologyService service = OntologyService.loadDefault();
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name") && p.required()));
        assertTrue(schema.properties().stream()
            .noneMatch(p -> p.iri().contains("personName")));
    }

    @Test
    void publishedLocalPropertyAppearsInSchema() {
        OntologyService service = OntologyService.loadDefault();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        service.publish();
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().endsWith("riskLevel") && p.label().equals("风险等级")));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=OntologyServiceTest test`
Expected: FAIL，`OntologyService` 不存在

- [ ] **Step 3: Write minimal implementation**

`schemaorg-core.ttl` 至少包含规格 5.2 与 5.3 的全部属性，例如：

```turtle
@prefix schema: <https://schema.org/> .
@prefix owl: <http://www.w3.org/2002/07/owl#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

schema:Person a owl:Class .
schema:Organization a owl:Class .
schema:EducationalOrganization a owl:Class ; rdfs:subClassOf schema:Organization .
schema:name a owl:DatatypeProperty ; rdfs:label "显示名" .
schema:alternateName a owl:DatatypeProperty ; rdfs:label "别名" .
schema:email a owl:DatatypeProperty ; rdfs:label "邮箱" .
schema:worksFor a owl:ObjectProperty ; rdfs:label "任职机构" .
schema:legalName a owl:DatatypeProperty ; rdfs:label "法定名称" .
schema:parentOrganization a owl:ObjectProperty ; rdfs:label "上级机构" .
```

`OntologyService.loadDefault()` 读取该文件。`addLocalProperty` 只接受 `https://archive.local/ontology/archive#` 前缀，拒绝 `archive:personName` 这类同义属性。`publish()` 用 Jena 检查新增属性是否有 label 和 range；失败则版本不切换。`uiSchema` 输出当前已发布版本。`pom.xml` 增加 `org.apache.jena:apache-jena-libs:5.1.0`。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=OntologyServiceTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend
git commit -m "feat: publish Schema.org person and organization UI schemas"
```

---

### Task 4: 分层档案读写与可见性

**Files:**
- Create: `backend/src/main/resources/db/schema.sql`
- Create: `backend/src/main/java/com/archive/archive/ArchiveService.java`
- Create: `backend/src/main/java/com/archive/archive/VisibilityFilter.java`
- Create: `backend/src/main/java/com/archive/web/ArchiveController.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/pom.xml`
- Test: `backend/src/test/java/com/archive/archive/ArchiveServiceTest.java`

**Interfaces:**
- Consumes: `CurrentUser`、`OntologyService.uiSchema`
- Produces:
  - `ArchiveService.create(String type, Map<String,Object> publicValues, CurrentUser user): String iri`
  - `ArchiveService.putPrivate(String iri, Map<String,Object> values, CurrentUser user)`
  - `ArchiveService.getVisible(String iri, CurrentUser user): ArchiveView`
  - `ArchiveView(String iri, String type, Map<String,Object> publicValues, Map<String,Object> privateValues, Map<String, Map<String,Object>> adminPrivateByUser)`
  - 普通用户看不到他人私有值；`ADMIN` 可看到全部私有补充
  - 详情不存在或完全不可见时返回 404

- [ ] **Step 1: Write the failing test**

```java
package com.archive.archive;

import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveServiceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void privateLayerIsHiddenFromOtherUsers() {
        ArchiveService service = ArchiveService.inMemory();
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        ArchiveView other = service.getVisible(iri, lisi);
        ArchiveView adminView = service.getVisible(iri, admin);

        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
        assertEquals("赵六", other.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && mvn -q -Dtest=ArchiveServiceTest test`
Expected: FAIL，`ArchiveService` 不存在

- [ ] **Step 3: Write minimal implementation**

`schema.sql`：

```sql
CREATE TABLE archive_subject (
  iri TEXT PRIMARY KEY,
  subject_type TEXT NOT NULL,
  display_name TEXT NOT NULL,
  created_by BIGINT NOT NULL
);

CREATE TABLE archive_private_owner (
  iri TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  PRIMARY KEY (iri, owner_user_id)
);
```

`ArchiveService.inMemory()` 供单测使用。事实模型：每条值带 `layer=public|private` 和 `ownerUserId`。`VisibilityFilter.apply`：

- 始终返回公开值
- 仅返回 `ownerUserId == currentUser.userId` 的私有值
- `currentUser.isAdmin()` 时填充 `adminPrivateByUser`

写入前用 `OntologyService` 校验属性 IRI 属于当前已发布模式且未停用。`ArchiveController`：

- `POST /api/persons`、`POST /api/orgs`
- `PUT /api/archives/{iri}/private`
- `GET /api/archives/{iri}`

`application.yml` 增加 PostgreSQL 与 TDB2 路径；本任务测试继续走 in-memory，集成配置留给本地启动。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd backend && mvn -q -Dtest=ArchiveServiceTest test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend
git commit -m "feat: store layered person and organization archives"
```

---

### Task 5: 模式驱动前端

**Files:**
- Create: `frontend/package.json`
- Create: `frontend/vite.config.ts`
- Create: `frontend/index.html`
- Create: `frontend/src/main.ts`
- Create: `frontend/src/api/archive.ts`
- Create: `frontend/src/components/SchemaForm.vue`
- Create: `frontend/src/pages/ArchiveDetailPage.vue`
- Create: `frontend/src/pages/ArchiveListPage.vue`
- Create: `frontend/src/pages/OntologyAdminPage.vue`
- Test: `frontend/src/components/SchemaForm.spec.ts`

**Interfaces:**
- Consumes: `GET /api/ontology/schema?type=Person|Organization`、`GET /api/archives/{iri}`、`PUT /api/archives/{iri}/private`
- Produces: 详情/编辑页按 `UiSchema.properties` 渲染；新增 `riskLevel` 并发布后，不改前端代码即可显示

- [ ] **Step 1: Write the failing test**

```ts
import { mount } from '@vue/test-utils'
import SchemaForm from './SchemaForm.vue'

test('renders labels from schema instead of hard-coded fields', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: {
        type: 'Person',
        version: '1',
        properties: [
          { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
          { iri: 'https://archive.local/ontology/archive#riskLevel', name: 'riskLevel', label: '风险等级', valueType: 'string', multiValued: false, required: false, deprecated: false, group: '扩展', order: 2, showInDetail: true, showInList: false, searchable: true }
        ]
      },
      values: {
        'https://schema.org/name': '赵六',
        'https://archive.local/ontology/archive#riskLevel': '高'
      },
      readonly: true
    }
  })
  expect(wrapper.text()).toContain('显示名')
  expect(wrapper.text()).toContain('风险等级')
  expect(wrapper.text()).toContain('赵六')
  expect(wrapper.text()).toContain('高')
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd frontend && npm install && npm test -- SchemaForm.spec.ts`
Expected: FAIL，`SchemaForm.vue` 不存在

- [ ] **Step 3: Write minimal implementation**

`frontend/package.json` 使用 `vue@3`、`ant-design-vue@4`、`vite`、`vitest`、`@vue/test-utils`。

`SchemaForm.vue`：

```vue
<template>
  <a-form layout="vertical">
    <a-form-item
      v-for="prop in visibleProperties"
      :key="prop.iri"
      :label="prop.label"
      :required="prop.required"
    >
      <span v-if="readonly">{{ values[prop.iri] ?? '' }}</span>
      <a-input v-else-if="prop.valueType === 'string' || prop.valueType === 'url'" v-model:value="model[prop.iri]" />
      <a-input-number v-else-if="prop.valueType === 'number'" v-model:value="model[prop.iri]" />
      <a-date-picker v-else-if="prop.valueType === 'date'" v-model:value="model[prop.iri]" />
      <a-switch v-else-if="prop.valueType === 'boolean'" v-model:checked="model[prop.iri]" />
      <a-select v-else v-model:value="model[prop.iri]" />
    </a-form-item>
  </a-form>
</template>
<script setup lang="ts">
import { computed, reactive, watch } from 'vue'
const props = defineProps<{ schema: any; values: Record<string, unknown>; readonly: boolean }>()
const model = reactive<Record<string, unknown>>({ ...props.values })
watch(() => props.values, (v) => Object.assign(model, v))
const visibleProperties = computed(() =>
  [...props.schema.properties]
    .filter((p: any) => p.showInDetail && !p.deprecated)
    .sort((a: any, b: any) => a.order - b.order)
)
</script>
```

`ArchiveDetailPage.vue` 先拉 schema 再拉档案。`OntologyAdminPage.vue` 调用新增属性和发布接口。请求头带 `userId`、`loginName`、`tgt`。`vite.config.ts` 把 `/api` 代理到 `http://127.0.0.1:8080`。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd frontend && npm test -- SchemaForm.spec.ts`
Expected: PASS

手工验收：启动后端与前端，用 `admin` 发布 `riskLevel`，刷新人物详情页，确认出现「风险等级」且无需改 Vue 代码。

- [ ] **Step 5: Commit**

```bash
git add frontend
git commit -m "feat: render archive fields from published ontology schema"
```

---

## Self-Review

- 规格第 1–4 节的平台接入、功能权限入口：Task 2
- 规格第 5 节 Schema.org 人物/机构本体、动态扩展、页面模式：Task 3
- 规格第 6 节分层可见性：Task 4
- 规格第 11 节模式驱动前端：Task 5
- 标签、抽取、检索、自动打标明确放到后续计划，不在本计划假装完成
- 无 TBD / TODO
- `UiSchema`、`CurrentUser`、`ArchiveView` 名称在后续任务中保持一致
