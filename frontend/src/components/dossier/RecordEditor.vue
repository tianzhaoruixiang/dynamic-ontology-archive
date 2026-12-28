<template>
  <EditorModal :title="`${record ? '编辑' : '新增'}${property.label}`" :busy="busy" :disabled="disabled" :error="error" @save="save" @close="emit('close')">
    <a-form class="editor-form" layout="vertical" :disabled="busy" @finish="save">
      <a-form-item label="可见范围">
        <a-radio-group v-model:value="layer" :disabled="Boolean(record) || busy">
          <a-radio value="public" :disabled="!canWritePublic">公开</a-radio>
          <a-radio value="private">私有</a-radio>
        </a-radio-group>
      </a-form-item>
      <a-alert v-if="layer === 'private' && !record" class="editor-hint" type="info" message="保存后，这里只显示私有记录。" show-icon />
      <a-alert v-if="layer === 'public' && hasPrivate" class="editor-hint" type="info" message="已有私有记录，页面仍只显示私有记录。" show-icon />
      <a-form-item v-for="field in property.recordFields" :key="field.name" :label="field.label" :required="field.required" :data-item="field.name">
        <a-checkbox v-if="field.valueType === 'boolean'" v-model:checked="draft[field.name]" :data-field="field.name">{{ draft[field.name] ? '是' : '否' }}</a-checkbox>
        <a-space v-else-if="field.valueType === 'file'" wrap>
          <a-upload
            accept="image/png,image/jpeg,image/webp,image/gif,application/pdf"
            :show-upload-list="false"
            :disabled="busy || disabled"
            :before-upload="(file: File) => pick(file, field.name)"
          >
            <a-button :disabled="busy || disabled">{{ draft[field.name] ? '替换附件' : '选择附件' }}</a-button>
          </a-upload>
          <template v-if="draft[field.name]">
            <a-tag>附件已上传</a-tag>
            <a-button data-test="remove-attachment" size="small" type="link" danger :disabled="busy" @click="draft[field.name] = ''">移除附件</a-button>
          </template>
        </a-space>
        <a-date-picker
          v-else-if="field.valueType === 'datetime'"
          :value="pickerValue(draft[field.name])"
          :show-time="{ format: 'HH:mm' }"
          format="YYYY-MM-DD HH:mm"
          value-format="YYYY-MM-DDTHH:mm"
          :placeholder="rawHint(field.name) || '请选择时间'"
          style="width: 100%"
          @update:value="draft[field.name] = $event ?? ''"
        />
        <a-date-picker
          v-else-if="field.valueType === 'date'"
          :value="pickerValue(draft[field.name])"
          value-format="YYYY-MM-DD"
          :placeholder="rawHint(field.name) || '请选择日期'"
          style="width: 100%"
          @update:value="draft[field.name] = $event ?? ''"
        />
        <a-input-number
          v-else-if="field.valueType === 'number'"
          :value="draft[field.name] ?? ''"
          :data-field="field.name"
          style="width: 100%"
          @update:value="draft[field.name] = $event ?? ''"
        />
        <a-textarea v-else-if="longFields.includes(field.name)" v-model:value="draft[field.name]" :data-field="field.name" :auto-size="{ minRows: 3, maxRows: 8 }" />
        <a-input v-else v-model:value="draft[field.name]" :data-field="field.name" />
      </a-form-item>
    </a-form>
  </EditorModal>
</template>
<script setup lang="ts">
import { reactive, ref } from 'vue'
import { uploadAttachment, type Layer, type UiProperty } from '../../api/archive'
import { saveRecord, type RecordValue } from '../../dossier/recordOps'
import dayjs from 'dayjs'
import { useEditorBusy } from '../../dossier/useEditorBusy'
import EditorModal from './EditorModal.vue'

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

function pickerValue(value: unknown) {
  const text = String(value ?? '')
  return /^\d{4}-\d{2}-\d{2}/.test(text) && dayjs(text).isValid() ? text : undefined
}

// 无法解析的旧值保留在草稿里，只在占位文字中提示
function rawHint(name: string) {
  return draft[name] && !pickerValue(draft[name]) ? String(draft[name]) : ''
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

function pick(file: File, name: string) {
  upload(file, name)
  return false
}

async function upload(file: File, name: string) {
  if (busy.value || props.disabled) return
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
