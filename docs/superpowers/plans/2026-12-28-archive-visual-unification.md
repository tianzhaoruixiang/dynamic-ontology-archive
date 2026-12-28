# 档案系统视觉统一 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把衡鉴档案整站改成人物列表同一套深蓝情报风，并整理人物详情三栏和机构详情两栏，页面不显示「未知」，空标签和空字段不占位。

**Architecture:** 视觉入口集中在 `frontend/src/styles.css` 与 `App.vue` 主题 token。人物列表只改前端分面和标签行展示。人物详情继续用 `PersonDossierPage` 三栏，机构详情继续用 `OrgDetailPage` 两栏分层，默认阅读、点击后编辑。`TagPanel` 增加详情侧栏收纳模式。后端接口和检索协议不改。

**Tech Stack:** Vue 3、Ant Design Vue 4、Vitest、Vue Test Utils。

**Spec:** `docs/superpowers/specs/2026-12-28-archive-visual-unification-design.md`

## Global Constraints

- 视觉方向跟随人物列表：背景 `#0b1f3a`，内容卡片 `#f4f8fc`，卡片正文 `#12304d`，深底正文 `#e8eef7`，主色 `#1d4f86`。
- 全站字体：`"PingFang SC", "Hiragino Sans GB", "Noto Sans SC", sans-serif`。标题不再使用宋体。
- 人物详情保留左身份、中区块、右锚点。机构详情保留左身份、右公开层 / 私有补充层。
- 页面不显示「未知」。值为 `__unknown__` 或标签为「未知」的分面选项不渲染。
- 没有可见标签时不展示标签芯片，也不展示空的人员类别行。
- 详情页没有值的字段不展示，不用「—」占位。
- 不改后端接口、权限、公开层 / 私有补充层写入规则。
- **不要执行 `git commit`。** 用户要求只在明确要求时提交。工作区已有其他未提交改动，不要还原、暂存或清理它们。每个任务以检查点结束，只跑测试和看 diff。
- 前端命令在 `frontend/` 下运行。本机若 `node` 不在 PATH，使用已有 Node：`C:\Users\6s\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin`。

## 文件结构

| 文件 | 职责 |
|---|---|
| 改 `frontend/src/styles.css` | 全站深蓝 token、字体、顶栏、卡片、详情布局 |
| 改 `frontend/src/App.vue` | Ant Design Vue 主色改为 `#1d4f86` |
| 改 `frontend/src/pages/LoginPage.vue` | 登录页套用新壳层颜色，结构不变 |
| 改 `frontend/src/archive/personList.ts` | 增加可见分面过滤函数 |
| 改 `frontend/src/pages/PersonListPage.vue` | 隐藏未知分面和空标签行 |
| 改 `frontend/src/pages/PersonListPage.spec.ts` | 未知与空标签行断言；修正依赖空分面标题的旧断言 |
| 改 `frontend/src/components/TagPanel.vue` | `compact` 模式：默认只显示芯片和「管理标签」 |
| 改 `frontend/src/components/TagPanel.spec.ts` | 收纳与展开 |
| 改 `frontend/src/pages/PersonDossierPage.vue` | 空身份字段隐藏；侧栏使用 compact 标签 |
| 改 `frontend/src/components/dossier/FieldList.vue` | 字段改为上标签下内容 |
| 改 `frontend/src/components/dossier/RecordList.vue` | 记录卡片结构保持，配合新样式 |
| 改 `frontend/src/pages/PersonDossierPage.spec.ts` | 空字段、空标签、三栏仍在 |
| 改 `frontend/src/pages/OrgDetailPage.vue` | 阅读态字段、编辑切换、空值隐藏、compact 标签 |
| 改 `frontend/src/pages/OrgDetailPage.spec.ts` | 默认阅读、编辑入口、空字段 |
| 改 `frontend/src/pages/ArchiveListPage.vue` | 机构列表和检索页套用统一卡片，不改检索逻辑 |
| 改治理页 `ImportPage.vue`、`ReviewPage.vue`、`TagAdminPage.vue`、`OntologyAdminPage.vue` | 主要靠全局样式换肤；如有纸色内联样式则去掉 |

---

### Task 1: 全站视觉 token 与壳层

**Files:**
- Modify: `frontend/src/styles.css`
- Modify: `frontend/src/App.vue`
- Modify: `frontend/src/pages/LoginPage.vue`
- Test: `frontend/src/router.spec.ts`（现有路由测试应继续通过；本任务以构建和现有测试为检查点）

**Interfaces:**
- Produces: CSS 变量 `--navy: #0b1f3a`、`--navy-deep: #08182d`、`--navy-panel: #102744`、`--card: #f4f8fc`、`--text: #12304d`、`--text-on-navy: #e8eef7`、`--muted-on-navy: #b7c6d8`、`--accent: #1d4f86`。`App.vue` 的 `colorPrimary` 为 `#1d4f86`。

- [ ] **Step 1: 更新全局 token 和字体**

把 `frontend/src/styles.css` 顶部 `:root` 换成：

```css
:root {
  --navy: #0b1f3a;
  --navy-deep: #08182d;
  --navy-panel: #102744;
  --ink: #0b1f3a;
  --ink-soft: #12304d;
  --gold: #7eb0e0;
  --gold-deep: #1d4f86;
  --paper: #0b1f3a;
  --paper-strong: #102744;
  --card: #f4f8fc;
  --line: rgba(232, 238, 247, 0.12);
  --text: #12304d;
  --text-on-navy: #e8eef7;
  --muted: #5b7390;
  --muted-on-navy: #b7c6d8;
  --danger: #9b3a3a;
  --shadow: 0 10px 24px rgba(0, 0, 0, 0.18);
  --radius: 14px;
  --accent: #1d4f86;
}
```

`body` 改为：

```css
body {
  margin: 0;
  color: var(--text-on-navy);
  background: var(--navy);
  font-family: "PingFang SC", "Hiragino Sans GB", "Noto Sans SC", sans-serif;
}
```

把 `styles.css` 里所有 `"Songti SC", "STSong", serif` 换成与 `body` 相同的无衬线栈。`.app-header` 背景改为 `var(--navy-deep)`。`.app-content` 保持深蓝底，文字用 `--text-on-navy`。`.page-card`、`.panel`、`.archive-card`、`.layer-card` 使用 `--card` 和 `--text`。

- [ ] **Step 2: 更新 Ant Design Vue 主色**

`frontend/src/App.vue`：

```ts
const theme = {
  token: {
    colorPrimary: '#1d4f86',
    colorInfo: '#1d4f86',
    colorLink: '#1d4f86',
    borderRadius: 10,
    fontFamily: '"PingFang SC", "Hiragino Sans GB", "Noto Sans SC", sans-serif'
  }
}
```

- [ ] **Step 3: 登录页跟上深蓝壳层**

`LoginPage.vue` 不改表单逻辑。确认 `.login-screen`、`.login-brand`、`.login-wrap` 使用新 token：左侧 `#08182d`，右侧页面底 `#0b1f3a`，登录卡片 `#f4f8fc`。

- [ ] **Step 4: 跑现有前端测试**

Run: `npx vitest run src/router.spec.ts src/pages/PersonListPage.spec.ts`

Expected: PASS。若本机没有 `node`，先把 Node 目录加入 PATH。

- [ ] **Step 5: 检查点**

确认未改后端文件，未执行 `git commit`。

---

### Task 2: 人物列表隐藏未知分面和空标签行

**Files:**
- Modify: `frontend/src/archive/personList.ts`
- Modify: `frontend/src/pages/PersonListPage.vue`
- Modify: `frontend/src/pages/PersonListPage.spec.ts`
- Test: `frontend/src/archive/personList.spec.ts`

**Interfaces:**
- Consumes: `UNKNOWN_FACET_VALUE = '__unknown__'`
- Produces: `visibleFacetOptions(options: { value: string; label: string; count: number }[])` 去掉未知项；`visibleFacets(facets, keys)` 只返回仍有可见选项的分面。

- [ ] **Step 1: 写失败测试**

在 `frontend/src/archive/personList.spec.ts` 追加：

```ts
import { UNKNOWN_FACET_VALUE, visibleFacetOptions } from './personList'

test('unknown facet options are omitted from the visible list', () => {
  expect(visibleFacetOptions([
    { value: UNKNOWN_FACET_VALUE, label: '未知', count: 6 },
    { value: '男', label: '男', count: 1 }
  ])).toEqual([{ value: '男', label: '男', count: 1 }])
  expect(visibleFacetOptions([
    { value: UNKNOWN_FACET_VALUE, label: '未知', count: 6 }
  ])).toEqual([])
})
```

在 `frontend/src/pages/PersonListPage.spec.ts` 追加：

```ts
test('person list hides unknown facets and empty tag rows', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/tags')) {
      return json([])
    }
    if (url.includes('/api/search') && url.includes('type=Organization')) {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({
        facets: [
          {
            key: 'https://schema.org/gender',
            label: '性别',
            options: [
              { value: '__unknown__', label: '未知', count: 6 }
            ]
          },
          {
            key: 'https://schema.org/nationality',
            label: '国籍',
            options: [
              { value: '__unknown__', label: '未知', count: 5 },
              { value: '中国', label: '中国', count: 1 }
            ]
          }
        ]
      }))
    }
    return json({})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).not.toContain('未知')
  expect(wrapper.text()).not.toContain('性别')
  expect(wrapper.text()).toContain('国籍')
  expect(wrapper.text()).toContain('中国')
  expect(wrapper.text()).not.toContain('人员类别')
})
```

同时修改现有测试 `person list loads tags and organizations, and does not offer image search`：`personSearch()` 只返回性别分面，因此断言改为：

```ts
  expect(wrapper.text()).toContain('性别')
  expect(wrapper.text()).not.toContain('最高学历')
  expect(wrapper.text()).not.toContain('婚姻状况')
  expect(wrapper.text()).not.toContain('宗教信仰')
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/archive/personList.spec.ts src/pages/PersonListPage.spec.ts`

Expected: FAIL，`visibleFacetOptions` 未定义，页面仍包含「未知」。

- [ ] **Step 3: 实现过滤函数和页面渲染**

在 `frontend/src/archive/personList.ts` 追加：

```ts
export function visibleFacetOptions<T extends { value: string; label: string }>(options: T[]): T[] {
  return options.filter((option) => option.value !== UNKNOWN_FACET_VALUE && option.label !== '未知')
}
```

`PersonListPage.vue`：

```ts
import { PERSON_FACETS, personCardAvatar, personCardTitle, personListFields, visibleFacetOptions, type PersonListTab } from '../archive/personList'
```

```ts
const visibleFacetRows = computed(() =>
  PERSON_FACETS
    .map((facet) => ({ ...facet, options: visibleFacetOptions(optionsOf(facet.key)) }))
    .filter((facet) => facet.options.length > 0)
)
```

模板改为：

```vue
      <div v-for="facet in visibleFacetRows" :key="facet.key" class="person-facet">
        <span>{{ facet.label }}</span>
        <button
          v-for="option in facet.options"
          :key="option.value"
          type="button"
          :class="{ active: isFacetSelected(facet.key, option.value) }"
          @click="toggleFacet(facet.key, option.value)"
        >{{ option.label }} ({{ option.count }})</button>
      </div>
      <div v-if="tags.length" class="person-facet">
        <span>人员类别</span>
        <button
          v-for="tag in tags"
          :key="tag.id"
          type="button"
          :class="{ active: selectedTags.includes(tag.id) }"
          @click="toggleTag(tag.id)"
        >{{ tag.name }}</button>
      </div>
```

`optionsOf` 可保留给其它逻辑使用。

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/archive/personList.spec.ts src/pages/PersonListPage.spec.ts`

Expected: PASS

- [ ] **Step 5: 检查点**

确认页面筛选、页签、新建、导出、治理仍在。不要提交。

---

### Task 3: 详情页标签收纳

**Files:**
- Modify: `frontend/src/components/TagPanel.vue`
- Modify: `frontend/src/components/TagPanel.spec.ts`

**Interfaces:**
- Produces: `TagPanel` 新增可选 prop `compact?: boolean`。`compact` 为 true 时，默认只渲染已有标签和「管理标签」按钮；没有标签时不渲染芯片。点击「管理标签」后显示现有打标、新建、授权表单。

- [ ] **Step 1: 写失败测试**

在 `frontend/src/components/TagPanel.spec.ts` 追加：

```ts
test('compact tag panel hides chips when empty and reveals editors on demand', async () => {
  const wrapper = mount(TagPanel, {
    props: {
      iri: 'https://archive.local/id/person/1',
      archiveTags: [],
      availableTags: [{ id: 't1', name: '重点关注', ownerUserId: 1 }],
      currentUser: null,
      compact: true
    }
  })
  expect(wrapper.text()).not.toContain('当前没有可见标签')
  expect(wrapper.find('.ant-tag').exists()).toBe(false)
  expect(wrapper.text()).toContain('管理标签')
  expect(wrapper.text()).not.toContain('打标')
  await wrapper.get('[data-test="manage-tags"]').trigger('click')
  expect(wrapper.text().replace(/\s/g, '')).toContain('打标')
})
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/TagPanel.spec.ts`

Expected: FAIL，页面仍显示「当前没有可见标签」，且没有「管理标签」。

- [ ] **Step 3: 实现 compact 模式**

`TagPanel.vue` 增加：

```ts
const props = defineProps<{
  iri: string
  archiveTags: ArchiveTag[]
  availableTags: ArchiveTag[]
  currentUser: CurrentUser | null
  compact?: boolean
}>()
const managing = ref(false)
const showEditor = computed(() => !props.compact || managing.value)
```

模板结构调整为：

```vue
  <section class="layer-card" :class="{ compact: compact }">
    <div class="layer-head">
      <h3>标签</h3>
      <span v-if="!compact" class="layer-badge">按授权可见</span>
      <a-button v-if="compact" data-test="manage-tags" size="small" @click="managing = !managing">
        {{ managing ? '收起标签' : '管理标签' }}
      </a-button>
    </div>
    <a-space v-if="archiveTags.length" wrap style="margin-bottom: 12px">
      <a-tag
        v-for="tag in archiveTags"
        :key="`${tag.id}-${tag.layer || 'public'}-${tag.assignmentOwnerUserId ?? ''}`"
        :closable="true"
        @close.prevent="removeTag(tag)"
      >
        {{ tag.name }}<span v-if="tag.auto">（自动）</span>
      </a-tag>
    </a-space>
    <template v-if="showEditor">
      <a-space wrap style="margin-bottom: 12px">
        <a-select
          v-model:value="selectedTagId"
          :options="tagOptions"
          placeholder="选择可见标签"
          style="width: 220px"
          allow-clear
        />
        <a-select v-model:value="tagLayer" :options="layerOptions" style="width: 140px" />
        <a-button type="primary" :loading="tagging" @click="applyTag">打标</a-button>
      </a-space>
      <a-space wrap style="margin-bottom: 12px">
        <a-input v-model:value="newTagName" placeholder="新建标签" style="width: 220px" />
        <a-button :loading="creatingTag" @click="createAndMaybeApply">创建标签</a-button>
      </a-space>
      <div v-for="tag in grantableTags" :key="tag.id" class="tag-grant">
        <span>{{ tag.name }} 授权：</span>
        <a-select :value="grantType[tag.id] || 'user'" :options="subjectTypeOptions" style="width: 120px" @update:value="grantType[tag.id] = $event" />
        <a-input v-model:value="grantSubjectId[tag.id]" placeholder="对象 ID" style="width: 140px" />
        <a-button size="small" :loading="grantingId === tag.id" @click="grant(tag)">授权</a-button>
      </div>
    </template>
  </section>
```

非 compact 时保持原来的「当前没有可见标签」提示，避免标签管理相关旧测试被误伤。详情页传入 `compact`。

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/TagPanel.spec.ts`

Expected: PASS

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 4: 人物详情三栏整理

**Files:**
- Modify: `frontend/src/pages/PersonDossierPage.vue`
- Modify: `frontend/src/components/dossier/FieldList.vue`
- Modify: `frontend/src/components/dossier/DossierSection.vue`
- Modify: `frontend/src/styles.css`
- Modify: `frontend/src/pages/PersonDossierPage.spec.ts`

**Interfaces:**
- Consumes: `TagPanel` 的 `compact` prop
- Produces: 侧栏 `sideFacts` 只包含 `value` 非空的行；字段列表使用 `.dossier-fields` 上下结构。

- [ ] **Step 1: 写失败测试**

在 `frontend/src/pages/PersonDossierPage.spec.ts` 追加：

```ts
test('person dossier hides empty side facts and empty tags', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  expect(wrapper.find('.person-dossier').exists()).toBe(true)
  expect(wrapper.find('.dossier-facts').text()).not.toContain('证件号码')
  expect(wrapper.find('.dossier-facts').text()).not.toContain('-')
  expect(wrapper.find('.dossier-side').text()).not.toContain('当前没有可见标签')
  expect(wrapper.text()).toContain('管理标签')
  expect(wrapper.findAll('.dossier-section')).toHaveLength(18)
})
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/pages/PersonDossierPage.spec.ts`

Expected: FAIL，侧栏仍可能出现 `-` 或「当前没有可见标签」。

- [ ] **Step 3: 隐藏空身份字段并启用 compact 标签**

`PersonDossierPage.vue` 的 `sideFacts` 末尾改为：

```ts
    .map((row) => fact(row.label, row.iris))
    .filter((row) => row.value)
```

模板中：

```vue
              <strong>{{ fact.value }}<em v-if="fact.isPrivate" class="private-mark">私有补充</em></strong>
```

```vue
          <TagPanel compact :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
```

- [ ] **Step 4: 字段改成上标签下内容**

`FieldList.vue` 模板改为：

```vue
  <dl v-if="rows.length" class="dossier-fields">
    <div v-for="row in rows" :key="row.property.iri" :class="{ private: row.isPrivate, wide: row.property.iri.endsWith('description') || row.property.iri.endsWith('remark') }">
      <dt>{{ row.property.label }}</dt>
      <dd>
        <template v-for="(item, index) in row.items" :key="index">
          <a v-if="isArchive(item)" :href="appHref(`/archives/${encodeArchiveIri(String(item))}`)">{{ text(row.property, item) }}</a>
          <span v-else>{{ text(row.property, item) }}</span>
          <span v-if="index < row.items.length - 1">、</span>
        </template>
        <span v-if="row.isPrivate" class="private-mark">私有补充</span>
      </dd>
    </div>
  </dl>
```

现有测试若断言 `已核实：是`，改为分别包含 `已核实` 和 `是`。

- [ ] **Step 5: 更新人物详情样式**

在 `styles.css` 中：

```css
.person-dossier {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr) 148px;
  gap: 16px;
  align-items: start;
}
.person-dossier .dossier-side,
.person-dossier .dossier-nav {
  background: var(--navy-panel);
  color: var(--text-on-navy);
  border: 0;
}
.dossier-section {
  background: var(--card);
  color: var(--text);
  border-radius: 12px;
}
.dossier-section > header h3 {
  clip-path: none;
  background: none;
  color: #fff;
  padding: 10px 12px;
}
.dossier-section > header {
  background: #16375f;
}
.dossier-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 16px; }
.dossier-fields > div { display: grid; gap: 2px; padding: 8px; }
.dossier-fields dt { font-weight: 500; color: var(--muted); }
.dossier-fields > .wide { grid-column: 1 / -1; }
.dossier-fields > .private,
.dossier-facts > .private,
.dossier-records article.private { background: #fff8ee; border-left: 0; }
.private-mark {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #f3e0c2;
  color: #8a5a12;
  font-size: 12px;
  font-style: normal;
}
.dossier-records article {
  margin: 0 12px 12px;
  padding: 10px;
  background: #fff;
  border-radius: 10px;
  border-bottom: 0;
}
.dossier-nav button.active { background: #1d4f86; color: #fff; }
```

窄屏规则保持三栏改单栏。

- [ ] **Step 6: 跑测试确认通过**

Run: `npx vitest run src/pages/PersonDossierPage.spec.ts src/pages/ArchiveDetailPage.spec.ts`

Expected: PASS。若 `已核实：是` 断言失败，按 Step 4 更新测试文案，不恢复冒号布局。

- [ ] **Step 7: 检查点**

不要提交。

---

### Task 5: 机构详情改为默认阅读

**Files:**
- Modify: `frontend/src/pages/OrgDetailPage.vue`
- Modify: `frontend/src/pages/OrgDetailPage.spec.ts`
- Modify: `frontend/src/styles.css`

**Interfaces:**
- Consumes: `TagPanel` 的 `compact` prop；现有 `SchemaForm`、`putPublic`、`putPrivate`
- Produces: 默认阅读态不挂载可编辑 `SchemaForm`；`editingPublic` / `editingPrivate` 为 true 时才进入现有编辑表单。

- [ ] **Step 1: 写失败测试**

更新 `OrgDetailPage.spec.ts` 的 schema，增加一个空字段，并改加载文案断言以匹配新页面（若去掉旧 `page-lead`，同步改 `organization wording is used before and after loading`）。追加：

```ts
test('organization detail reads first and hides empty fields', async () => {
  const { wrapper, button } = await mountOrg()
  expect(wrapper.text()).toContain('机构一')
  expect(wrapper.findAllComponents(SchemaForm)).toHaveLength(0)
  expect(wrapper.text()).toContain('编辑公开层')
  expect(wrapper.text()).toContain('当前没有私有补充')
  expect(wrapper.text()).not.toContain('税号')
  await button('编辑公开层')!.trigger('click')
  expect(wrapper.findAllComponents(SchemaForm).length).toBeGreaterThan(0)
})
```

`mountOrg` 的 schema `properties` 增加：

```ts
          {
            iri: 'https://schema.org/taxID', name: 'taxID', label: '税号', valueType: 'string',
            multiValued: false, required: false, deprecated: false, group: '基本信息', order: 2,
            showInDetail: true, showInList: true, searchable: true
          }
```

保存公开层的旧测试在点击「编辑公开层」之后仍然有效。

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/pages/OrgDetailPage.spec.ts`

Expected: FAIL，默认就能找到 `SchemaForm`。

- [ ] **Step 3: 实现阅读态**

`OrgDetailPage.vue` 阅读态用分组字段，而不是只读 `SchemaForm`。增加：

```ts
function filledEntries(values: Record<string, unknown> | undefined) {
  return (schema.value?.properties ?? [])
    .filter((prop) => prop.showInDetail && prop.iri !== 'https://schema.org/name' && prop.iri !== IMAGE_IRI)
    .map((prop) => {
      const raw = values?.[prop.iri]
      const value = Array.isArray(raw) ? raw.map((item) => String(item)).filter(Boolean).join('、') : raw == null ? '' : String(raw)
      return value ? { iri: prop.iri, label: prop.label, group: prop.group, value } : null
    })
    .filter((item): item is { iri: string; label: string; group: string; value: string } => Boolean(item))
}

const publicEntries = computed(() => filledEntries(archive.value?.publicValues))
const privateEntries = computed(() => filledEntries(archive.value?.privateValues))
```

公开层阅读模板：

```vue
          <section class="layer-card">
            <div class="layer-head">
              <h3>公开层</h3>
              <a-space>
                <span class="layer-badge">全员可见</span>
                <a-button v-if="canWrite && !editingPublic" size="small" @click="editingPublic = true">编辑公开层</a-button>
              </a-space>
            </div>
            <SchemaForm
              v-if="editingPublic && schema"
              :schema="schema"
              :values="publicDraft"
              :readonly="false"
              :options="options"
              @update:values="publicDraft = $event"
            />
            <dl v-else class="dossier-fields">
              <div v-for="entry in publicEntries" :key="entry.iri">
                <dt>{{ entry.label }}</dt>
                <dd>{{ entry.value }}</dd>
              </div>
            </dl>
            <a-space v-if="editingPublic">
              <a-button type="primary" :loading="savingPublic" @click="savePublic">保存公开层</a-button>
              <a-button @click="cancelPublicEdit">取消</a-button>
            </a-space>
          </section>
```

私有层同样处理。无 `privateEntries` 且未编辑时显示：`当前没有私有补充。需要时可写入仅本人可见的属性。`

侧栏：

```vue
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value }}</strong>
            </div>
          </div>
          <TagPanel compact ... />
```

`sideFacts` 已过滤空值，保持最多展示有值字段。标签从主栏移到侧栏。页面外层使用与人物详情一致的深蓝底；机构详情继续两栏 `.org-dossier`：

```css
.org-dossier {
  display: grid;
  grid-template-columns: 260px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
```

返回列表按钮放在侧栏顶部。可去掉旧的大标题 `page-hero`，但测试若仍查找「机构卷宗」文案，改为在侧栏保留「组织机构」。

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/pages/OrgDetailPage.spec.ts src/pages/ArchiveDetailPage.spec.ts`

Expected: PASS

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 6: 其余页面换肤

**Files:**
- Modify: `frontend/src/styles.css`
- Modify: `frontend/src/pages/ArchiveListPage.vue`
- Modify: `frontend/src/pages/ImportPage.vue`
- Modify: `frontend/src/pages/ReviewPage.vue`
- Modify: `frontend/src/pages/TagAdminPage.vue`
- Modify: `frontend/src/pages/OntologyAdminPage.vue`
- Test: `frontend/src/pages/ArchiveListPage.spec.ts`、`frontend/src/pages/ImportPage.spec.ts`、`frontend/src/pages/ReviewPage.spec.ts`、`frontend/src/pages/OntologyAdminPage.spec.ts`

**Interfaces:**
- Consumes: Task 1 的全局 token
- Produces: 机构列表、检索、导入、审核、标签、本体页使用深蓝底和浅色卡片，业务操作不变。

- [ ] **Step 1: 统一列表和治理页容器**

`.person-list` 已是深蓝底，保持。`.archive-card`、`.page-card`、`.home-panel`、`.tag-card`、`.file-drop` 改为 `#f4f8fc` 卡片、`#12304d` 文字。`.sub-nav` 改为深色面板，链接用 `--text-on-navy`，激活态背景 `#1d4f86`。

治理页若包在 `.page-card` 中，卡片内文字必须是深色，避免浅字落在浅底上。

- [ ] **Step 2: 机构列表只展示有值字段**

`ArchiveListPage.vue` 已通过 `cardFields(record)` 渲染。确认空字段不会输出「未知」。没有字段时继续显示现有「公开层暂无基本信息，进入卷宗查看完整档案」。

- [ ] **Step 3: 跑相关页面测试**

Run: `npx vitest run src/pages/ArchiveListPage.spec.ts src/pages/ArchiveListPage.export.spec.ts src/pages/ImportPage.spec.ts src/pages/ReviewPage.spec.ts src/pages/OntologyAdminPage.spec.ts src/components/GovernanceNav.spec.ts`

Expected: PASS

- [ ] **Step 4: 跑全部前端测试**

Run: `npx vitest run`

Expected: PASS

- [ ] **Step 5: 检查点**

不要提交。

---

### Task 7: 浏览器核对

**Files:**
- 无新文件。如发现问题，只修本计划范围内的前端文件。

**Interfaces:**
- Consumes: 本地前端 `http://127.0.0.1:5173/dynamicontologyarchive/`
- Produces: 核对记录，确认验收四条成立。

- [ ] **Step 1: 确认本地服务可用**

打开 `http://127.0.0.1:5173/dynamicontologyarchive/login`。若前端容器仍是旧镜像，在项目根目录执行：

```powershell
docker compose -f docker-compose.yaml -f docker-compose.local.yaml up -d --build frontend
```

- [ ] **Step 2: 按主路径点击**

依次查看：登录、人物列表、人物详情、机构列表、机构详情、检索、导入、审核、标签、本体。

必须确认：

- 顶栏、列表、详情颜色和字体一致
- 人物列表看不到「未知」，没有标签时没有「人员类别」行
- 人物详情仍是三栏，空字段和空标签不占位
- 机构详情仍是两栏，默认阅读，能打开编辑公开层
- 编辑、打标入口仍在

- [ ] **Step 3: 窄屏**

把浏览器宽度收到约 900px，确认人物详情和机构详情改为上下排列，导航和编辑按钮仍可用。

- [ ] **Step 4: 检查点**

记录未通过项并修完后再宣布完成。不要提交。
