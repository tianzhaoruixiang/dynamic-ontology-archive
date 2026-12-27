<template>
  <div>
    <div class="page-hero">
      <div>
        <h1>{{ title }}</h1>
        <p class="page-lead">机构卷宗 · 公开事实与私有补充按层展示</p>
      </div>
      <a-button @click="router.push('/orgs')">返回列表</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive" class="dossier">
        <aside class="dossier-side">
          <AvatarImage :src="avatarSrc" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <h2>{{ title }}</h2>
          <p class="muted">组织机构</p>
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
          <TagPanel :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
        </div>
      </div>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import AvatarImage from '../components/AvatarImage.vue'
import TagPanel from '../components/TagPanel.vue'
import { useArchiveDetail } from '../archive/useArchiveDetail'
import { writableValues } from '../api/writePayload'
import { putPrivate, putPublic } from '../api/archive'

const props = defineProps<{ iri: string }>()
const route = useRoute()
const router = useRouter()
const publicDraft = ref<Record<string, unknown>>({})
const privateDraft = ref<Record<string, unknown>>({})
const savingPublic = ref(false)
const savingPrivate = ref(false)
const editingPublic = ref(false)
const editingPrivate = ref(false)

const decodedIri = computed(() => decodeURIComponent(props.iri || String(route.params.iri || '')))

const { schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load } =
  useArchiveDetail(decodedIri, async () => {
    publicDraft.value = { ...(archive.value?.publicValues || {}) }
    privateDraft.value = { ...(archive.value?.privateValues || {}) }
    editingPublic.value = false
    editingPrivate.value = false
  })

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

const hasPrivateValues = computed(() =>
  Object.values(archive.value?.privateValues || {}).some((value) => value !== undefined && value !== null && value !== '' && !(Array.isArray(value) && value.length === 0))
)

function firstText(value: unknown) {
  if (Array.isArray(value)) {
    const first = value.find((item) => item !== undefined && item !== null && String(item).trim() !== '')
    return first == null ? '' : String(first)
  }
  return value == null ? '' : String(value)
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
</script>
