<template>
  <section :id="`dossier-${sectionKey}`" class="dossier-section">
    <header>
      <h3>{{ title }}</h3>
      <span v-if="empty" class="muted">暂无数据</span>
      <div class="dossier-section-actions"><slot name="actions" /></div>
    </header>
    <slot />
  </section>
</template>
<script setup lang="ts">
defineProps<{ sectionKey: string; title: string; empty: boolean }>()
</script>
