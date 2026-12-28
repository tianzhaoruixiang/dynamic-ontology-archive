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
      <circle :cx="node.x" :cy="node.y" :r="node.r" />
      <text :x="node.x" :y="node.nameY" text-anchor="middle">{{ node.label }}</text>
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
const FONT_SIZE = 12
const LINE_HEIGHT = 17
const NAME_GAP = 13
// 连线文字默认放在中点，压到姓名时依次改用两侧的位置
const LABEL_POSITIONS = [0.5, 0.42, 0.58, 0.36, 0.64]

const laidOutNodes = computed(() => {
  const nodes = props.nodes || []
  const others = nodes.filter((node) => !node.center)
  return nodes.map((node) => {
    if (node.center) {
      return { ...node, x: CX, y: CY, r: 28, nameY: CY + 28 + NAME_GAP }
    }
    const index = others.findIndex((item) => item.iri === node.iri)
    const count = Math.max(others.length, 1)
    const angle = -Math.PI / 2 + (2 * Math.PI * index) / count
    const y = CY + RADIUS * Math.sin(angle)
    return { ...node, x: CX + RADIUS * Math.cos(angle), y, r: 22, nameY: y + 22 + NAME_GAP }
  })
})

function overlapsName(label: string, x: number, y: number) {
  return laidOutNodes.value.some((node) =>
    Math.abs(node.x - x) < ((node.label.length + label.length) * FONT_SIZE) / 2 &&
    Math.abs(node.nameY - y) < LINE_HEIGHT)
}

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
    const spots = LABEL_POSITIONS.map((t) => ({
      lx: from.x + (to.x - from.x) * t,
      ly: from.y + (to.y - from.y) * t + 4
    }))
    const spot = spots.find((item) => !overlapsName(edge.label, item.lx, item.ly)) ?? spots[0]
    return [{ x1: from.x, y1: from.y, x2: to.x, y2: to.y, ...spot, label: edge.label }]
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
  stroke: #8a8f98;
  stroke-width: 1.5;
}
.relation-edge-label {
  fill: #f7f8f8;
}
/* 连线会穿过文字，用卡片底色描边隔开 */
.relation-edge-label,
.relation-node text {
  font-size: 12px;
  stroke: var(--card);
  stroke-width: 4px;
  stroke-linejoin: round;
  paint-order: stroke;
}
.relation-node circle {
  fill: #1a1b1e;
  stroke: #8a8f98;
  stroke-width: 2;
}
.relation-node.center circle {
  fill: #f7f8f8;
}
.relation-node text {
  fill: #f7f8f8;
  pointer-events: none;
}
.relation-node.center text {
  fill: #08090a;
  stroke: #f7f8f8;
}
.relation-node.selectable {
  cursor: pointer;
}
</style>
