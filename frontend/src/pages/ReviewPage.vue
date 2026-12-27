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
    <p>未达到自动入库条件的抽取结果在此确认。通过后写入对应层，驳回需填写原因。审核辅助只给出建议，不会代替人工审核。</p>
    <a-table :columns="columns" :data-source="reviews" :loading="loading" :pagination="false" row-key="id" size="small">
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
              <a-input v-model:value="rejectReason[record.id]" placeholder="驳回原因" style="width: 160px" />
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
    <a-space v-if="canRun" style="margin-bottom: 12px">
      <a-button :loading="runningTagging" @click="runTagging">立即打标</a-button>
    </a-space>
    <a-table :columns="tagColumns" :data-source="tagReviews" :loading="loading" :pagination="false" row-key="id" size="small">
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
import { onMounted, reactive, ref } from 'vue'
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
const error = ref('')
const success = ref('')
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

function formatCandidate(record: ExtractReview) {
  return JSON.stringify(record.candidate ?? {}, null, 2)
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
  if (!reason) {
    error.value = '驳回必须填写原因'
    return
  }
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
</style>
