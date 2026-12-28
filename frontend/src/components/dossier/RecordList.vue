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
      <span v-if="isPrivate" class="private-mark">私有</span>
      <p v-for="field in filled(record)" :key="field.name">
        <span class="muted">{{ field.label }}：</span>
        <a v-if="field.valueType === 'file'" href="#" @click.prevent="open(String(record[field.name]))">查看附件</a>
        <span v-else>{{ display(field, record[field.name]) }}</span>
      </p>
      <details v-if="property.iri === IRI.provenance && record.originalValues">
        <summary class="muted">查看原始字段值</summary>
        <pre class="review-json">{{ originalValues(record) }}</pre>
      </details>
      <a-tag v-if="filterable && isNegative(record)" color="orange">负面记录</a-tag>
      <a-space v-if="editable" class="record-actions">
        <a-button size="small" type="link" :disabled="busy" @click="emit('edit', record)">编辑</a-button>
        <a-popconfirm title="确定删除这条记录？" ok-text="删除" cancel-text="取消" :disabled="busy" @confirm="emit('remove', record)">
          <a-button size="small" type="link" danger :disabled="busy">删除</a-button>
        </a-popconfirm>
      </a-space>
    </article>
    <p v-if="!visible.length" class="muted">没有符合条件的记录</p>
    <p v-if="error" class="record-error">{{ error }}</p>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { fetchAttachment, type RecordField, type UiProperty } from '../../api/archive'
import { formatTime } from '../../dossier/formatTime'
import type { RecordValue } from '../../dossier/recordOps'
import { IRI } from '../../dossier/sections'

const props = defineProps<{
  property: UiProperty
  items: unknown[]
  isPrivate: boolean
  showTitle?: boolean
  editable?: boolean
  busy?: boolean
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

function originalValues(record: RecordValue) {
  const raw = String(record.originalValues ?? '')
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

function isNegative(record: RecordValue) {
  return String(record.negative ?? 'true') !== 'false'
}

function filled(record: RecordValue): RecordField[] {
  return (props.property.recordFields ?? []).filter((field) => {
    const value = record[field.name]
    return value !== undefined && value !== null && value !== '' && !(filterable.value && field.name === 'negative')
      && !(props.property.iri === IRI.provenance && field.name === 'originalValues')
  })
}

function display(field: RecordField, value: unknown) {
  if (field.valueType === 'boolean') {
    return String(value) === 'true' ? '是' : '否'
  }
  if (field.valueType === 'datetime' && String(value).includes('T')) {
    return formatTime(String(value))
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
