import { computed, onMounted, ref, type Ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ApiError, fetchArchive, fetchArchiveTags, fetchMe, fetchOptions, fetchSchema, listTags, loadSession,
  type ArchiveTag, type ArchiveView, type CurrentUser, type SchemaOption, type UiSchema
} from '../api/archive'
import { canWriteArchives } from '../auth/access'

export function useArchiveDetail(iri: Ref<string>, afterLoad?: () => Promise<void>) {
  const router = useRouter()
  const schema = ref<UiSchema | null>(null)
  const archive = ref<ArchiveView | null>(null)
  const options = ref<Record<string, SchemaOption[]>>({})
  const currentUser = ref<CurrentUser | null>(null)
  const archiveTags = ref<ArchiveTag[]>([])
  const availableTags = ref<ArchiveTag[]>([])
  const loading = ref(false)
  const error = ref('')
  const canWrite = computed(() => canWriteArchives(currentUser.value))
  const adminEntries = computed(() =>
    Object.entries(archive.value?.adminPrivateByUser || {})
      .filter(([userId]) => userId !== loadSession()?.userId)
      .map(([userId, values]) => ({ userId, values }))
  )

  async function load() {
    loading.value = true
    error.value = ''
    try {
      const type = iri.value.includes('/id/org/') ? 'Organization' : 'Person'
      let nextSchema = await fetchSchema(type)
      const nextArchive = await fetchArchive(iri.value)
      const known = new Set(nextSchema.properties.map((item) => item.iri))
      const used = [...Object.keys(nextArchive.publicValues || {}), ...Object.keys(nextArchive.privateValues || {})]
      const outdated = nextArchive.ontologyVersion && nextArchive.ontologyVersion !== nextSchema.version
      if (outdated || used.some((item) => !known.has(item))) {
        nextSchema = await fetchSchema(type)
      }
      options.value = await fetchOptions(type)
      currentUser.value = await fetchMe().catch(() => null)
      archiveTags.value = await fetchArchiveTags(iri.value)
      availableTags.value = await listTags()
      schema.value = nextSchema
      archive.value = nextArchive
      await afterLoad?.()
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

  // 切换档案时由分发页的 key 重建组件，这里不用监听 iri
  onMounted(load)

  return {
    schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load
  }
}
