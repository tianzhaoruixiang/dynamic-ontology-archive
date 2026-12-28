<template>
  <div class="person-list">
    <div class="person-list-hero">
      <a-input v-model:value="q" placeholder="请输入关键词" @pressEnter="searchFromFirstPage" />
      <a-button type="primary" @click="searchFromFirstPage">检索</a-button>
    </div>
    <div class="person-selected">
      <span>筛选标签：</span>
      <button
        v-for="chip in selectedChips"
        :key="chip.id"
        type="button"
        class="person-chip"
        @click="chip.remove"
      >{{ chip.label }}</button>
      <a-button type="link" @click="clearFilters">清空</a-button>
      <a-button type="link" @click="collapsed = !collapsed">{{ collapsed ? '展开' : '收起' }}</a-button>
    </div>
    <div v-show="!collapsed">
      <div v-for="facet in visibleFacetRows" :key="facet.key" class="person-facet">
        <span>{{ facet.label }}</span>
        <button
          v-for="option in facet.options"
          :key="option.value"
          type="button"
          :class="{ active: isFacetSelected(facet.key, option.value) }"
          @click="toggleFacet(facet.key, option.value)"
        >{{ option.label }} ({{ option.count }})</button>
      </div>
      <div v-if="tags.length" class="person-facet">
        <span>人员类别</span>
        <button
          v-for="tag in tags"
          :key="tag.id"
          type="button"
          :class="{ active: selectedTags.includes(tag.id) }"
          @click="toggleTag(tag.id)"
        >{{ tag.name }}</button>
      </div>
    </div>
    <div class="person-result-bar">
      <div>搜索结果 （耗时：{{ elapsedMs }}ms 筛选结果：{{ total }}个）</div>
      <a-space>
        <a-button @click="showGovernance = !showGovernance">治理</a-button>
        <a-button :loading="exporting" @click="exportCurrent">导出</a-button>
        <a-button type="primary" @click="openCreate">新建</a-button>
      </a-space>
    </div>
    <GovernanceNav v-if="showGovernance" />
    <div class="person-tabs">
      <button type="button" :class="{ active: tab === 'identity' }" @click="tab = 'identity'">身份证件</button>
      <button type="button" :class="{ active: tab === 'comms' }" @click="tab = 'comms'">通信码址</button>
      <button type="button" :class="{ active: tab === 'social' }" @click="tab = 'social'">社交码址</button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon />
    <a-spin :spinning="loading">
      <div v-if="rows.length" class="person-result-grid">
        <article
          v-for="record in rows"
          :key="record.iri"
          class="person-result-card person-id-card"
          @click="router.push(`/archives/${encodeArchiveIri(record.iri)}`)"
        >
          <div class="person-id-photo">
            <AvatarImage :src="personCardAvatar(record)" :fallback="personCardTitle(record).slice(0, 1)" :alt="personCardTitle(record)" />
          </div>
          <div class="person-result-body">
            <div class="person-id-name">
              <span>姓名</span>
              <h3>{{ personCardTitle(record) }}</h3>
            </div>
            <div
              v-for="field in personListFields(record, tab, orgNames)"
              :key="field.key"
              class="person-result-field"
              :class="{ 'person-id-number': field.key === 'identifier' }"
            >
              <span>{{ field.label }}</span>
              <strong>{{ field.value }}</strong>
            </div>
          </div>
        </article>
      </div>
      <a-empty v-else-if="loaded && !error" description="当前条件下没有可见人物" />
    </a-spin>
    <a-pagination
      :current="page"
      :page-size="size"
      :total="total"
      :show-size-changer="true"
      :page-size-options="['20', '50', '100']"
      @change="onPageChange"
      @showSizeChange="onPageChange"
    />
    <a-modal v-model:open="creating" title="新建人物" ok-text="创建" cancel-text="取消" :confirm-loading="saving" @ok="create">
      <SchemaForm v-if="schema" :schema="schema" :values="draft" :readonly="false" :options="options" @update:values="draft = $event" />
    </a-modal>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import AvatarImage from '../components/AvatarImage.vue'
import GovernanceNav from '../components/GovernanceNav.vue'
import {
  ApiError,
  createPerson,
  encodeArchiveIri,
  downloadExportFile,
  fetchExportJob,
  fetchOptions,
  fetchSchema,
  listTags,
  searchArchives,
  submitExport,
  type ArchiveListItem,
  type ArchiveTag,
  type SchemaOption,
  type SearchFacet,
  type UiSchema
} from '../api/archive'
import { writableValues } from '../api/writePayload'
import {
  PERSON_FACETS,
  personCardAvatar,
  personCardTitle,
  personListFields,
  visibleFacetOptions,
  type PersonListTab
} from '../archive/personList'

const router = useRouter()
const q = ref('')
const selectedFacets = ref<Record<string, string[]>>({})
const selectedTags = ref<string[]>([])
const collapsed = ref(false)
const tab = ref<PersonListTab>('identity')
const page = ref(1)
const size = ref(20)
const total = ref(0)
const elapsedMs = ref(0)
const rows = ref<ArchiveListItem[]>([])
const facets = ref<SearchFacet[]>([])
const tags = ref<ArchiveTag[]>([])
const orgNames = ref<Record<string, string>>({})
const schema = ref<UiSchema | null>(null)
const options = ref<Record<string, SchemaOption[]>>({})
const draft = ref<Record<string, unknown>>({})
const error = ref('')
const loading = ref(false)
const loaded = ref(false)
const creating = ref(false)
const saving = ref(false)
const exporting = ref(false)
const showGovernance = ref(false)
let searchSeq = 0

const visibleFacetRows = computed(() =>
  PERSON_FACETS
    .map((facet) => ({ ...facet, options: visibleFacetOptions(optionsOf(facet.key)) }))
    .filter((facet) => facet.options.length > 0)
)

const selectedChips = computed(() => {
  const chips: Array<{ id: string; label: string; remove: () => void }> = []
  for (const facet of PERSON_FACETS) {
    for (const value of selectedFacets.value[facet.key] ?? []) {
      const option = visibleFacetOptions(optionsOf(facet.key)).find((item) => item.value === value)
      if (!option && (value === '__unknown__' || value === '未知')) {
        continue
      }
      chips.push({
        id: `${facet.key}:${value}`,
        label: `${facet.label}：${option?.label ?? value}`,
        remove: () => {
          void toggleFacet(facet.key, value)
        }
      })
    }
  }
  for (const tagId of selectedTags.value) {
    const tag = tags.value.find((item) => item.id === tagId)
    chips.push({
      id: `tag:${tagId}`,
      label: tag?.name ?? tagId,
      remove: () => {
        void toggleTag(tagId)
      }
    })
  }
  return chips
})

function optionsOf(key: string) {
  return facets.value.find((facet) => facet.key === key)?.options ?? []
}

function isFacetSelected(key: string, value: string) {
  return (selectedFacets.value[key] ?? []).includes(value)
}

function activeFacetFilters() {
  const filters: Record<string, string[]> = {}
  for (const [key, values] of Object.entries(selectedFacets.value)) {
    if (values.length) {
      filters[key] = values
    }
  }
  return filters
}

async function redirectIfUnauthorized(ex: unknown) {
  if (ex instanceof ApiError && ex.status === 401) {
    await router.replace('/login')
    return true
  }
  return false
}

async function runSearch() {
  const seq = ++searchSeq
  loading.value = true
  error.value = ''
  try {
    const result = await searchArchives({
      type: 'Person',
      q: q.value || undefined,
      tag: selectedTags.value,
      facetFilters: activeFacetFilters(),
      page: page.value,
      size: size.value
    })
    if (seq !== searchSeq) {
      return
    }
    rows.value = result.items
    total.value = result.total
    page.value = result.page
    size.value = result.size
    facets.value = result.facets ?? []
    elapsedMs.value = result.elapsedMs ?? 0
    loaded.value = true
  } catch (ex) {
    if (seq !== searchSeq) {
      return
    }
    if (await redirectIfUnauthorized(ex)) {
      return
    }
    error.value = ex instanceof Error ? ex.message : '检索失败'
    if (!loaded.value) {
      rows.value = []
      facets.value = []
    }
  } finally {
    if (seq === searchSeq) {
      loading.value = false
    }
  }
}

async function searchFromFirstPage() {
  page.value = 1
  await runSearch()
}

async function toggleFacet(key: string, value: string) {
  const current = selectedFacets.value[key] ?? []
  selectedFacets.value = {
    ...selectedFacets.value,
    [key]: current.includes(value) ? current.filter((item) => item !== value) : [...current, value]
  }
  page.value = 1
  await runSearch()
}

async function toggleTag(id: string) {
  selectedTags.value = selectedTags.value.includes(id)
    ? selectedTags.value.filter((item) => item !== id)
    : [...selectedTags.value, id]
  page.value = 1
  await runSearch()
}

async function clearFilters() {
  selectedFacets.value = {}
  selectedTags.value = []
  page.value = 1
  await runSearch()
}

async function onPageChange(nextPage: number, nextSize: number) {
  page.value = nextPage
  size.value = Math.min(nextSize || 20, 100)
  await runSearch()
}

async function loadOrgNames() {
  const optionMap = await fetchOptions('Person')
  const names: Record<string, string> = {}
  for (const key of ['https://schema.org/worksFor', 'https://schema.org/affiliation']) {
    for (const option of optionMap[key] ?? []) {
      const value = String(option.value ?? '').trim()
      const label = String(option.label ?? '').trim()
      if (value && label && label !== value && !/^https?:\/\//i.test(label)) {
        names[value] = label
      }
    }
  }
  orgNames.value = names
}

async function load() {
  let loadError = ''
  try {
    tags.value = await listTags()
    await loadOrgNames()
  } catch (ex) {
    if (await redirectIfUnauthorized(ex)) {
      return
    }
    loadError = ex instanceof Error ? ex.message : '加载失败'
  }
  await runSearch()
  if (loadError && !error.value) {
    error.value = loadError
  }
}

async function openCreate() {
  error.value = ''
  try {
    schema.value = await fetchSchema('Person')
    options.value = await fetchOptions('Person')
    draft.value = {}
    creating.value = true
  } catch (ex) {
    if (await redirectIfUnauthorized(ex)) {
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载人物模式失败'
  }
}

async function create() {
  saving.value = true
  error.value = ''
  try {
    const payload = schema.value ? writableValues(schema.value, draft.value) : draft.value
    const created = await createPerson(payload)
    creating.value = false
    draft.value = {}
    await router.push(`/archives/${encodeArchiveIri(created.iri)}`)
  } catch (ex) {
    if (await redirectIfUnauthorized(ex)) {
      return
    }
    error.value = ex instanceof Error ? ex.message : '创建失败'
  } finally {
    saving.value = false
  }
}

async function exportCurrent() {
  exporting.value = true
  error.value = ''
  try {
    const job = await submitExport({
      type: 'Person',
      q: q.value || undefined,
      tag: selectedTags.value,
      facetFilters: activeFacetFilters()
    })
    let current = job
    for (let i = 0; i < 40 && current.status !== 'completed' && current.status !== 'failed'; i++) {
      await new Promise((resolve) => setTimeout(resolve, 150))
      current = await fetchExportJob(job.jobId)
    }
    if (current.status !== 'completed') {
      throw new Error(current.error || '导出失败')
    }
    const blob = await downloadExportFile(job.jobId)
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'persons.csv'
    link.click()
    URL.revokeObjectURL(url)
  } catch (ex) {
    if (await redirectIfUnauthorized(ex)) {
      return
    }
    error.value = ex instanceof Error ? ex.message : '导出失败'
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  void load()
})
</script>
