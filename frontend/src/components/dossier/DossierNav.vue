<template>
  <nav class="dossier-nav">
    <label>显示空面板 <a-switch size="small" :checked="showEmpty" @update:checked="emit('update:showEmpty', Boolean($event))" /></label>
    <template v-for="item in items" :key="item.key">
      <button type="button" :class="{ empty: item.empty, active: active === item.key }" @click="go(item.key)">{{ item.title }}</button>
      <button v-if="item.key === 'resume'" type="button" class="empty" disabled>染色身份</button>
    </template>
  </nav>
</template>
<script setup lang="ts">
import { ref } from 'vue'

defineProps<{ items: { key: string; title: string; empty: boolean }[]; showEmpty: boolean }>()
const emit = defineEmits<{ 'update:showEmpty': [value: boolean] }>()
const active = ref('basic')

function go(key: string) {
  active.value = key
  document.getElementById(`dossier-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}
</script>
