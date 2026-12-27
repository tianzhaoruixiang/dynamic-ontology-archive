<template>
  <div class="org-structure">
    <aside class="org-structure-side">
      <div class="org-structure-tabs">
        <button type="button" :class="{ active: tab === 'type' }" @click="tab = 'type'">按机构类型</button>
        <button type="button" :class="{ active: tab === 'letter' }" @click="tab = 'letter'">按字母顺序</button>
      </div>
      <label class="org-structure-search">
        <input
          v-model="keyword"
          placeholder="请输入关键字（回车查询）"
          @keydown.enter.prevent="applySearch"
        />
        <span aria-hidden="true">⌕</span>
      </label>
      <a-alert v-if="error" type="error" :message="error" show-icon />
      <a-spin :spinning="loading">
        <section v-for="group in visibleGroups" :key="group.id" class="org-tree-group">
          <button type="button" class="org-tree-group-title" @click="toggle(group.id)">
            <span>{{ expanded.has(group.id) ? '▾' : '▸' }}</span>
            {{ group.label }}
          </button>
          <OrgTreeNodes
            v-if="expanded.has(group.id)"
            :nodes="group.nodes"
            :selected-iri="selectedIri"
            :expanded="expanded"
            @toggle="toggle"
            @select="selectOrg"
          />
        </section>
        <p v-if="loaded && !visibleGroups.length" class="muted">当前没有可见机构</p>
      </a-spin>
      <div class="org-structure-side-actions">
        <a-button v-if="canWrite" size="small" type="primary" @click="openCreate">新建机构</a-button>
      </div>
    </aside>
    <main class="org-structure-main">
      <a-spin :spinning="detailLoading">
        <template v-if="archive">
          <header class="org-structure-hero">
            <h1>{{ title }}</h1>
            <p v-if="subtitle.value" class="org-structure-subtitle">
              {{ subtitle.value }}
              <em v-if="subtitle.isPrivate" class="private-mark">私有补充</em>
            </p>
            <div v-if="basis.value" class="org-structure-basis">
              <strong>依据：</strong>{{ basis.value }}
              <em v-if="basis.isPrivate" class="private-mark">私有补充</em>
            </div>
            <a-space class="org-structure-actions">
              <a-button v-if="canWrite" size="small" @click="editingFields = true">编辑结构说明</a-button>
              <a-button size="small" @click="editingFields = true">补充私有说明</a-button>
              <a-button v-if="chartProperty" size="small" type="primary" @click="editingRecord = { }">新增金字塔节点</a-button>
            </a-space>
          </header>
          <section class="org-structure-panel">
            <h2>权力金字塔</h2>
            <div v-if="rows.length" class="org-pyramid">
              <div v-for="row in rows" :key="row.level" class="org-pyramid-row">
                <article
                  v-for="node in row.nodes"
                  :key="`${row.level}-${node.name}`"
                  class="org-pyramid-node"
                  :class="{ emphasis: node.emphasis }"
                >
                  <strong>{{ node.name }}</strong>
                  <span v-if="node.role">{{ node.role }}</span>
                </article>
              </div>
            </div>
            <p v-else class="muted">当前没有权力金字塔节点</p>
            <details v-if="chartRecords.length" class="org-chart-edit">
              <summary>维护金字塔节点</summary>
              <div v-for="(record, index) in chartRecords" :key="index" class="org-chart-edit-row">
                <span>{{ record.name }} · 第{{ record.level }}层</span>
                <a-button size="small" type="link" @click="editingRecord = { record, layer: chartLayer }">编辑</a-button>
                <a-popconfirm title="确定删除这个节点？" ok-text="删除" cancel-text="取消" @confirm="removeChart(record)">
                  <a-button size="small" type="link" danger>删除</a-button>
                </a-popconfirm>
              </div>
            </details>
          </section>
          <section class="org-structure-panel">
            <h2>关键人物</h2>
            <div v-if="people.length" class="org-people">
              <button
                v-for="person in people"
                :key="person.iri"
                type="button"
                class="org-person"
                @click="openPerson(person.iri)"
              >
                <AvatarImage :src="person.image" :fallback="person.name.slice(0, 1)" :alt="person.name" />
                <strong>{{ person.name }}</strong>
                <span v-if="person.title">{{ person.title }}</span>
              </button>
            </div>
            <p v-else class="muted">当前没有可见关键人物</p>
          </section>
          <FieldEditor
            v-if="editingFields && schema && archive"
            title="编辑结构说明"
            :properties="structureFields"
            :archive="archive"
            :options="options"
            :can-write-public="canWrite"
            @saved="onSaved"
            @close="editingFields = false"
          />
          <RecordEditor
            v-if="editingRecord && chartProperty && archive"
            :key="JSON.stringify(editingRecord.record ?? '')"
            :iri="archive.iri"
            :property="chartProperty"
            :record="editingRecord.record"
            :record-layer="editingRecord.layer"
            :has-private="chartPrivate"
            :can-write-public="canWrite"
            @saved="onSaved"
            @close="editingRecord = null"
          />
        </template>
        <a-empty v-else-if="loaded && !detailLoading" description="请选择左侧机构" />
      </a-spin>
    </main>
    <a-modal v-model:open="creating" title="新建机构" ok-text="创建" cancel-text="取消" :confirm-loading="saving" @ok="create">
      <SchemaForm v-if="schema" :schema="schema" :values="draft" :readonly="false" :options="options" @update:values="draft = $event" />
    </a-modal>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AvatarImage from '../components/AvatarImage.vue'
import OrgTreeNodes from '../components/OrgTreeNodes.vue'
import SchemaForm from '../components/SchemaForm.vue'
import FieldEditor from '../components/dossier/FieldEditor.vue'
import RecordEditor from '../components/dossier/RecordEditor.vue'
import {
  ApiError,
  createOrg,
  encodeArchiveIri,
  fetchArchive,
  fetchMe,
  fetchOptions,
  fetchSchema,
  searchArchives,
  type ArchiveListItem,
  type ArchiveView,
  type Layer,
  type SchemaOption,
  type UiSchema
} from '../api/archive'
import { writableValues } from '../api/writePayload'
import { canWriteArchives } from '../auth/access'
import {
  ORG_IRI,
  buildOrgForest,
  filterTree,
  groupByLetter,
  groupByType,
  keyPeople,
  overlayItems,
  overlayText,
  pyramidRows,
  relatedPersonIris,
  type KeyPerson
} from '../archive/orgStructure'
import { deleteRecord, type RecordValue } from '../dossier/recordOps'

const props = defineProps<{ iri?: string }>()
const route = useRoute()
const router = useRouter()

const tab = ref<'type' | 'letter'>('type')
const keyword = ref('')
const appliedKeyword = ref('')
const orgs = ref<ArchiveListItem[]>([])
const archive = ref<ArchiveView | null>(null)
const people = ref<KeyPerson[]>([])
const schema = ref<UiSchema | null>(null)
const options = ref<Record<string, SchemaOption[]>>({})
const canWrite = ref(false)
const loading = ref(false)
const detailLoading = ref(false)
const loaded = ref(false)
const error = ref('')
const expanded = ref(new Set<string>())
const creating = ref(false)
const saving = ref(false)
const draft = ref<Record<string, unknown>>({})
const editingFields = ref(false)
const editingRecord = ref<{ record?: RecordValue; layer?: Layer } | null>(null)

const selectedIri = computed(() => decodeURIComponent(props.iri || String(route.params.iri || '') || firstTreeIri() || ''))
const orgsByIri = computed(() => Object.fromEntries(orgs.value.map((item) => [item.iri, item])))
const forest = computed(() => buildOrgForest(orgs.value))
const visibleGroups = computed(() => filterTree(tab.value === 'type' ? groupByType(forest.value) : groupByLetter(forest.value), appliedKeyword.value))
const title = computed(() => overlayText(archive.value, ORG_IRI.name).value || '未命名机构')
const subtitle = computed(() => overlayText(archive.value, ORG_IRI.subtitle))
const basis = computed(() => overlayText(archive.value, ORG_IRI.basis))
const rows = computed(() => pyramidRows(archive.value, orgsByIri.value))
const chartOverlay = computed(() => overlayItems(archive.value, ORG_IRI.orgChartNode))
const chartPrivate = computed(() => chartOverlay.value.isPrivate)
const chartLayer = computed<Layer>(() => (chartPrivate.value ? 'private' : 'public'))
const chartRecords = computed(() => chartOverlay.value.items.flatMap((item) => (item && typeof item === 'object' ? [item as RecordValue] : [])))
const chartProperty = computed(() => schema.value?.properties.find((item) => item.iri === ORG_IRI.orgChartNode) ?? null)
const structureFields = computed(() =>
  (schema.value?.properties ?? []).filter((item) => item.valueType !== 'record')
)

onMounted(loadPage)
watch(() => selectedIri.value, () => {
  void loadDetail()
})
watch(visibleGroups, (groups) => {
  const next = new Set(expanded.value)
  for (const group of groups) {
    next.add(group.id)
    expandParents(group.nodes, next)
    expandSelected(group.nodes, next)
  }
  expanded.value = next
}, { immediate: true })

async function loadPage() {
  loading.value = true
  error.value = ''
  try {
    const [user, nextSchema] = await Promise.all([
      fetchMe().catch(() => null),
      fetchSchema('Organization')
    ])
    canWrite.value = canWriteArchives(user)
    schema.value = nextSchema
    orgs.value = await loadAllOrgs()
    void fetchOptions('Organization').then((nextOptions) => {
      options.value = nextOptions
    }).catch(() => {
      options.value = {}
    })
  } catch (ex) {
    error.value = messageOf(ex, '机构列表加载失败')
  } finally {
    loaded.value = true
    loading.value = false
  }
  await loadDetail()
}

async function loadAllOrgs() {
  const items: ArchiveListItem[] = []
  let page = 1
  while (true) {
    const result = await searchArchives({ type: 'Organization', page, size: 100 })
    items.push(...result.items)
    if (items.length >= result.total || result.items.length === 0) {
      return items
    }
    page += 1
  }
}

async function loadDetail() {
  if (!selectedIri.value) {
    archive.value = null
    people.value = []
    return
  }
  detailLoading.value = true
  try {
    archive.value = await fetchArchive(selectedIri.value)
    await refreshSchemaIfNeeded(archive.value)
    people.value = await loadPeople(archive.value)
  } catch (ex) {
    archive.value = null
    people.value = []
    error.value = messageOf(ex, '机构档案加载失败')
  } finally {
    detailLoading.value = false
  }
}

async function refreshSchemaIfNeeded(view: ArchiveView) {
  if (!schema.value) {
    schema.value = await fetchSchema('Organization')
    return
  }
  const known = new Set(schema.value.properties.map((item) => item.iri))
  const used = [...Object.keys(view.publicValues || {}), ...Object.keys(view.privateValues || {})]
  const outdated = Boolean(view.ontologyVersion && view.ontologyVersion !== schema.value.version)
  if (outdated || used.some((item) => !known.has(item))) {
    schema.value = await fetchSchema('Organization')
  }
}

async function loadPeople(view: ArchiveView) {
  const found = new Map<string, ArchiveListItem>()
  let page = 1
  while (true) {
    const result = await searchArchives({ type: 'Person', org: view.iri, page, size: 100 })
    for (const item of result.items) {
      found.set(item.iri, item)
    }
    if (found.size >= result.total || result.items.length === 0) {
      break
    }
    page += 1
  }
  for (const iri of relatedPersonIris(view)) {
    if (found.has(iri)) {
      continue
    }
    try {
      const person = await fetchArchive(iri)
      found.set(iri, { iri, type: 'Person', publicValues: person.publicValues, displayName: overlayText(person, ORG_IRI.name).value })
    } catch {
      // 不可见人物不进入关键人物
    }
  }
  return keyPeople([...found.values()])
}

function applySearch() {
  appliedKeyword.value = keyword.value
}

function toggle(id: string) {
  const next = new Set(expanded.value)
  if (next.has(id)) {
    next.delete(id)
  } else {
    next.add(id)
  }
  expanded.value = next
}

function selectOrg(iri: string) {
  void router.push(`/archives/${encodeArchiveIri(iri)}`)
}

function openPerson(iri: string) {
  void router.push(`/archives/${encodeArchiveIri(iri)}`)
}

function firstTreeIri() {
  const groups = groupByType(buildOrgForest(orgs.value))
  return groups[0]?.nodes[0]?.iri || orgs.value[0]?.iri || ''
}

function expandParents(nodes: { iri: string; children: typeof nodes }[], next: Set<string>) {
  for (const node of nodes) {
    if (node.children.length) {
      next.add(node.iri)
      expandParents(node.children, next)
    }
  }
}

function expandSelected(nodes: { iri: string; children: typeof nodes }[], next: Set<string>) {
  for (const node of nodes) {
    if (node.iri === selectedIri.value || containsSelected(node.children)) {
      next.add(node.iri)
    }
    expandSelected(node.children, next)
  }
}

function containsSelected(nodes: { iri: string; children: typeof nodes }[]): boolean {
  return nodes.some((node) => node.iri === selectedIri.value || containsSelected(node.children))
}

function openCreate() {
  draft.value = {}
  creating.value = true
}

async function create() {
  if (!schema.value) {
    return
  }
  saving.value = true
  try {
    const created = await createOrg(writableValues(schema.value, draft.value))
    creating.value = false
    orgs.value = await loadAllOrgs()
    await router.push(`/archives/${encodeArchiveIri(created.iri)}`)
  } catch (ex) {
    error.value = messageOf(ex, '创建失败')
  } finally {
    saving.value = false
  }
}

async function onSaved() {
  editingFields.value = false
  editingRecord.value = null
  orgs.value = await loadAllOrgs()
  await loadDetail()
}

async function removeChart(record: RecordValue) {
  if (!archive.value) {
    return
  }
  try {
    await deleteRecord(archive.value.iri, ORG_IRI.orgChartNode, chartLayer.value, record)
    await onSaved()
  } catch (ex) {
    error.value = messageOf(ex, '删除失败')
  }
}

function messageOf(ex: unknown, fallback: string) {
  if (ex instanceof ApiError && ex.status === 401) {
    void router.push('/login')
  }
  return ex instanceof Error ? ex.message : fallback
}
</script>
