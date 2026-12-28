<template>
  <EditorModal :title="title" :busy="busy" :disabled="disabled" :error="error" :width="760" @save="save" @close="emit('close')">
    <a-space direction="vertical" class="editor-layer" :size="8">
      <a-radio-group v-model:value="layer" :disabled="busy">
        <a-radio value="public" :disabled="!canWritePublic">公开</a-radio>
        <a-radio value="private">私有</a-radio>
      </a-radio-group>
      <a-alert v-if="hasPrivate && layer === 'public'" type="info" message="已有私有值，页面仍优先显示私有值。" show-icon />
    </a-space>
    <!-- disabled 不是 SchemaForm 的属性，会透传给它的根元素 a-form，由后者禁用全部输入 -->
    <SchemaForm
      :key="layer"
      :schema="{ type: 'Person', version: '', properties: editable }"
      :values="original"
      :readonly="false"
      :options="options"
      :disabled="busy"
      @update:values="draft = $event"
    />
  </EditorModal>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  putPrivate, putPublic, type ArchiveView, type Layer, type SchemaOption, type UiProperty
} from '../../api/archive'
import { asItems, layerItems } from '../../dossier/overlay'
import { useEditorBusy } from '../../dossier/useEditorBusy'
import SchemaForm from '../SchemaForm.vue'
import EditorModal from './EditorModal.vue'

const props = defineProps<{
  title: string
  properties: UiProperty[]
  archive: ArchiveView
  options: Record<string, SchemaOption[]>
  canWritePublic: boolean
  /** 页面上有其他写入正在进行，暂时不能保存 */
  disabled?: boolean
}>()
const emit = defineEmits<{ saved: []; close: []; busy: [value: boolean] }>()

const layer = ref<Layer>(props.canWritePublic ? 'public' : 'private')
const editable = computed(() => props.properties.filter((item) => !item.deprecated))
// 用快照而不是计算属性：编辑期间页面可能因标签、头像等操作重新加载，不能覆盖用户已填的内容
const original = ref(currentValues())
const hasPrivate = computed(() => editable.value.some((item) => layerItems(props.archive, item.iri, 'private').length))
const draft = ref<Record<string, unknown>>({ ...original.value })
const busy = useEditorBusy(emit)
const error = ref('')

watch(layer, () => {
  original.value = currentValues()
  draft.value = { ...original.value }
})

function currentValues(): Record<string, unknown[]> {
  return Object.fromEntries(editable.value.map((item) => [item.iri, layerItems(props.archive, item.iri, layer.value)]))
}

async function save() {
  if (busy.value || props.disabled) return
  const changed = Object.fromEntries(
    editable.value
      .map((item) => [item.iri, asItems(draft.value[item.iri])] as const)
      .filter(([iri, items]) => JSON.stringify(items) !== JSON.stringify(original.value[iri]))
  )
  if (!Object.keys(changed).length) {
    emit('close')
    return
  }
  busy.value = true
  error.value = ''
  try {
    await (layer.value === 'private' ? putPrivate : putPublic)(props.archive.iri, changed)
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>
