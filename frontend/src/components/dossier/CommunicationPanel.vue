<template>
  <a-alert v-if="error || analysis?.statsError" type="error" :message="error || analysis?.statsError || ''" show-icon />
  <div v-if="analysis?.stats && analysis.communications.total" class="comm-stats">
    <div>
      <h4>频次</h4>
      <p>{{ channels.map((item) => `${item.label} ${analysis!.stats!.byChannel[item.value] ?? 0}`).join(' · ') }}</p>
      <p>通话时长 {{ analysis.stats.callDurationSeconds }} 秒</p>
    </div>
    <div>
      <h4>时段</h4>
      <p>小时：{{ buckets(analysis.stats.byHour, hours) }}</p>
      <p>星期：{{ buckets(analysis.stats.byWeekday, weekdays) }}</p>
    </div>
    <div>
      <h4>主要对端</h4>
      <ul class="analysis-list">
        <li v-for="peer in analysis.stats.topPeers" :key="peer.iri">
          <a :href="path(peer.iri)">{{ peer.name }}</a><span>{{ peer.count }} 次</span>
        </li>
      </ul>
    </div>
  </div>
  <ul v-if="analysis?.communications.items.length" class="analysis-list">
    <li v-for="item in analysis.communications.items" :key="item.id">
      <span>{{ formatTime(item.occurredAt) }}</span>
      <span>{{ channels.find((channel) => channel.value === item.channel)?.label ?? item.channel }}</span>
      <span>{{ directionLabel(item.channel, item.direction) }}</span>
      <a :href="path(item.peerIri)">{{ item.peerName }}</a>
      <span v-if="item.durationSeconds != null">{{ item.durationSeconds }} 秒</span>
      <span v-else-if="item.size != null">{{ item.size }}</span>
      <span v-if="item.layer === 'private'" class="private-mark">私有补充</span>
    </li>
  </ul>
  <a-pagination
    v-if="analysis && analysis.communications.total > analysis.communications.size"
    :current="analysis.communications.page"
    :page-size="analysis.communications.size"
    :total="analysis.communications.total"
    :show-size-changer="false"
    @change="emit('page', $event)"
  />
</template>
<script setup lang="ts">
import { encodeArchiveIri, type PersonAnalysis } from '../../api/archive'
import { appHref } from '../../api/paths'
import { channels, directionLabel } from '../../dossier/communication'
import { formatTime } from '../../dossier/formatTime'

defineProps<{ analysis: PersonAnalysis | null; error: string }>()
const emit = defineEmits<{ page: [page: number] }>()

const hours = Array.from({ length: 24 }, (_, hour) => `${hour}时`)
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

function buckets(values: number[], labels: string[]) {
  return labels.filter((_, index) => values[index]).map((label) => `${label} ${values[labels.indexOf(label)]}`).join(' · ') || '暂无'
}

function path(iri: string) {
  return appHref(`/archives/${encodeArchiveIri(iri)}`)
}
</script>
