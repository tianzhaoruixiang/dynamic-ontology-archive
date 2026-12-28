<template>
  <a-modal
    :open="true"
    :title="title"
    :width="width"
    :closable="!busy"
    :keyboard="!busy"
    :mask-closable="false"
    centered
    wrap-class-name="dossier-editor"
    @cancel="close"
  >
    <slot />
    <a-alert v-if="error" class="record-error" type="error" :message="error" show-icon />
    <template #footer>
      <a-button data-test="cancel" :disabled="busy" @click="close">取消</a-button>
      <a-button data-test="save" type="primary" :loading="busy" :disabled="disabled" @click="emit('save')">{{ saveText }}</a-button>
    </template>
  </a-modal>
</template>
<script setup lang="ts">
const props = withDefaults(defineProps<{
  title: string
  busy?: boolean
  disabled?: boolean
  error?: string
  width?: number
  saveText?: string
}>(), { error: '', width: 560, saveText: '保存' })
const emit = defineEmits<{ save: []; close: [] }>()

function close() {
  if (!props.busy) emit('close')
}
</script>
