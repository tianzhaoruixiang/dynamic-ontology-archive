<template>
  <a-alert v-if="error" type="error" :message="error" show-icon />
  <template v-if="analysis && analysis.relatedPersons.length">
    <h4>关系人</h4>
    <ul class="analysis-list">
      <li v-for="(person, index) in analysis.relatedPersons" :key="`${person.iri}-${person.type}-${index}`">
        <a :href="appHref(`/archives/${encodeArchiveIri(person.iri)}`)">{{ person.name }}</a>
        <span>{{ person.typeLabel }}</span>
        <span v-if="person.directionLabel">{{ person.directionLabel }}</span>
        <span v-if="person.layer === 'private'" class="private-mark">私有补充</span>
      </li>
    </ul>
  </template>
  <RelationGraph
    v-if="analysis && analysis.graph.edges.length"
    :nodes="analysis.graph.nodes"
    :edges="analysis.graph.edges"
    @select="emit('select', $event)"
  />
</template>
<script setup lang="ts">
import { encodeArchiveIri, type PersonAnalysis } from '../../api/archive'
import { appHref } from '../../api/paths'
import RelationGraph from '../RelationGraph.vue'

defineProps<{ analysis: PersonAnalysis | null; error: string }>()
const emit = defineEmits<{ select: [iri: string] }>()
</script>
