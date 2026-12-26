<template>
  <div class="page-card">
    <div class="page-toolbar">
      <h2>{{ type === 'Person' ? '人物档案' : '机构档案' }}</h2>
      <a-button type="primary" @click="creating = true">新建</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-form layout="inline" class="search-form" @submit.prevent="searchFromFirstPage">
      <a-form-item label="关键词">
        <a-input v-model:value="q" allow-clear placeholder="名称 / 别名 / 可检索属性" style="width: 220px" />
      </a-form-item>
      <a-form-item v-for="prop in searchableProperties" :key="prop.iri" :label="prop.label">
        <a-select
          v-if="prop.valueType === 'object'"
          v-model:value="filters[prop.iri]"
          allow-clear
          show-search
          :options="(options[prop.iri] || []).map((item) => ({ value: item.value, label: item.label }))"
          style="width: 180px"
        />
        <a-input v-else v-model:value="filters[prop.iri]" allow-clear style="width: 160px" />
      </a-form-item>
      <a-form-item label="标签">
        <a-select
          v-model:value="tag"
          allow-clear
          :options="tags.map((item) => ({ value: item.id, label: item.name }))"
          style="width: 160px"
        />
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
        <a-button type="primary" html-type="submit">检索</a-button>
      </a-form-item>
    </a-form>
    <a-table
      :columns="columns"
      :data-source="rows"
      :loading="loading"
      row-key="iri"
      :pagination="false"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === firstColumnKey">
          <router-link :to="detailPath(record.iri)">{{ formatCell(record, String(column.key)) || record.iri }}</router-link>
        </template>
        <template v-else>
          {{ formatCell(record, String(column.key)) }}
        </template>
      </template>
    </a-table>
    <a-pagination
      style="margin-top: 16px; text-align: right"
      :current="page"
      :page-size="size"
      :total="total"
      :show-size-changer="true"
      :page-size-options="['20', '50', '100']"
      @change="onPageChange"
      @showSizeChange="onPageChange"
    />

    <a-modal
      v-model:open="creating"
      :title="type === 'Person' ? '新建人物' : '新建机构'"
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
        :options="options"
        @update:values="draft = $event"
      />
    </a-modal>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import {
  ApiError,
  createOrg,
  createPerson,
  encodeArchiveIri,
  fetchOptions,
  fetchSchema,
  listTags,
  searchArchives,
  type ArchiveListItem,
  type ArchiveTag,
  type SchemaOption,
  type UiSchema
} from '../api/archive'
import { writableValues } from '../api/writePayload'

const props = defineProps<{ type: 'Person' | 'Organization' }>()
const router = useRouter()
const schema = ref<UiSchema | null>(null)
const archives = ref<ArchiveListItem[]>([])
const options = ref<Record<string, SchemaOption[]>>({})
const relatedChoices = ref<SchemaOption[]>([])
const tags = ref<ArchiveTag[]>([])
const loading = ref(false)
const saving = ref(false)
const creating = ref(false)
const error = ref('')
const draft = ref<Record<string, unknown>>({})
const q = ref('')
const tag = ref<string | undefined>()
const related = ref<string | undefined>()
const filters = reactive<Record<string, string>>({})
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

const relatedOptions = computed(() =>
  relatedChoices.value.map((item) => ({ value: item.value, label: item.label }))
)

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

function detailPath(iri: string) {
  return `/archives/${encodeArchiveIri(iri)}`
}

function formatCell(record: ArchiveListItem, iri: string) {
  const value = record.publicValues?.[iri]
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
  relatedChoices.value = relatedPage.items.map((item) => ({
    value: item.iri,
    label: String(item.publicValues?.['https://schema.org/name'] ?? item.iri)
  }))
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
      tag: tag.value,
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

async function onPageChange(nextPage: number, nextSize: number) {
  page.value = nextPage
  size.value = Math.min(nextSize || 20, 100)
  await runSearch()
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

onMounted(load)
watch(() => props.type, () => {
  page.value = 1
  q.value = ''
  tag.value = undefined
  related.value = undefined
  Object.keys(filters).forEach((key) => {
    delete filters[key]
  })
  load()
})
</script>
<style scoped>
.search-form {
  margin-bottom: 16px;
  row-gap: 8px;
}
</style>
