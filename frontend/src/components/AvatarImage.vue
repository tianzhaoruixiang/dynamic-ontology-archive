<template>
  <div class="archive-avatar" :class="sizeClass">
    <img v-if="displaySrc" :src="displaySrc" :alt="alt || fallback" />
    <span v-else>{{ fallback }}</span>
  </div>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { loadSession } from '../api/archive'
import { apiUrl } from '../api/paths'

const props = withDefaults(defineProps<{
  src?: string
  fallback: string
  alt?: string
  size?: 'default' | 'small' | 'dossier'
}>(), {
  src: '',
  alt: '',
  size: 'default'
})

const blobUrl = ref('')
const sizeClass = computed(() => ({
  small: props.size === 'small',
  dossier: props.size === 'dossier'
}))
const displaySrc = computed(() => {
  if (blobUrl.value) {
    return blobUrl.value
  }
  if (props.src && /^https?:\/\//.test(props.src)) {
    return props.src
  }
  return ''
})

watch(
  () => props.src,
  async (src) => {
    revoke()
    if (!src || /^https?:\/\//.test(src) || !(src.startsWith('/api/') || src.startsWith('/DynamicOntologyArchiveService/rest/api/'))) {
      return
    }
    const session = loadSession()
    const headers = new Headers()
    if (session) {
      headers.set('userId', session.userId)
      headers.set('loginName', session.loginName)
      headers.set('tgt', session.tgt)
    }
    try {
      const response = await fetch(apiUrl(src), { headers })
      if (!response.ok) {
        return
      }
      const blob = await response.blob()
      blobUrl.value = URL.createObjectURL(blob)
    } catch {
      blobUrl.value = ''
    }
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  revoke()
})

function revoke() {
  if (blobUrl.value) {
    URL.revokeObjectURL(blobUrl.value)
    blobUrl.value = ''
  }
}
</script>
<style scoped>
.archive-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: inherit;
  display: block;
}
.archive-avatar.dossier {
  width: 140px;
  height: 140px;
  max-width: 100%;
  margin: 0 auto 16px;
  border-radius: 32px;
  font-size: 56px;
}
</style>
