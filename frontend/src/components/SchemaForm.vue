<template>
  <a-form layout="vertical">
    <template v-for="group in groupedProperties" :key="group.name">
      <h3 v-if="group.name" class="schema-group">{{ group.name }}</h3>
      <a-form-item
        v-for="prop in group.properties"
        :key="prop.iri"
        :label="prop.label"
        :required="prop.required"
      >
        <span v-if="readonly || prop.deprecated">{{ formatValue(values[prop.iri], prop) }}</span>
        <a-select
          v-else-if="prop.valueType === 'object'"
          v-model:value="model[prop.iri]"
          :mode="prop.multiValued ? 'multiple' : undefined"
          :options="optionsFor(prop.iri)"
          allow-clear
          show-search
          option-filter-prop="label"
        />
        <a-input
          v-else-if="(prop.valueType === 'string' || prop.valueType === 'url') && !prop.multiValued"
          v-model:value="model[prop.iri]"
        />
        <a-select
          v-else-if="prop.multiValued"
          v-model:value="model[prop.iri]"
          mode="tags"
          :token-separators="[',']"
        />
        <a-input-number v-else-if="prop.valueType === 'number'" v-model:value="model[prop.iri]" />
        <a-date-picker
          v-else-if="prop.valueType === 'date'"
          v-model:value="model[prop.iri]"
          value-format="YYYY-MM-DD"
        />
        <a-switch v-else-if="prop.valueType === 'boolean'" v-model:checked="model[prop.iri]" />
        <a-select v-else v-model:value="model[prop.iri]" />
      </a-form-item>
    </template>
  </a-form>
</template>
<script setup lang="ts">
import { computed, reactive, watch } from 'vue'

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

const model = reactive<Record<string, unknown>>({ ...props.values })

watch(
  () => props.values,
  (v) => {
    Object.keys(model).forEach((key) => {
      if (!(key in v)) {
        delete model[key]
      }
    })
    Object.assign(model, v)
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
      if (!p.showInDetail) {
        return false
      }
      if (p.deprecated) {
        const value = props.values[p.iri]
        return value !== undefined && value !== null && value !== ''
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
  return props.options?.[iri] ?? []
}

function optionLabel(iri: string, value: unknown): string {
  const match = optionsFor(iri).find((option) => option.value === value)
  return match ? match.label : String(value ?? '')
}

function formatValue(value: unknown, prop: UiProperty): string {
  if (value === undefined || value === null || value === '') {
    return ''
  }
  if (prop.valueType === 'boolean') {
    return value ? '是' : '否'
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
  margin: 16px 0 8px;
  font-size: 16px;
}
</style>
