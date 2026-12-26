<template>
  <div class="page-card">
    <div class="page-toolbar">
      <h2>{{ title }}</h2>
      <a-button @click="goBack">返回列表</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <p v-if="archive"><strong>IRI：</strong>{{ archive.iri }}</p>
      <section v-if="schema && archive">
        <h3>公开层</h3>
        <SchemaForm
          :schema="schema"
          :values="canWrite ? publicDraft : (archive.publicValues || {})"
          :readonly="!canWrite"
          :options="options"
          @update:values="publicDraft = $event"
        />
        <a-button v-if="canWrite" type="primary" :loading="savingPublic" @click="savePublic">保存公开层</a-button>
      </section>
      <section v-if="schema && archive">
        <h3>私有补充层</h3>
        <SchemaForm
          :schema="schema"
          :values="privateDraft"
          :readonly="false"
          :options="options"
          @update:values="privateDraft = $event"
        />
        <a-button type="primary" :loading="savingPrivate" @click="savePrivate">保存私有补充</a-button>
      </section>
      <section v-if="schema && archive && adminEntries.length">
        <h3>管理员可见的他人私有层</h3>
        <div v-for="entry in adminEntries" :key="entry.userId" class="admin-private">
          <h4>用户 {{ entry.userId }}</h4>
          <SchemaForm :schema="schema" :values="entry.values" :readonly="true" :options="options" />
        </div>
      </section>
      <section v-if="archive">
        <h3>标签</h3>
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
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import { canGrantTag, canWriteArchives } from '../auth/access'
import { writableValues } from '../api/writePayload'
import {
  ApiError,
  createTag,
  fetchArchive,
  fetchArchiveTags,
  fetchMe,
  fetchOptions,
  fetchSchema,
  grantTag,
  listTags,
  loadSession,
  putPrivate,
  putPublic,
  tagArchive,
  untagArchive,
  type ArchiveTag,
  type ArchiveView,
  type CurrentUser,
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

const title = computed(() => {
  const name = archive.value?.publicValues?.['https://schema.org/name']
  return name ? String(name) : '档案详情'
})

const tagOptions = computed(() =>
  availableTags.value.map((tag) => ({ value: tag.id, label: tag.name }))
)

const grantableTags = computed(() =>
  archiveTags.value.filter((tag) => canGrantTag(currentUser.value, tag))
)

const adminEntries = computed(() => {
  const map = archive.value?.adminPrivateByUser || {}
  const currentUserId = loadSession()?.userId
  return Object.entries(map)
    .filter(([userId]) => userId !== currentUserId)
    .map(([userId, values]) => ({ userId, values }))
})

function goBack() {
  router.push(archive.value?.type === 'Organization' ? '/orgs' : '/persons')
}

async function load() {
  loading.value = true
  error.value = ''
  schema.value = null
  archive.value = null
  try {
    const iri = decodedIri.value
    const guessedType = iri.includes('/id/org/') ? 'Organization' : 'Person'
    schema.value = await fetchSchema(guessedType)
    archive.value = await fetchArchive(iri)
    const type = archive.value.type === 'Organization' ? 'Organization' : 'Person'
    if (type !== guessedType) {
      schema.value = await fetchSchema(type)
    }
    options.value = await fetchOptions(type)
    publicDraft.value = { ...(archive.value.publicValues || {}) }
    privateDraft.value = { ...(archive.value.privateValues || {}) }
    const unknown = unknownIris(schema.value, archive.value)
    if (unknown.length > 0) {
      schema.value = await fetchSchema(type)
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
