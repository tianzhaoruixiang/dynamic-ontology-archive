<template>
  <ul class="org-tree">
    <li v-for="node in nodes" :key="node.iri">
      <div class="org-tree-row" :class="{ active: node.iri === selectedIri }">
        <button
          v-if="node.children.length"
          type="button"
          class="tree-toggle"
          :aria-expanded="expanded.has(node.iri)"
          @click="emit('toggle', node.iri)"
        >{{ expanded.has(node.iri) ? '▾' : '▸' }}</button>
        <span v-else class="tree-toggle placeholder">•</span>
        <button type="button" class="tree-node" @click="emit('select', node.iri)">{{ node.name }}</button>
      </div>
      <OrgTreeNodes
        v-if="node.children.length && expanded.has(node.iri)"
        :nodes="node.children"
        :selected-iri="selectedIri"
        :expanded="expanded"
        @toggle="emit('toggle', $event)"
        @select="emit('select', $event)"
      />
    </li>
  </ul>
</template>
<script setup lang="ts">
import type { OrgNode } from '../archive/orgStructure'

defineProps<{
  nodes: OrgNode[]
  selectedIri: string
  expanded: Set<string>
}>()

const emit = defineEmits<{
  toggle: [iri: string]
  select: [iri: string]
}>()
</script>
