<template>
  <div class="page-card">
    <div class="page-toolbar">
      <h2>{{ type === 'Person' ? '人物档案' : '机构档案' }}</h2>
      <a-button type="primary" @click="creating = true">新建</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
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
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import {
  ApiError,
  createOrg,
  createPerson,
  encodeArchiveIri,
  fetchOptions,
  fetchSchema,
  listOrgs,
  listPersons,
  type ArchiveListItem,
  type SchemaOption,
  type UiSchema
} from '../api/archive'
import { writableValues } from '../api/writePayload'

const props = defineProps<{ type: 'Person' | 'Organization' }>()
const router = useRouter()
const schema = ref<UiSchema | null>(null)
const archives = ref<ArchiveListItem[]>([])
const options = ref<Record<string, SchemaOption[]>>({})
const loading = ref(false)
const saving = ref(false)
const creating = ref(false)
const error = ref('')
const draft = ref<Record<string, unknown>>({})

const listProperties = computed(() =>
  [...(schema.value?.properties ?? [])]
    .filter((prop) => prop.showInList && !prop.deprecated)
    .sort((a, b) => a.order - b.order)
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

async function load() {
  loading.value = true
  error.value = ''
  try {
    schema.value = await fetchSchema(props.type)
    options.value = await fetchOptions(props.type)
    archives.value = props.type === 'Person' ? await listPersons() : await listOrgs()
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
watch(() => props.type, load)
</script>
