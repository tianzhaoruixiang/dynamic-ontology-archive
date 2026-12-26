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
        <SchemaForm :schema="schema" :values="archive.publicValues || {}" :readonly="true" />
      </section>
      <section v-if="schema && archive">
        <h3>私有补充层</h3>
        <SchemaForm
          :schema="schema"
          :values="privateDraft"
          :readonly="false"
          @update:values="privateDraft = $event"
        />
        <a-button type="primary" :loading="saving" @click="savePrivate">保存私有补充</a-button>
      </section>
      <section v-if="schema && archive && adminEntries.length">
        <h3>管理员可见的他人私有层</h3>
        <div v-for="entry in adminEntries" :key="entry.userId" class="admin-private">
          <h4>用户 {{ entry.userId }}</h4>
          <SchemaForm :schema="schema" :values="entry.values" :readonly="true" />
        </div>
      </section>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import {
  ApiError,
  fetchArchive,
  fetchSchema,
  loadSession,
  putPrivate,
  type ArchiveView,
  type UiSchema
} from '../api/archive'

const props = defineProps<{ iri: string }>()
const route = useRoute()
const router = useRouter()
const schema = ref<UiSchema | null>(null)
const archive = ref<ArchiveView | null>(null)
const privateDraft = ref<Record<string, unknown>>({})
const loading = ref(false)
const saving = ref(false)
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
  try {
    const iri = decodedIri.value
    const guessedType = iri.includes('/id/org/') ? 'Organization' : 'Person'
    schema.value = await fetchSchema(guessedType)
    archive.value = await fetchArchive(iri)
    if (archive.value.type === 'Organization' && guessedType !== 'Organization') {
      schema.value = await fetchSchema('Organization')
    } else if (archive.value.type === 'Person' && guessedType !== 'Person') {
      schema.value = await fetchSchema('Person')
    }
    privateDraft.value = { ...(archive.value.privateValues || {}) }
    const unknown = unknownIris(schema.value, archive.value)
    if (unknown.length > 0) {
      schema.value = await fetchSchema(archive.value.type === 'Organization' ? 'Organization' : 'Person')
    }
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载失败'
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

async function savePrivate() {
  if (!archive.value) return
  saving.value = true
  error.value = ''
  try {
    await putPrivate(archive.value.iri, privateDraft.value)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    saving.value = false
  }
}

onMounted(load)
watch(() => props.iri, load)
</script>
