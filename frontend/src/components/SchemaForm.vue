<template>
  <a-form layout="vertical" class="schema-form">
    <template v-for="group in groupedProperties" :key="group.name">
      <h3 v-if="group.name" class="schema-group">{{ group.name }}</h3>
      <div class="schema-grid">
      <a-form-item
        v-for="prop in group.properties"
        :key="prop.iri"
        :label="prop.label"
        :required="prop.required"
      >
        <span v-if="readonly || prop.deprecated">
          <template v-if="prop.valueType === 'object'">
            <template v-for="(item, index) in objectItems(values[prop.iri])" :key="String(item)">
              <a v-if="isArchiveIri(item)" :href="archivePath(item)">{{ optionLabel(prop.iri, item) }}</a>
              <span v-else>{{ optionLabel(prop.iri, item) }}</span>
              <span v-if="index < objectItems(values[prop.iri]).length - 1">、</span>
            </template>
          </template>
          <template v-else>{{ formatValue(values[prop.iri], prop) }}</template>
        </span>
        <a-select
          v-else-if="prop.valueType === 'object'"
          v-model:value="model[prop.iri]"
          mode="multiple"
          :options="optionsFor(prop.iri)"
          allow-clear
          show-search
          option-filter-prop="label"
        />
        <a-select
          v-else
          v-model:value="model[prop.iri]"
          mode="tags"
          :token-separators="[',']"
        />
        <div v-if="!readonly && !prop.deprecated && prop.valueType === 'object'" class="object-links">
          <template v-for="(item, index) in objectItems(model[prop.iri])" :key="`link-${String(item)}`">
            <a v-if="isArchiveIri(item)" :href="archivePath(item)">打开{{ optionLabel(prop.iri, item) }}</a>
            <span v-if="index < objectItems(model[prop.iri]).length - 1">、</span>
          </template>
        </div>
      </a-form-item>
      </div>
    </template>
  </a-form>
</template>
<script setup lang="ts">
import { computed, reactive, watch } from 'vue'
import { appHref } from '../api/paths'
import { visibleFacetOptions } from '../archive/personList'

export type UiProperty = {
  iri: string
  name: string
  label: string
  description?: string
  valueType: string
  multiValued: boolean
  required: boolean
  deprecated: boolean
  group: string
  order: number
  showInDetail: boolean
  showInList: boolean
  searchable: boolean
}

export type UiSchema = {
  type: string
  version: string
  properties: UiProperty[]
}

export type SchemaOption = {
  value: string
  label: string
}

const props = withDefaults(defineProps<{
  schema: UiSchema
  values: Record<string, unknown>
  readonly: boolean
  options?: Record<string, SchemaOption[]>
}>(), {
  options: () => ({})
})

const emit = defineEmits<{
  'update:values': [Record<string, unknown>]
}>()

const model = reactive<Record<string, unknown>>(normalizeValues(props.values))

watch(
  () => props.values,
  (v) => {
    const next = normalizeValues(v)
    Object.keys(model).forEach((key) => {
      if (!(key in next)) {
        delete model[key]
      }
    })
    Object.assign(model, next)
  }
)

watch(
  model,
  () => {
    emit('update:values', { ...model })
  },
  { deep: true }
)

const visibleProperties = computed(() =>
  [...(props.schema.properties ?? [])]
    .filter((p) => {
      if (!p.showInDetail || p.valueType === 'record') {
        return false
      }
      if (p.deprecated) {
        const value = props.values[p.iri]
        return value !== undefined && value !== null && value !== ''
      }
      if (props.readonly) {
        const value = props.values[p.iri]
        if (value === undefined || value === null || value === '') {
          return false
        }
        if (Array.isArray(value) && value.length === 0) {
          return false
        }
      }
      return true
    })
    .sort((a, b) => a.order - b.order)
)

const groupedProperties = computed(() => {
  const groups: { name: string; properties: UiProperty[] }[] = []
  const byGroup = new Map<string, UiProperty[]>()
  for (const prop of visibleProperties.value) {
    const name = prop.group || ''
    if (!byGroup.has(name)) {
      byGroup.set(name, [])
      groups.push({ name, properties: byGroup.get(name)! })
    }
    byGroup.get(name)!.push(prop)
  }
  return groups
})

function optionsFor(iri: string): SchemaOption[] {
  return visibleFacetOptions(props.options?.[iri] ?? [])
}

function optionLabel(iri: string, value: unknown): string {
  const match = optionsFor(iri).find((option) => option.value === value)
  return match ? match.label : String(value ?? '')
}

function objectItems(value: unknown): unknown[] {
  if (value === undefined || value === null || value === '') {
    return []
  }
  return Array.isArray(value) ? value : [value]
}

function normalizeValues(values: Record<string, unknown>) {
  const next: Record<string, unknown> = {}
  for (const [iri, value] of Object.entries(values || {})) {
    next[iri] = objectItems(value)
  }
  return next
}

function isArchiveIri(value: unknown): boolean {
  return typeof value === 'string' && (value.startsWith('https://archive.local/id/person/') || value.startsWith('https://archive.local/id/org/'))
}

function archivePath(value: unknown): string {
  return appHref(`/archives/${encodeURIComponent(String(value))}`)
}

function formatValue(value: unknown, prop: UiProperty): string {
  if (value === undefined || value === null || value === '') {
    return ''
  }
  if (prop.valueType === 'boolean') {
    return objectItems(value).map((item) => item === true || item === 'true' ? '是' : '否').join('、')
  }
  if (prop.valueType === 'object') {
    if (Array.isArray(value)) {
      return value.map((item) => optionLabel(prop.iri, item)).join('、')
    }
    return optionLabel(prop.iri, value)
  }
  if (Array.isArray(value)) {
    return value.map((item) => String(item)).join('、')
  }
  return String(value)
}

defineExpose({ model })
</script>
<style scoped>
.schema-group {
  margin: 18px 0 10px;
  padding-bottom: 6px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  font-size: 16px;
}
.schema-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
@media (max-width: 900px) {
  .schema-grid {
    grid-template-columns: 1fr;
  }
}
.object-links {
  margin-top: 6px;
}
.schema-form :deep(.ant-form-item) {
  margin-bottom: 12px;
}
.schema-form :deep(.ant-form-item-label > label) {
  color: #8a8f98;
}
</style>
