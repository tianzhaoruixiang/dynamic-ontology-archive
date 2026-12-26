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
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import { canWriteArchives } from '../auth/access'
import { writableValues } from '../api/writePayload'
import {
  ApiError,
  fetchArchive,
  fetchMe,
  fetchOptions,
  fetchSchema,
  loadSession,
  putPrivate,
  putPublic,
  type ArchiveView,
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

const decodedIri = computed(() => decodeURIComponent(props.iri || String(route.params.iri || '')))

const title = computed(() => {
  const name = archive.value?.publicValues?.['https://schema.org/name']
  return name ? String(name) : '档案详情'
})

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
      canWrite.value = canWriteArchives(await fetchMe())
    } catch {
      canWrite.value = false
    }
  } catch (ex) {
    schema.value = null
    archive.value = null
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

onMounted(load)
watch(() => props.iri, load)
</script>
