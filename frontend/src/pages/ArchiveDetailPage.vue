<template>
  <div>
    <div class="page-hero">
      <div>
        <h1>{{ title }}</h1>
        <p class="page-lead">{{ archive?.type === 'Organization' ? '机构卷宗' : '人物卷宗' }} · 公开事实与私有补充按层展示</p>
      </div>
      <a-button @click="goBack">返回列表</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive" class="dossier">
        <aside class="dossier-side">
          <AvatarImage :src="avatarSrc" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <div v-if="archive.type === 'Person'" class="avatar-actions">
            <label v-if="canWrite" class="avatar-upload">
              上传头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" @change="onAvatarSelected($event, 'public')" />
            </label>
            <label class="avatar-upload">
              上传私有头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" @change="onAvatarSelected($event, 'private')" />
            </label>
          </div>
          <h2>{{ title }}</h2>
          <p class="muted">{{ archive.type === 'Organization' ? '组织机构' : '人物主体' }}</p>
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value }}</strong>
            </div>
          </div>
          <a-space wrap>
            <a-tag v-for="tag in archiveTags" :key="`${tag.id}-${tag.layer || 'public'}`">
              {{ tag.name }}<span v-if="tag.auto">（自动）</span>
            </a-tag>
          </a-space>
        </aside>
        <div class="dossier-main">
          <section v-if="schema" class="layer-card">
            <div class="layer-head">
              <h3>公开层</h3>
              <a-space>
                <span class="layer-badge">全员可见</span>
                <a-button v-if="canWrite && !editingPublic" size="small" @click="editingPublic = true">编辑公开层</a-button>
              </a-space>
            </div>
            <SchemaForm
              :schema="schema"
              :values="editingPublic ? publicDraft : (archive.publicValues || {})"
              :readonly="!editingPublic"
              :options="options"
              @update:values="publicDraft = $event"
            />
            <a-space v-if="editingPublic">
              <a-button type="primary" :loading="savingPublic" @click="savePublic">保存公开层</a-button>
              <a-button @click="cancelPublicEdit">取消</a-button>
            </a-space>
          </section>
          <section v-if="schema" class="layer-card private">
            <div class="layer-head">
              <h3>私有补充层</h3>
              <a-space>
                <span class="layer-badge">仅本人可见</span>
                <a-button v-if="!editingPrivate" size="small" @click="editingPrivate = true">编辑私有补充</a-button>
              </a-space>
            </div>
            <SchemaForm
              :schema="schema"
              :values="editingPrivate ? privateDraft : (archive.privateValues || {})"
              :readonly="!editingPrivate"
              :options="options"
              @update:values="privateDraft = $event"
            />
            <a-space v-if="editingPrivate">
              <a-button type="primary" :loading="savingPrivate" @click="savePrivate">保存私有补充</a-button>
              <a-button @click="cancelPrivateEdit">取消</a-button>
            </a-space>
            <p v-if="!editingPrivate && !hasPrivateValues" class="muted">当前没有私有补充。编辑后可写入仅本人可见的属性。</p>
          </section>
          <section v-if="schema && adminEntries.length" class="layer-card">
            <h3>管理员可见的他人私有层</h3>
            <div v-for="entry in adminEntries" :key="entry.userId" class="admin-private">
              <h4>用户 {{ entry.userId }}</h4>
              <SchemaForm :schema="schema" :values="entry.values" :readonly="true" :options="options" />
            </div>
          </section>
          <template v-if="archive.type === 'Person'">
            <a-alert
              v-if="analysisError"
              type="error"
              :message="analysisError"
              show-icon
              style="margin-bottom: 0"
            />
            <section class="layer-card">
              <div class="layer-head">
                <h3>关系人</h3>
                <span class="layer-badge">当前用户可见</span>
              </div>
              <ul v-if="relatedPersons.length" class="analysis-list">
                <li v-for="(person, index) in relatedPersons" :key="`${person.iri}-${person.type}-${index}`">
                  <a :href="archivePath(person.iri)">{{ person.name }}</a>
                  <span>{{ person.typeLabel }}</span>
                  <span v-if="person.directionLabel">{{ person.directionLabel }}</span>
                  <span class="muted">{{ layerLabel(person.layer) }}</span>
                </li>
              </ul>
              <p v-else-if="!analysisError" class="muted">当前没有可见关系人</p>
            </section>
            <section class="layer-card">
              <div class="layer-head">
                <h3>关系图</h3>
                <span class="layer-badge">1 跳</span>
              </div>
              <RelationGraph
                v-if="analysis"
                :nodes="graphNodes"
                :edges="graphEdges"
                @select="openArchive"
              />
            </section>
            <section class="layer-card">
              <div class="layer-head">
                <h3>通联行为</h3>
                <span class="layer-badge">按时间倒序</span>
              </div>
              <a-alert
                v-if="analysis?.statsError"
                type="error"
                :message="analysis.statsError"
                show-icon
                style="margin-bottom: 12px"
              />
              <div v-if="analysis?.stats && !analysis.statsError" class="comm-stats">
                <div>
                  <h4>频次</h4>
                  <p>通话 {{ channelCount('call') }} · 短信 {{ channelCount('sms') }} · 邮件 {{ channelCount('email') }} · 即时通讯 {{ channelCount('im') }}</p>
                  <p>通话时长 {{ analysis.stats.callDurationSeconds }} 秒</p>
                </div>
                <div>
                  <h4>时段</h4>
                  <p>小时：{{ formatBuckets(analysis.stats.byHour, hourLabels) }}</p>
                  <p>星期：{{ formatBuckets(analysis.stats.byWeekday, weekdayLabels) }}</p>
                </div>
                <div>
                  <h4>主要对端</h4>
                  <ul v-if="analysis.stats.topPeers?.length" class="analysis-list">
                    <li v-for="peer in analysis.stats.topPeers" :key="peer.iri">
                      <a :href="archivePath(peer.iri)">{{ peer.name }}</a>
                      <span>{{ peer.count }} 次</span>
                    </li>
                  </ul>
                  <p v-else class="muted">当前没有主要对端</p>
                </div>
              </div>
              <ul v-if="communicationItems.length" class="analysis-list">
                <li v-for="item in communicationItems" :key="item.id">
                  <span>{{ formatTime(item.occurredAt) }}</span>
                  <span>{{ channelLabel(item.channel) }}</span>
                  <span>{{ directionLabel(item.direction) }}</span>
                  <a :href="archivePath(item.peerIri)">{{ item.peerName }}</a>
                  <span>{{ measureLabel(item) }}</span>
                  <span class="muted">{{ layerLabel(item.layer) }}</span>
                </li>
              </ul>
              <p v-else-if="!analysisError" class="muted">当前没有可见通联记录</p>
              <a-pagination
                v-if="communicationTotal > communicationSize"
                :current="communicationPage"
                :page-size="communicationSize"
                :total="communicationTotal"
                :show-size-changer="false"
                style="margin-top: 12px"
                @change="onCommunicationPageChange"
              />
            </section>
          </template>
          <section class="layer-card">
            <div class="layer-head">
              <h3>标签</h3>
              <span class="layer-badge">按授权可见</span>
            </div>
            <a-space wrap style="margin-bottom: 12px">
              <a-tag
                v-for="tag in archiveTags"
                :key="`${tag.id}-${tag.layer || 'public'}-${tag.assignmentOwnerUserId ?? ''}`"
                :closable="true"
                @close="removeTag(tag)"
              >
                {{ tag.name }}<span v-if="tag.auto">（自动）</span>
              </a-tag>
              <span v-if="!archiveTags.length">当前没有可见标签</span>
            </a-space>
            <a-space wrap style="margin-bottom: 12px">
              <a-select
                v-model:value="selectedTagId"
                :options="tagOptions"
                placeholder="选择可见标签"
                style="width: 220px"
                allow-clear
              />
              <a-select v-model:value="tagLayer" :options="layerOptions" style="width: 140px" />
              <a-button type="primary" :loading="tagging" @click="applyTag">打标</a-button>
            </a-space>
            <a-space wrap style="margin-bottom: 12px">
              <a-input v-model:value="newTagName" placeholder="新建标签" style="width: 220px" />
              <a-button :loading="creatingTag" @click="createAndMaybeApply">创建标签</a-button>
            </a-space>
            <div v-for="tag in grantableTags" :key="tag.id" class="tag-grant">
              <span>{{ tag.name }} 授权：</span>
              <a-select v-model:value="grantType[tag.id]" :options="subjectTypeOptions" style="width: 120px" />
              <a-input v-model:value="grantSubjectId[tag.id]" placeholder="对象 ID" style="width: 140px" />
              <a-button size="small" :loading="grantingId === tag.id" @click="grant(tag)">授权</a-button>
            </div>
          </section>
        </div>
      </div>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import AvatarImage from '../components/AvatarImage.vue'
import RelationGraph from '../components/RelationGraph.vue'
import { canGrantTag, canWriteArchives } from '../auth/access'
import { writableValues } from '../api/writePayload'
import {
  ApiError,
  createTag,
  encodeArchiveIri,
  fetchArchive,
  fetchArchiveTags,
  fetchMe,
  fetchOptions,
  fetchPersonAnalysis,
  fetchSchema,
  grantTag,
  listTags,
  loadSession,
  putPrivate,
  putPublic,
  tagArchive,
  untagArchive,
  uploadAvatar,
  type ArchiveTag,
  type ArchiveView,
  type CurrentUser,
  type PersonAnalysis,
  type PersonAnalysisCommunicationItem,
  type SchemaOption,
  type UiSchema
} from '../api/archive'

const props = defineProps<{ iri: string }>()
const route = useRoute()
const router = useRouter()
const schema = ref<UiSchema | null>(null)
const archive = ref<ArchiveView | null>(null)
const options = ref<Record<string, SchemaOption[]>>({})
const publicDraft = ref<Record<string, unknown>>({})
const privateDraft = ref<Record<string, unknown>>({})
const loading = ref(false)
const savingPublic = ref(false)
const savingPrivate = ref(false)
const editingPublic = ref(false)
const editingPrivate = ref(false)
const canWrite = ref(false)
const error = ref('')
const currentUser = ref<CurrentUser | null>(null)
const archiveTags = ref<ArchiveTag[]>([])
const availableTags = ref<ArchiveTag[]>([])
const selectedTagId = ref<string | undefined>(undefined)
const tagLayer = ref<'public' | 'private'>('public')
const tagging = ref(false)
const newTagName = ref('')
const creatingTag = ref(false)
const grantingId = ref('')
const grantType = ref<Record<string, string>>({})
const grantSubjectId = ref<Record<string, string>>({})
const analysis = ref<PersonAnalysis | null>(null)
const analysisError = ref('')
const communicationPage = ref(1)
const communicationSize = 20
const hourLabels = Array.from({ length: 24 }, (_, hour) => `${hour}时`)
const weekdayLabels = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const layerOptions = [
  { value: 'public', label: '公开层' },
  { value: 'private', label: '私有补充层' }
]
const subjectTypeOptions = [
  { value: 'user', label: '用户' },
  { value: 'department', label: '部门' },
  { value: 'role', label: '角色' },
  { value: 'userGroup', label: '用户组' }
]

const decodedIri = computed(() => decodeURIComponent(props.iri || String(route.params.iri || '')))

const IMAGE_IRI = 'https://schema.org/image'

const title = computed(() => {
  const publicName = firstText(archive.value?.publicValues?.['https://schema.org/name'])
  if (publicName) {
    return publicName
  }
  const privateName = firstText(archive.value?.privateValues?.['https://schema.org/name'])
  if (privateName) {
    return privateName
  }
  const adminGroups = archive.value?.adminPrivateByUser || {}
  for (const values of Object.values(adminGroups)) {
    const name = firstText(values?.['https://schema.org/name'])
    if (name) {
      return name
    }
  }
  return '档案详情'
})

const avatarSrc = computed(() => {
  const publicImage = firstText(archive.value?.publicValues?.[IMAGE_IRI])
  if (publicImage) {
    return publicImage
  }
  const privateImage = firstText(archive.value?.privateValues?.[IMAGE_IRI])
  if (privateImage) {
    return privateImage
  }
  const adminGroups = archive.value?.adminPrivateByUser || {}
  for (const values of Object.values(adminGroups)) {
    const image = firstText(values?.[IMAGE_IRI])
    if (image) {
      return image
    }
  }
  return ''
})

const tagOptions = computed(() =>
  availableTags.value.map((tag) => ({ value: tag.id, label: tag.name }))
)

const sideFacts = computed(() => {
  if (!schema.value || !archive.value) {
    return []
  }
  const values = { ...(archive.value.publicValues || {}), ...(archive.value.privateValues || {}) }
  return [...schema.value.properties]
    .filter((prop) => prop.showInDetail && !prop.deprecated && prop.iri !== 'https://schema.org/name' && prop.iri !== IMAGE_IRI)
    .sort((a, b) => a.order - b.order)
    .map((prop) => {
      const raw = values[prop.iri]
      if (raw === undefined || raw === null || raw === '') {
        return null
      }
      const value = Array.isArray(raw) ? raw.map((item) => String(item)).join('、') : String(raw)
      if (!value) {
        return null
      }
      return { label: prop.label, value }
    })
    .filter((item): item is { label: string; value: string } => Boolean(item))
    .slice(0, 4)
})

const grantableTags = computed(() =>
  archiveTags.value.filter((tag) => canGrantTag(currentUser.value, tag))
)

const hasPrivateValues = computed(() =>
  Object.values(archive.value?.privateValues || {}).some((value) => value !== undefined && value !== null && value !== '' && !(Array.isArray(value) && value.length === 0))
)

const adminEntries = computed(() => {
  const map = archive.value?.adminPrivateByUser || {}
  const currentUserId = loadSession()?.userId
  return Object.entries(map)
    .filter(([userId]) => userId !== currentUserId)
    .map(([userId, values]) => ({ userId, values }))
})

const relatedPersons = computed(() => analysis.value?.relatedPersons || [])
const graphNodes = computed(() => analysis.value?.graph?.nodes || [])
const graphEdges = computed(() => analysis.value?.graph?.edges || [])
const communicationItems = computed(() => analysis.value?.communications?.items || [])
const communicationTotal = computed(() => analysis.value?.communications?.total || 0)

function firstText(value: unknown) {
  if (Array.isArray(value)) {
    const first = value.find((item) => item !== undefined && item !== null && String(item).trim() !== '')
    return first == null ? '' : String(first)
  }
  return value == null ? '' : String(value)
}

function goBack() {
  router.push(archive.value?.type === 'Organization' ? '/orgs' : '/persons')
}

function archivePath(iri: string) {
  return `/archives/${encodeArchiveIri(iri)}`
}

function openArchive(iri: string) {
  router.push(archivePath(iri))
}

function layerLabel(layer: string) {
  return layer === 'private' ? '私有补充层' : '公开层'
}

function channelLabel(channel: string) {
  if (channel === 'call') return '通话'
  if (channel === 'sms') return '短信'
  if (channel === 'email') return '邮件'
  if (channel === 'im') return '即时通讯'
  return channel
}

function directionLabel(direction: string) {
  if (direction === 'inbound') return '呼入'
  if (direction === 'outbound') return '呼出'
  return '未知'
}

function channelCount(channel: string) {
  return analysis.value?.stats?.byChannel?.[channel] ?? 0
}

function formatBuckets(values: number[] | undefined, labels: string[]) {
  if (!values || values.length === 0) {
    return '暂无'
  }
  return labels.map((label, index) => `${label} ${values[index] ?? 0}`).join(' · ')
}

function formatTime(value: string) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

function measureLabel(item: PersonAnalysisCommunicationItem) {
  if (item.durationSeconds != null) {
    return `${item.durationSeconds} 秒`
  }
  if (item.size != null) {
    return `${item.size}`
  }
  return ''
}

async function loadAnalysis(page = communicationPage.value) {
  if (archive.value?.type !== 'Person') {
    analysis.value = null
    analysisError.value = ''
    return
  }
  try {
    analysis.value = await fetchPersonAnalysis(decodedIri.value, page, communicationSize)
    analysisError.value = ''
    communicationPage.value = analysis.value.communications?.page || page
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    analysisError.value = ex instanceof Error ? `分析加载失败：${ex.message}` : '分析加载失败'
    communicationPage.value = analysis.value?.communications?.page || 1
  }
}

async function onCommunicationPageChange(page: number) {
  communicationPage.value = page
  await loadAnalysis(page)
}

async function onAvatarSelected(event: Event, layer: 'public' | 'private') {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) {
    return
  }
  error.value = ''
  try {
    await uploadAvatar(decodedIri.value, file, layer)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '头像上传失败'
  }
}

async function load() {
  loading.value = true
  error.value = ''
  schema.value = null
  archive.value = null
  analysis.value = null
  analysisError.value = ''
  communicationPage.value = 1
  try {
    const iri = decodedIri.value
    const guessedType = iri.includes('/id/org/') ? 'Organization' : 'Person'
    schema.value = await fetchSchema(guessedType)
    archive.value = await fetchArchive(iri)
    const type = archive.value.type === 'Organization' ? 'Organization' : 'Person'
    if (type !== guessedType) {
      schema.value = await fetchSchema(type)
    }
    if (archive.value.ontologyVersion && schema.value.version !== archive.value.ontologyVersion) {
      schema.value = await fetchSchema(type)
    }
    options.value = await fetchOptions(type)
    publicDraft.value = { ...(archive.value.publicValues || {}) }
    privateDraft.value = { ...(archive.value.privateValues || {}) }
    editingPublic.value = false
    editingPrivate.value = false
    const unknown = unknownIris(schema.value, archive.value)
    if (unknown.length > 0) {
      schema.value = await fetchSchema(type)
      const stillUnknown = unknownIris(schema.value, archive.value)
      if (stillUnknown.length > 0) {
        console.warn('详情中存在模式尚未包含的属性', stillUnknown)
      }
    }
    try {
      currentUser.value = await fetchMe()
      canWrite.value = canWriteArchives(currentUser.value)
    } catch {
      currentUser.value = null
      canWrite.value = false
    }
    archiveTags.value = await fetchArchiveTags(iri)
    availableTags.value = await listTags()
    if (archive.value.type === 'Person') {
      await loadAnalysis(1)
    }
    for (const tag of archiveTags.value) {
      if (!grantType.value[tag.id]) {
        grantType.value[tag.id] = 'user'
      }
      if (grantSubjectId.value[tag.id] == null) {
        grantSubjectId.value[tag.id] = ''
      }
    }
  } catch (ex) {
    schema.value = null
    archive.value = null
    analysis.value = null
    analysisError.value = ''
    archiveTags.value = []
    availableTags.value = []
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? `加载失败：${ex.message}` : '加载失败'
  } finally {
    loading.value = false
  }
}

function unknownIris(current: UiSchema, view: ArchiveView) {
  const known = new Set(current.properties.map((prop) => prop.iri))
  return [...Object.keys(view.publicValues || {}), ...Object.keys(view.privateValues || {})].filter(
    (iri) => !known.has(iri)
  )
}

function cancelPublicEdit() {
  publicDraft.value = { ...(archive.value?.publicValues || {}) }
  editingPublic.value = false
}

function cancelPrivateEdit() {
  privateDraft.value = { ...(archive.value?.privateValues || {}) }
  editingPrivate.value = false
}

async function savePublic() {
  if (!archive.value || !schema.value) return
  savingPublic.value = true
  error.value = ''
  try {
    await putPublic(archive.value.iri, writableValues(schema.value, publicDraft.value))
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    savingPublic.value = false
  }
}

async function savePrivate() {
  if (!archive.value || !schema.value) return
  savingPrivate.value = true
  error.value = ''
  try {
    await putPrivate(archive.value.iri, writableValues(schema.value, privateDraft.value))
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    savingPrivate.value = false
  }
}

async function removeTag(tag: ArchiveTag) {
  if (!archive.value) return
  error.value = ''
  try {
    const layer = tag.layer === 'private' ? 'private' : 'public'
    await untagArchive(archive.value.iri, tag.id, layer, tag.assignmentOwnerUserId ?? null)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除标签失败'
  }
}

async function applyTag() {
  if (!archive.value || !selectedTagId.value) return
  tagging.value = true
  error.value = ''
  try {
    await tagArchive(archive.value.iri, selectedTagId.value, tagLayer.value)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '打标失败'
  } finally {
    tagging.value = false
  }
}

async function createAndMaybeApply() {
  if (!archive.value || !newTagName.value.trim()) return
  creatingTag.value = true
  error.value = ''
  try {
    const tag = await createTag(newTagName.value.trim())
    newTagName.value = ''
    selectedTagId.value = tag.id
    await tagArchive(archive.value.iri, tag.id, tagLayer.value)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '创建标签失败'
  } finally {
    creatingTag.value = false
  }
}

async function grant(tag: ArchiveTag) {
  grantingId.value = tag.id
  error.value = ''
  try {
    await grantTag(tag.id, grantType.value[tag.id] || 'user', grantSubjectId.value[tag.id] || '')
    grantSubjectId.value[tag.id] = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '授权失败'
  } finally {
    grantingId.value = ''
  }
}

onMounted(load)
watch(() => props.iri, load)
</script>
<style scoped>
.analysis-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}
.analysis-list li {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: baseline;
}
.comm-stats {
  display: grid;
  gap: 12px;
  margin-bottom: 16px;
}
.comm-stats h4 {
  margin: 0 0 6px;
}
</style>

