<template>
  <div class="page-card">
    <GovernanceNav show-back />
    <div class="page-hero">
      <div>
        <h1>审核中心</h1>
        <p class="page-lead">抽取与打标的低置信结果在此确认。审核辅助只给出建议，不会代替人工决定。</p>
      </div>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <template v-if="canExtract">
    <section class="home-panel" style="margin-bottom: 16px">
    <h2>抽取审核</h2>
    <p>未达到自动入库条件的抽取结果在此确认。通过后写入对应层，驳回原因可以不填。审核辅助只给出建议，不会代替人工审核。</p>
    <div class="review-batch">
      <a-button :disabled="!selectedExtractIds.length" :loading="batching" @click="approveSelectedExtract">通过所选</a-button>
      <a-input v-model:value="extractRejectReason" placeholder="批量驳回原因（可选）" style="width: 200px" />
      <a-button danger :disabled="!selectedExtractIds.length" :loading="batching" @click="rejectSelectedExtract">驳回所选</a-button>
      <a-button type="primary" :disabled="!approvableExtract.length" :loading="batching" @click="approveAllExtract">一键通过全部</a-button>
    </div>
    <a-table
      :columns="columns"
      :data-source="reviews"
      :loading="loading"
      :pagination="false"
      :row-selection="extractRowSelection"
      row-key="id"
      size="small"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'type'">
          {{ reviewTypeLabel(record.type) }}
        </template>
        <template v-else-if="column.key === 'candidate'">
          <pre class="review-json">{{ formatCandidate(record) }}</pre>
        </template>
        <template v-else-if="column.key === 'assist'">
          <div v-if="assistById[record.id]" class="assist-box">
            {{ assistById[record.id].decision }}：{{ assistById[record.id].reason }}
          </div>
          <a-button size="small" :loading="assistingId === record.id" @click="assist(record.id, 'extract')">审核辅助</a-button>
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-space direction="vertical" size="small">
            <a-space v-if="record.type === 'PersonRelation'">
              <a-input
                v-model:value="confirmedIris[record.id].fromIri"
                data-iri-field="fromIri"
                placeholder="起点人物 IRI"
                style="width: 220px"
              />
              <a-input
                v-model:value="confirmedIris[record.id].toIri"
                data-iri-field="toIri"
                placeholder="终点人物 IRI"
                style="width: 220px"
              />
            </a-space>
            <a-space v-else-if="record.type === 'Communication'">
              <a-input
                v-model:value="confirmedIris[record.id].subjectIri"
                data-iri-field="subjectIri"
                placeholder="主体人物 IRI"
                style="width: 220px"
              />
              <a-input
                v-model:value="confirmedIris[record.id].peerIri"
                data-iri-field="peerIri"
                placeholder="对端人物 IRI"
                style="width: 220px"
              />
            </a-space>
            <a-space>
              <a-button size="small" type="primary" :loading="actingId === record.id" @click="approve(record)">通过</a-button>
              <a-input v-model:value="rejectReason[record.id]" placeholder="驳回原因（可选）" style="width: 160px" />
              <a-button size="small" danger :loading="actingId === record.id" @click="reject(record.id)">驳回</a-button>
            </a-space>
          </a-space>
        </template>
      </template>
    </a-table>
    </section>
    <section class="home-panel" style="margin-bottom: 16px">
    <h2>待发布事实</h2>
    <p>清单外属性的达标值在本体发布前只在审核和本体管理中可见。发布后会自动转成正式档案字段。</p>
    <a-table :columns="pendingColumns" :data-source="pendingFacts" :loading="loading" :pagination="false" row-key="id" size="small" />
    </section>
    </template>

    <template v-if="canTags">
    <section class="home-panel">
    <h2>打标审核</h2>
    <p>未达到自动打标阈值的结果在此确认。审核辅助同样只返回建议。</p>
    <div class="review-batch">
      <a-button v-if="canRun" :loading="runningTagging" @click="runTagging">立即打标</a-button>
      <a-button :disabled="!selectedTagIds.length" :loading="batching" @click="approveSelectedTags">通过所选</a-button>
      <a-button danger :disabled="!selectedTagIds.length" :loading="batching" @click="rejectSelectedTags">驳回所选</a-button>
      <a-button type="primary" :disabled="!tagReviews.length" :loading="batching" @click="approveAllTags">一键通过全部</a-button>
    </div>
    <a-table
      :columns="tagColumns"
      :data-source="tagReviews"
      :loading="loading"
      :pagination="false"
      :row-selection="tagRowSelection"
      row-key="id"
      size="small"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'assist'">
          <div v-if="assistById[record.id]" class="assist-box">
            {{ assistById[record.id].decision }}：{{ assistById[record.id].reason }}
          </div>
          <a-button size="small" :loading="assistingId === record.id" @click="assist(record.id, 'tag')">审核辅助</a-button>
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-space>
            <a-button size="small" type="primary" :loading="actingId === record.id" @click="approveTag(record.id)">通过</a-button>
            <a-button size="small" danger :loading="actingId === record.id" @click="rejectTag(record.id)">驳回</a-button>
          </a-space>
        </template>
      </template>
    </a-table>
    </section>
    </template>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import GovernanceNav from '../components/GovernanceNav.vue'
import {
  ApiError,
  approveExtractReview,
  approveTagReview,
  listExtractReviews,
  listPendingFacts,
  listTagReviews,
  rejectExtractReview,
  rejectTagReview,
  fetchMe,
  requestReviewAssist,
  runTaggingNow,
  type ExtractReview,
  type PendingFact,
  type ReviewAssistSuggestion,
  type TagReview
} from '../api/archive'
import { canReviewExtract, canReviewTags, canRunAgents } from '../auth/access'

const router = useRouter()
const reviews = ref<ExtractReview[]>([])
const pendingFacts = ref<PendingFact[]>([])
const tagReviews = ref<TagReview[]>([])
const canExtract = ref(false)
const canTags = ref(false)
const canRun = ref(false)
const loading = ref(false)
const actingId = ref('')
const assistingId = ref('')
const runningTagging = ref(false)
const batching = ref(false)
const error = ref('')
const success = ref('')
const extractRejectReason = ref('')
const selectedExtractIds = ref<string[]>([])
const selectedTagIds = ref<string[]>([])
const rejectReason = reactive<Record<string, string>>({})
const confirmedIris = reactive<Record<string, Record<string, string>>>({})
const assistById = reactive<Record<string, ReviewAssistSuggestion>>({})

const columns = [
  { title: '类型', dataIndex: 'type', key: 'type' },
  { title: '层', dataIndex: 'layer', key: 'layer' },
  { title: '原因', dataIndex: 'reason', key: 'reason' },
  { title: '候选', key: 'candidate' },
  { title: '辅助建议', key: 'assist' },
  { title: '操作', key: 'actions' }
]

const pendingColumns = [
  { title: '主体', dataIndex: 'subjectIri', key: 'subjectIri' },
  { title: '属性', dataIndex: 'propertyIri', key: 'propertyIri' },
  { title: '值', dataIndex: 'value', key: 'value' },
  { title: '层', dataIndex: 'layer', key: 'layer' },
  { title: '置信度', dataIndex: 'confidence', key: 'confidence' }
]

const tagColumns = [
  { title: '档案', dataIndex: 'archiveIri', key: 'archiveIri' },
  { title: '标签', dataIndex: 'tagName', key: 'tagName' },
  { title: '层', dataIndex: 'layer', key: 'layer' },
  { title: '置信度', dataIndex: 'confidence', key: 'confidence' },
  { title: '辅助建议', key: 'assist' },
  { title: '操作', key: 'actions' }
]

const extractRowSelection = computed(() => ({
  selectedRowKeys: selectedExtractIds.value,
  onChange: (keys: (string | number)[]) => {
    selectedExtractIds.value = keys.map(String)
  }
}))

const tagRowSelection = computed(() => ({
  selectedRowKeys: selectedTagIds.value,
  onChange: (keys: (string | number)[]) => {
    selectedTagIds.value = keys.map(String)
  }
}))

const approvableExtract = computed(() => orderedExtract(reviews.value.filter((item) => !isManualEntry(item))))

function formatCandidate(record: ExtractReview) {
  return JSON.stringify(record.candidate ?? {}, null, 2)
}

function isManualEntry(record: ExtractReview) {
  return record.candidate?.manualEntry === true
}

function extractPriority(record: ExtractReview) {
  if (record.type === 'PersonRelation') {
    return 1
  }
  if (record.type === 'Communication') {
    return 2
  }
  return 0
}

function orderedExtract(items: ExtractReview[]) {
  return [...items].sort((left, right) => extractPriority(left) - extractPriority(right))
}

function reviewTypeLabel(type: string) {
  if (type === 'PersonRelation') {
    return '人物关系'
  }
  if (type === 'Communication') {
    return '通联事件'
  }
  return type
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const me = await fetchMe()
    canExtract.value = canReviewExtract(me)
    canTags.value = canReviewTags(me)
    canRun.value = canRunAgents(me)
    const nextReviews = canExtract.value ? await listExtractReviews() : []
    seedConfirmedIris(nextReviews)
    reviews.value = nextReviews
    const facts = canExtract.value ? await listPendingFacts() : []
    pendingFacts.value = Array.isArray(facts) ? facts : []
    tagReviews.value = canTags.value ? await listTagReviews() : []
  } catch (ex) {
    handleError(ex)
  } finally {
    loading.value = false
  }
}

async function assist(id: string, kind: 'extract' | 'tag') {
  assistingId.value = id
  error.value = ''
  try {
    const result = await requestReviewAssist(id, kind)
    assistById[id] = result.suggestion
  } catch (ex) {
    handleError(ex)
  } finally {
    assistingId.value = ''
  }
}

function seedConfirmedIris(items: ExtractReview[]) {
  for (const item of items) {
    const candidate = item.candidate ?? {}
    confirmedIris[item.id] = {
      fromIri: textValue(candidate.fromIri),
      toIri: textValue(candidate.toIri),
      subjectIri: textValue(candidate.subjectIri),
      peerIri: textValue(candidate.peerIri)
    }
  }
}

function textValue(value: unknown) {
  if (value == null) {
    return ''
  }
  const text = String(value).trim()
  return text === 'null' ? '' : text
}

function confirmedBody(record: ExtractReview): Record<string, string> | undefined {
  const values = confirmedIris[record.id] ?? {}
  if (record.type === 'PersonRelation') {
    return { fromIri: values.fromIri || '', toIri: values.toIri || '' }
  }
  if (record.type === 'Communication') {
    return { subjectIri: values.subjectIri || '', peerIri: values.peerIri || '' }
  }
  return undefined
}

function approveSelectedExtract() {
  const selected = new Set(selectedExtractIds.value)
  return approveExtractMany(approvableExtract.value.filter((item) => selected.has(item.id)))
}

function approveAllExtract() {
  return approveExtractMany(approvableExtract.value)
}

async function approveExtractMany(items: ExtractReview[]) {
  if (!items.length) {
    error.value = '没有可批量通过的抽取审核'
    return
  }
  batching.value = true
  error.value = ''
  success.value = ''
  const failures: string[] = []
  let passed = 0
  try {
    for (const record of items) {
      try {
        await approveExtractReview(record.id, confirmedBody(record))
        passed += 1
      } catch (ex) {
        failures.push(ex instanceof Error ? ex.message : '通过失败')
      }
    }
    const skipped = reviews.value.filter((item) => isManualEntry(item)).length
    success.value = skipped > 0
      ? `已通过 ${passed} 项，跳过需手工录入 ${skipped} 项`
      : `已通过 ${passed} 项`
    if (failures.length) {
      error.value = `未通过 ${failures.length} 项：${failures.slice(0, 3).join('；')}`
    }
    selectedExtractIds.value = []
    await load()
  } finally {
    batching.value = false
  }
}

async function rejectSelectedExtract() {
  const reason = extractRejectReason.value.trim()
  const selected = reviews.value.filter((item) => selectedExtractIds.value.includes(item.id))
  if (!selected.length) {
    error.value = '请先选择要驳回的抽取审核'
    return
  }
  batching.value = true
  error.value = ''
  success.value = ''
  const failures: string[] = []
  let rejected = 0
  try {
    for (const record of selected) {
      try {
        await rejectExtractReview(record.id, reason)
        rejected += 1
      } catch (ex) {
        failures.push(ex instanceof Error ? ex.message : '驳回失败')
      }
    }
    success.value = `已驳回 ${rejected} 项`
    if (failures.length) {
      error.value = `未驳回 ${failures.length} 项：${failures.slice(0, 3).join('；')}`
    }
    extractRejectReason.value = ''
    selectedExtractIds.value = []
    await load()
  } finally {
    batching.value = false
  }
}

async function approve(record: ExtractReview) {
  actingId.value = record.id
  error.value = ''
  success.value = ''
  try {
    await approveExtractReview(record.id, confirmedBody(record))
    success.value = '已通过并写入档案'
    await load()
  } catch (ex) {
    handleError(ex)
  } finally {
    actingId.value = ''
  }
}

async function reject(id: string) {
  const reason = (rejectReason[id] || '').trim()
  actingId.value = id
  error.value = ''
  success.value = ''
  try {
    await rejectExtractReview(id, reason)
    success.value = '已驳回'
    await load()
  } catch (ex) {
    handleError(ex)
  } finally {
    actingId.value = ''
  }
}

function approveSelectedTags() {
  return approveTagMany(tagReviews.value.filter((item) => selectedTagIds.value.includes(item.id)))
}

function approveAllTags() {
  return approveTagMany(tagReviews.value)
}

async function approveTagMany(items: TagReview[]) {
  if (!items.length) {
    error.value = '没有可批量通过的打标审核'
    return
  }
  batching.value = true
  error.value = ''
  success.value = ''
  const failures: string[] = []
  let passed = 0
  try {
    for (const record of items) {
      try {
        await approveTagReview(record.id)
        passed += 1
      } catch (ex) {
        failures.push(ex instanceof Error ? ex.message : '通过失败')
      }
    }
    success.value = `已通过打标 ${passed} 项`
    if (failures.length) {
      error.value = `未通过 ${failures.length} 项：${failures.slice(0, 3).join('；')}`
    }
    selectedTagIds.value = []
    await load()
  } finally {
    batching.value = false
  }
}

async function rejectSelectedTags() {
  const selected = tagReviews.value.filter((item) => selectedTagIds.value.includes(item.id))
  if (!selected.length) {
    error.value = '请先选择要驳回的打标审核'
    return
  }
  batching.value = true
  error.value = ''
  success.value = ''
  const failures: string[] = []
  let rejected = 0
  try {
    for (const record of selected) {
      try {
        await rejectTagReview(record.id)
        rejected += 1
      } catch (ex) {
        failures.push(ex instanceof Error ? ex.message : '驳回失败')
      }
    }
    success.value = `已驳回打标 ${rejected} 项`
    if (failures.length) {
      error.value = `未驳回 ${failures.length} 项：${failures.slice(0, 3).join('；')}`
    }
    selectedTagIds.value = []
    await load()
  } finally {
    batching.value = false
  }
}

async function approveTag(id: string) {
  actingId.value = id
  error.value = ''
  success.value = ''
  try {
    await approveTagReview(id)
    success.value = '已通过并写入标签'
    await load()
  } catch (ex) {
    handleError(ex)
  } finally {
    actingId.value = ''
  }
}

async function rejectTag(id: string) {
  actingId.value = id
  error.value = ''
  success.value = ''
  try {
    await rejectTagReview(id)
    success.value = '已驳回打标'
    await load()
  } catch (ex) {
    handleError(ex)
  } finally {
    actingId.value = ''
  }
}

async function runTagging() {
  runningTagging.value = true
  error.value = ''
  success.value = ''
  try {
    const run = await runTaggingNow()
    success.value = `打标完成：处理 ${run.processed}，自动生效 ${run.autoApplied}`
    await load()
  } catch (ex) {
    handleError(ex)
  } finally {
    runningTagging.value = false
  }
}

function handleError(ex: unknown) {
  if (ex instanceof ApiError && ex.status === 401) {
    router.push('/login')
    return
  }
  error.value = ex instanceof Error ? ex.message : '审核失败'
}

onMounted(load)
</script>
<style scoped>
.review-json {
  margin: 0;
  max-width: 360px;
  white-space: pre-wrap;
  font-size: 12px;
}
.assist-box {
  margin-bottom: 8px;
  font-size: 12px;
}
.review-batch {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin-bottom: 12px;
}
</style>
