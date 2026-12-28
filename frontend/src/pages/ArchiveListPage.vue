<template>
  <div>
    <div class="page-hero">
      <div>
        <h1>{{ pageTitle }}</h1>
        <p class="page-lead">{{ pageLead }}</p>
      </div>
      <a-space>
        <a-button v-if="showGovernanceEntry" @click="showGovernance = !showGovernance">
          {{ showGovernance ? '收起治理' : '治理' }}
        </a-button>
        <a-button :loading="exporting" @click="exportCurrent">导出</a-button>
        <a-button type="primary" @click="creating = true">新建</a-button>
      </a-space>
    </div>
    <GovernanceNav v-if="showGovernanceEntry && showGovernance" />
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <div v-if="tags.length" class="tag-filter">
      <span class="tag-filter-label">标签</span>
      <button
        type="button"
        class="tag-chip"
        :class="{ active: selectedTags.length === 0 }"
        @click="selectTag(undefined)"
      >全部</button>
      <button
        v-for="item in tags"
        :key="item.id"
        type="button"
        class="tag-chip"
        :class="{ active: selectedTags.includes(item.id) }"
        @click="selectTag(item.id)"
      >{{ item.name }}</button>
    </div>
    <div v-if="isSearch" class="search-switch">
      <a-segmented
        :value="type"
        :options="[{ label: '人物', value: 'Person' }, { label: '机构', value: 'Organization' }]"
        @change="switchSearchType"
      />
    </div>
    <a-form layout="inline" class="filter-bar" @submit.prevent="searchFromFirstPage">
      <a-form-item label="关键词">
        <a-input v-model:value="q" allow-clear placeholder="名称 / 别名 / 可检索属性" style="width: 260px" />
      </a-form-item>
      <a-form-item :label="type === 'Person' ? '关联机构' : '关联人物'">
        <a-select
          v-model:value="related"
          allow-clear
          show-search
          :options="relatedOptions"
          style="width: 200px"
        />
      </a-form-item>
      <a-form-item>
        <a-button type="link" @click="showAdvanced = !showAdvanced">{{ showAdvanced ? '收起条件' : '更多条件' }}</a-button>
      </a-form-item>
      <a-form-item>
        <a-button type="primary" html-type="submit">检索</a-button>
      </a-form-item>
      <div v-show="showAdvanced" class="advanced-filters">
        <a-form-item v-for="prop in searchableProperties" :key="prop.iri" :label="prop.label">
          <a-select
            v-if="prop.valueType === 'object'"
            v-model:value="filters[prop.iri]"
            allow-clear
            show-search
            :options="visibleFacetOptions(options[prop.iri] || [])"
            style="width: 180px"
          />
          <a-input v-else v-model:value="filters[prop.iri]" allow-clear style="width: 160px" />
        </a-form-item>
      </div>
    </a-form>
    <div class="list-meta">共 {{ total }} 份可见档案</div>
    <a-spin :spinning="loading">
      <div v-if="rows.length" class="archive-grid">
        <article
          v-for="record in rows"
          :key="record.iri"
          class="archive-card"
          @click="router.push(detailPath(record.iri))"
        >
          <div class="archive-card-top">
            <AvatarImage :src="cardAvatar(record)" :fallback="cardInitial(record)" :alt="cardTitle(record)" />
            <div>
              <h3>{{ cardTitle(record) }}</h3>
              <div class="muted">{{ type === 'Person' ? '人物档案' : '机构档案' }}</div>
            </div>
          </div>
          <div class="archive-meta">
            <div v-for="field in cardFields(record)" :key="field.key" class="archive-meta-row">
              <span class="archive-meta-label">{{ field.label }}</span>
              <span>{{ field.value }}</span>
            </div>
            <div v-if="!cardFields(record).length" class="muted">公开层暂无基本信息，进入卷宗查看完整档案</div>
          </div>
        </article>
      </div>
      <a-empty v-else description="当前条件下没有可见档案" />
    </a-spin>
    <a-pagination
      style="margin-top: 16px; text-align: right"
      :current="page"
      :page-size="size"
      :total="total"
      :show-size-changer="true"
      :show-total="(count: number) => `共 ${count} 条`"
      :page-size-options="['20', '50', '100']"
      @change="onPageChange"
      @showSizeChange="onPageChange"
    />

    <a-modal
      v-model:open="creating"
      :title="type === 'Person' ? '新建人物' : '新建机构'"
      :width="760"
      ok-text="创建"
      cancel-text="取消"
      :confirm-loading="saving"
      @ok="create"
    >
      <SchemaForm
        v-if="schema"
        :schema="schema"
        :values="draft"
        :readonly="false"
        :options="formOptions"
        @update:values="draft = $event"
      />
    </a-modal>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import AvatarImage from '../components/AvatarImage.vue'
import GovernanceNav from '../components/GovernanceNav.vue'
import {
  ApiError,
  createOrg,
  createPerson,
  encodeArchiveIri,
  downloadExportFile,
  fetchExportJob,
  fetchOptions,
  fetchSchema,
  listTags,
  searchArchives,
  submitExport,
  type ArchiveListItem,
  type ArchiveTag,
  type SchemaOption,
  type UiSchema
} from '../api/archive'
import { writableValues } from '../api/writePayload'
import { personCardFields, schemaCardFields, type CardField } from '../archive/cardFields'
import { visibleFacetOptions } from '../archive/personList'

const props = defineProps<{ type: 'Person' | 'Organization' }>()
const route = useRoute()
const router = useRouter()
const schema = ref<UiSchema | null>(null)
const archives = ref<ArchiveListItem[]>([])
const options = ref<Record<string, SchemaOption[]>>({})
const relatedChoices = ref<SchemaOption[]>([])
const tags = ref<ArchiveTag[]>([])
const loading = ref(false)
const saving = ref(false)
const creating = ref(false)
const exporting = ref(false)
const error = ref('')
const draft = ref<Record<string, unknown>>({})
const q = ref('')
const selectedTags = ref<string[]>([])
const related = ref<string | undefined>()
const filters = reactive<Record<string, string>>({})
const showAdvanced = ref(false)
const showGovernance = ref(false)
const page = ref(1)
const size = ref(20)
const total = ref(0)

const listProperties = computed(() =>
  [...(schema.value?.properties ?? [])]
    .filter((prop) => prop.showInList && !prop.deprecated)
    .sort((a, b) => a.order - b.order)
)

const searchableProperties = computed(() =>
  [...(schema.value?.properties ?? [])]
    .filter((prop) => prop.searchable && !prop.deprecated)
    .sort((a, b) => a.order - b.order)
)

const relatedOptions = computed(() => visibleFacetOptions(relatedChoices.value))

const formOptions = computed(() => {
  const next: Record<string, SchemaOption[]> = {}
  for (const [iri, items] of Object.entries(options.value)) {
    next[iri] = visibleFacetOptions(items)
  }
  return next
})

const columns = computed(() => {
  const cols = listProperties.value.map((prop) => ({
    title: prop.label,
    dataIndex: prop.iri,
    key: prop.iri
  }))
  if (cols.length === 0) {
    cols.push({ title: '档案', dataIndex: 'iri', key: 'iri' })
  }
  return cols
})

const firstColumnKey = computed(() => columns.value[0]?.key ?? 'iri')

const rows = computed(() => archives.value)

const isSearch = computed(() => route.path.startsWith('/search'))
const showGovernanceEntry = computed(() => props.type === 'Person' && !isSearch.value)

const pageTitle = computed(() => {
  if (isSearch.value) {
    return props.type === 'Organization' ? '机构检索' : '综合检索'
  }
  return props.type === 'Person' ? '人物档案' : '机构档案'
})

const pageLead = computed(() =>
  props.type === 'Person'
    ? '按已发布本体展示可见人物。卡片展示性别、年龄、国籍、证件号码等基本信息，详情进入完整卷宗。'
    : '组织机构与人物档案同构管理，公开内容共享，私有内容仅本人可见。'
)

function cardFields(record: ArchiveListItem): CardField[] {
  const fields = props.type === 'Person'
    ? personCardFields(record, schema.value, options.value)
    : schemaCardFields(record, schema.value, options.value)
  return fields.filter((field) => {
    const value = field.value.trim()
    return Boolean(value) && value !== '未知' && value !== '__unknown__'
  })
}

function isUnknownText(value: string) {
  const text = value.trim()
  return !text || text === '未知' || text === '__unknown__'
}

function cardTitle(record: ArchiveListItem) {
  const name = formatCell(record, 'https://schema.org/name')
  if (!isUnknownText(name)) {
    return name
  }
  const displayName = record.displayName || ''
  if (!isUnknownText(displayName)) {
    return displayName
  }
  return '未命名档案'
}

function cardInitial(record: ArchiveListItem) {
  return cardTitle(record).slice(0, 1)
}

function cardAvatar(record: ArchiveListItem) {
  const value = record.publicValues?.['https://schema.org/image']
  if (Array.isArray(value) && value.length) {
    return String(value[0] || '')
  }
  return value == null ? '' : String(value)
}

function detailPath(iri: string) {
  return `/archives/${encodeArchiveIri(iri)}`
}

function switchSearchType(value: string | number) {
  router.push({ path: '/search', query: { ...route.query, type: String(value) } })
}

function formatCell(record: ArchiveListItem, iri: string) {
  const value = record.publicValues?.[iri]
  if ((value === undefined || value === null || value === '') && iri === 'https://schema.org/name' && record.displayName) {
    return record.displayName
  }
  if (iri !== 'iri' && schema.value) {
    const prop = schema.value.properties.find((item) => item.iri === iri)
    if (prop?.valueType === 'object') {
      return formatObject(iri, value)
    }
  }
  return formatUnknown(value)
}

function formatObject(iri: string, value: unknown) {
  const lookup = (item: unknown) => options.value[iri]?.find((option) => option.value === item)?.label ?? String(item ?? '')
  if (Array.isArray(value)) {
    return value.map(lookup).join('、')
  }
  if (value === undefined || value === null || value === '') {
    return ''
  }
  return lookup(value)
}

function formatUnknown(value: unknown) {
  if (value === undefined || value === null) return ''
  if (Array.isArray(value)) return value.map((item) => String(item)).join('、')
  if (typeof value === 'boolean') return value ? '是' : '否'
  return String(value)
}

function activeFilters() {
  const active: Record<string, string> = {}
  for (const prop of searchableProperties.value) {
    const value = filters[prop.iri]
    if (value) {
      active[prop.iri] = value
    }
  }
  return active
}

async function loadRelatedChoices() {
  const relatedType = props.type === 'Person' ? 'Organization' : 'Person'
  const relatedPage = await searchArchives({ type: relatedType, page: 1, size: 100 })
  relatedChoices.value = visibleFacetOptions(relatedPage.items.map((item) => ({
    value: item.iri,
    label: cardTitle(item)
  })))
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    schema.value = await fetchSchema(props.type)
    options.value = await fetchOptions(props.type)
    tags.value = await listTags()
    await runSearch()
    await loadRelatedChoices()
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function runSearch() {
  loading.value = true
  error.value = ''
  try {
    const result = await searchArchives({
      type: props.type,
      q: q.value || undefined,
      tag: selectedTags.value,
      org: props.type === 'Person' ? related.value : undefined,
      person: props.type === 'Organization' ? related.value : undefined,
      filters: activeFilters(),
      page: page.value,
      size: size.value
    })
    archives.value = result.items
    total.value = result.total
    page.value = result.page
    size.value = result.size
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '检索失败'
  } finally {
    loading.value = false
  }
}

async function searchFromFirstPage() {
  page.value = 1
  await runSearch()
}

async function selectTag(id?: string) {
  if (!id) {
    selectedTags.value = []
  } else if (selectedTags.value.includes(id)) {
    selectedTags.value = selectedTags.value.filter((item) => item !== id)
  } else {
    selectedTags.value = [...selectedTags.value, id]
  }
  await searchFromFirstPage()
}

async function onPageChange(nextPage: number, nextSize: number) {
  page.value = nextPage
  size.value = Math.min(nextSize || 20, 100)
  await runSearch()
}

async function exportCurrent() {
  exporting.value = true
  error.value = ''
  try {
    const job = await submitExport({
      type: props.type,
      q: q.value || undefined,
      tag: selectedTags.value,
      org: props.type === 'Person' ? related.value : undefined,
      person: props.type === 'Organization' ? related.value : undefined,
      filters: activeFilters()
    })
    let current = job
    for (let i = 0; i < 40 && current.status !== 'completed' && current.status !== 'failed'; i++) {
      await new Promise((resolve) => setTimeout(resolve, 150))
      current = await fetchExportJob(job.jobId)
    }
    if (current.status !== 'completed') {
      throw new Error(current.error || '导出失败')
    }
    const blob = await downloadExportFile(job.jobId)
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = props.type === 'Person' ? 'persons.csv' : 'orgs.csv'
    link.click()
    URL.revokeObjectURL(url)
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '导出失败'
  } finally {
    exporting.value = false
  }
}

async function create() {
  saving.value = true
  error.value = ''
  try {
    const payload = schema.value ? writableValues(schema.value, draft.value) : draft.value
    const created = props.type === 'Person' ? await createPerson(payload) : await createOrg(payload)
    creating.value = false
    draft.value = {}
    await router.push(detailPath(created.iri))
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '创建失败'
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  if (typeof route.query.q === 'string') {
    q.value = route.query.q
  }
  load()
})
watch(() => props.type, () => {
  page.value = 1
  q.value = typeof route.query.q === 'string' ? route.query.q : ''
  selectedTags.value = []
  related.value = undefined
  Object.keys(filters).forEach((key) => {
    delete filters[key]
  })
  load()
})
watch(() => route.query.q, (value) => {
  if (!isSearch.value) {
    return
  }
  q.value = typeof value === 'string' ? value : ''
  searchFromFirstPage()
})
</script>
<style scoped>
.search-form {
  margin-bottom: 16px;
  row-gap: 8px;
}
</style>
