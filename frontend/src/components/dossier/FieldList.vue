<template>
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

function text(property: UiProperty, value: unknown) {
  if (property.valueType === 'boolean') {
    return String(value) === 'true' ? '是' : '否'
  }
  return props.options[property.iri]?.find((option) => option.value === value)?.label ?? String(value)
}
</script>
