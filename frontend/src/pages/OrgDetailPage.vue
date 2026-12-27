<template>
  <OrgStructurePage :iri="iri" />
</template>
<script setup lang="ts">
import OrgStructurePage from './OrgStructurePage.vue'

defineProps<{ iri: string }>()
</script>
