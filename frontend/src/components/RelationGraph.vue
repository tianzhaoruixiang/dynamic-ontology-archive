<template>
  <svg class="relation-graph" viewBox="0 0 400 400" role="img" aria-label="关系图">
    <line
      v-for="(edge, index) in drawnEdges"
      :key="`edge-${index}`"
      :x1="edge.x1"
      :y1="edge.y1"
      :x2="edge.x2"
      :y2="edge.y2"
      class="relation-edge"
    />
    <text
      v-for="(edge, index) in drawnEdges"
      :key="`label-${index}`"
      :x="edge.lx"
      :y="edge.ly"
      class="relation-edge-label"
      text-anchor="middle"
    >{{ edge.label }}</text>
    <g
      v-for="node in laidOutNodes"
      :key="node.iri"
      :data-iri="node.iri"
      class="relation-node"
      :class="{ center: node.center, selectable: !node.center }"
      @click="onNodeClick(node)"
    >
      <circle :cx="node.x" :cy="node.y" :r="node.center ? 28 : 22" />
      <text :x="node.x" :y="node.y + 4" text-anchor="middle">{{ node.label }}</text>
    </g>
  </svg>
</template>
<script setup lang="ts">
import { computed } from 'vue'

type GraphNode = {
  iri: string
  label: string
  center: boolean
}

type GraphEdge = {
  from: string
  to: string
  label: string
  kind: string
}

const props = defineProps<{
  nodes: GraphNode[]
  edges: GraphEdge[]
}>()

const emit = defineEmits<{
  select: [iri: string]
}>()

const CX = 200
const CY = 200
const RADIUS = 130

const laidOutNodes = computed(() => {
  const nodes = props.nodes || []
  const others = nodes.filter((node) => !node.center)
  return nodes.map((node) => {
    if (node.center) {
      return { ...node, x: CX, y: CY }
    }
    const index = others.findIndex((item) => item.iri === node.iri)
    const count = Math.max(others.length, 1)
    const angle = -Math.PI / 2 + (2 * Math.PI * index) / count
    return {
      ...node,
      x: CX + RADIUS * Math.cos(angle),
      y: CY + RADIUS * Math.sin(angle)
    }
  })
})

const nodeByIri = computed(() => {
  const map = new Map<string, { x: number; y: number }>()
  for (const node of laidOutNodes.value) {
    map.set(node.iri, { x: node.x, y: node.y })
  }
  return map
})

const drawnEdges = computed(() =>
  (props.edges || []).flatMap((edge) => {
    const from = nodeByIri.value.get(edge.from)
    const to = nodeByIri.value.get(edge.to)
    if (!from || !to) {
      return []
    }
    return [{
      x1: from.x,
      y1: from.y,
      x2: to.x,
      y2: to.y,
      lx: (from.x + to.x) / 2,
      ly: (from.y + to.y) / 2 - 8,
      label: edge.label
    }]
  })
)

function onNodeClick(node: GraphNode) {
  if (!node.center) {
    emit('select', node.iri)
  }
}
</script>
<style scoped>
.relation-graph {
  width: 100%;
  max-width: 420px;
  height: auto;
  display: block;
  margin: 0 auto;
}
.relation-edge {
  stroke: #8a7344;
  stroke-width: 1.5;
}
.relation-edge-label {
  fill: #6b5428;
  font-size: 12px;
}
.relation-node circle {
  fill: #1f1a14;
  stroke: #c4a46a;
  stroke-width: 2;
}
.relation-node.center circle {
  fill: #3a2f1d;
}
.relation-node text {
  fill: #f4e6c3;
  font-size: 12px;
  pointer-events: none;
}
.relation-node.selectable {
  cursor: pointer;
}
</style>
