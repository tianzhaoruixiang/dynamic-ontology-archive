<template>
  <form class="dossier-editor" @submit.prevent="save">
    <h4>{{ record ? '编辑' : '新增' }}{{ property.label }}</h4>
    <a-radio-group v-model:value="layer" :disabled="Boolean(record) || busy">
      <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      <a-radio value="private">私有补充层</a-radio>
    </a-radio-group>
    <p v-if="layer === 'private' && !record" class="muted">保存后，你在这里只显示私有记录，公开记录不再并列显示。</p>
    <p v-if="layer === 'public' && hasPrivate" class="muted">该项已有私有补充，保存公开记录后，页面仍只显示私有记录。</p>
    <label v-for="field in property.recordFields" :key="field.name">
      <span>{{ field.label }}<em v-if="field.required"> *</em></span>
      <input v-if="field.valueType === 'boolean'" v-model="draft[field.name]" :data-field="field.name" :disabled="busy" type="checkbox" />
      <template v-else-if="field.valueType === 'file'">
        <input :data-field="field.name" :disabled="busy || disabled" type="file" accept="image/png,image/jpeg,image/webp,image/gif,application/pdf" @change="upload($event, field.name)" />
        <span v-if="draft[field.name]" class="muted">
          附件已上传
          <a-button data-test="remove-attachment" size="small" type="link" danger :disabled="busy" @click="draft[field.name] = ''">移除附件</a-button>
        </span>
      </template>
      <textarea v-else-if="longFields.includes(field.name)" v-model="draft[field.name]" :data-field="field.name" :disabled="busy" rows="3" />
      <input v-else v-model="draft[field.name]" :data-field="field.name" :disabled="busy" :type="inputType(field.valueType)" />
    </label>
    <p v-if="error" class="record-error">{{ error }}</p>
    <a-space>
      <a-button data-test="save" type="primary" :loading="busy" :disabled="disabled" @click="save">保存</a-button>
      <a-button :disabled="busy" @click="emit('close')">取消</a-button>
    </a-space>
  </form>
</template>
<script setup lang="ts">
import { reactive, ref } from 'vue'
import { uploadAttachment, type Layer, type UiProperty } from '../../api/archive'
import { saveRecord, type RecordValue } from '../../dossier/recordOps'
import { useEditorBusy } from '../../dossier/useEditorBusy'

const props = defineProps<{
  iri: string
  property: UiProperty
  canWritePublic: boolean
  /** 该属性已有当前用户的私有记录 */
  hasPrivate?: boolean
  /** 页面上有其他写入正在进行，暂时不能保存 */
  disabled?: boolean
  record?: RecordValue
  recordLayer?: Layer
}>()
const emit = defineEmits<{ saved: []; close: []; busy: [value: boolean] }>()

const longFields = ['description', 'content', 'summary']
const layer = ref<Layer>(props.recordLayer ?? (props.canWritePublic ? 'public' : 'private'))
const initial = initialDraft()
const draft = reactive<Record<string, any>>({ ...initial })
const busy = useEditorBusy(emit)
const error = ref('')

function initialDraft(): RecordValue {
  const values: RecordValue = {}
  for (const field of props.property.recordFields ?? []) {
    const value = props.record?.[field.name]
    if (field.valueType === 'boolean') {
      values[field.name] = String(value ?? 'true') !== 'false'
    } else if (field.valueType === 'datetime' && value) {
      values[field.name] = toLocalInput(String(value))
    } else {
      values[field.name] = value ?? ''
    }
  }
  return values
}

function toLocalInput(value: string) {
  const date = new Date(value.includes('T') ? value : `${value}T00:00`)
  if (Number.isNaN(date.getTime())) return ''
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}

function inputType(type: string) {
  return type === 'date' ? 'date' : type === 'datetime' ? 'datetime-local' : type === 'number' ? 'number' : 'text'
}

function payload(): RecordValue {
  const result: RecordValue = {}
  for (const field of props.property.recordFields ?? []) {
    const value = draft[field.name]
    // 输入框只精确到分钟，也显示不了无效时间；没改过就写回原值，避免只有日期的时间被补上时分
    if (field.valueType === 'datetime' && props.record?.[field.name] && value === initial[field.name]) {
      result[field.name] = props.record[field.name]
      continue
    }
    const blank = value === undefined || value === null || String(value).trim() === ''
    if (blank) {
      if (field.required) throw new Error(`${field.label}不能为空`)
      continue
    }
    result[field.name] = field.valueType === 'datetime' ? new Date(String(value)).toISOString() : value
  }
  return result
}

async function upload(event: Event, name: string) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  // 是否有附件以 draft 为准；清空后，失败或移除后还能重新选择同一个文件
  input.value = ''
  if (!file) return
  busy.value = true
  error.value = ''
  try {
    draft[name] = (await uploadAttachment(props.iri, file)).url
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '附件上传失败'
  } finally {
    busy.value = false
  }
}

async function save() {
  if (busy.value || props.disabled) return
  busy.value = true
  error.value = ''
  try {
    await saveRecord(props.iri, props.property.iri, layer.value, payload(), props.record)
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>
