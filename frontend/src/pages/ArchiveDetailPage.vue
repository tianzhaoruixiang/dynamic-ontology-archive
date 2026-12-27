<template>
  <component :is="page" :key="iri" :iri="iri" />
</template>
<script setup lang="ts">
import { computed } from 'vue'
import OrgStructurePage from './OrgStructurePage.vue'
import PersonDossierPage from './PersonDossierPage.vue'

const props = defineProps<{ iri: string }>()
const page = computed(() => (decodeURIComponent(props.iri).includes('/id/org/') ? OrgStructurePage : PersonDossierPage))
</script>
