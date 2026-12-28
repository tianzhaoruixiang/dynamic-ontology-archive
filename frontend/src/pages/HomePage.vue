<template>
  <div>
    <div class="page-hero">
      <div>
        <h1>档案总览</h1>
        <p class="page-lead">从人物、机构和标签进入日常监测。列表只展示当前身份可见的公开档案与本人私有内容。</p>
      </div>
      <a-space>
        <a-button @click="$router.push('/import')">导入材料</a-button>
        <a-button type="primary" @click="$router.push('/search')">综合检索</a-button>
      </a-space>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <div class="home-search">
      <a-input-search
        v-model:value="keyword"
        size="large"
        placeholder="检索人物姓名、机构名称或可检索属性"
        enter-button="检索"
        @search="goSearch"
      />
    </div>
    <div class="stat-grid">
      <div class="stat-card"><strong>{{ personTotal }}</strong><span>可见人物</span></div>
      <div class="stat-card"><strong>{{ orgTotal }}</strong><span>可见机构</span></div>
      <div class="stat-card"><strong>{{ tagTotal }}</strong><span>可见标签</span></div>
      <div class="stat-card"><strong>{{ currentUser?.trueName || '—' }}</strong><span>当前身份</span></div>
    </div>
    <div class="home-grid" style="grid-template-columns: 1.4fr 0.8fr">
      <section class="home-panel">
        <div class="page-toolbar">
          <h2>最近人物</h2>
          <router-link to="/persons">全部人物</router-link>
        </div>
        <div class="archive-grid">
          <article v-for="item in persons" :key="item.iri" class="archive-card" @click="open(item.iri)">
            <div class="archive-card-top">
              <AvatarImage :src="avatarSrc(item)" :fallback="initial(item)" :alt="displayName(item)" />
              <div>
                <h3>{{ displayName(item) }}</h3>
                <div class="muted">人物档案</div>
              </div>
            </div>
            <div class="archive-meta">
              <div v-for="field in previewFields(item)" :key="field.key" class="archive-meta-row">
                <span class="archive-meta-label">{{ field.label }}</span>
                <span>{{ field.value }}</span>
              </div>
            </div>
          </article>
        </div>
      </section>
      <div class="home-side">
        <section class="home-panel">
          <div class="page-toolbar">
            <h2>最近机构</h2>
            <router-link to="/orgs">全部机构</router-link>
          </div>
          <div class="org-list">
            <button v-for="item in orgs" :key="item.iri" class="org-row" type="button" @click="open(item.iri)">
              <span class="archive-avatar small">{{ initial(item) }}</span>
              <span>{{ displayName(item) }}</span>
            </button>
            <span v-if="!orgs.length" class="muted">当前没有可见机构</span>
          </div>
        </section>
        <section class="home-panel">
          <div class="page-toolbar">
            <h2>可见标签</h2>
            <router-link to="/tags">管理标签</router-link>
          </div>
          <a-space wrap>
            <a-tag v-for="tag in tags" :key="tag.id">{{ tag.name }}</a-tag>
            <span v-if="!tags.length" class="muted">当前没有可见标签</span>
          </a-space>
        </section>
      </div>
    </div>
  </div>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import AvatarImage from '../components/AvatarImage.vue'
import {
  ApiError,
  fetchMe,
  listTags,
  searchArchives,
  fetchOptions,
  fetchSchema,
  type ArchiveListItem,
  type ArchiveTag,
  type CurrentUser,
  type SchemaOption,
  type UiSchema
} from '../api/archive'
import { personCardFields } from '../archive/cardFields'

const router = useRouter()
const error = ref('')
const personTotal = ref(0)
const orgTotal = ref(0)
const tagTotal = ref(0)
const persons = ref<ArchiveListItem[]>([])
const orgs = ref<ArchiveListItem[]>([])
const tags = ref<ArchiveTag[]>([])
const currentUser = ref<CurrentUser | null>(null)
const keyword = ref('')
const schema = ref<UiSchema | null>(null)
const options = ref<Record<string, SchemaOption[]>>({})

function displayName(item: ArchiveListItem) {
  const name = item.publicValues?.['https://schema.org/name']
  if (Array.isArray(name) && name.length) {
    return String(name[0])
  }
  return String(name || item.displayName || '未命名档案')
}

function initial(item: ArchiveListItem) {
  return displayName(item).slice(0, 1)
}

function avatarSrc(item: ArchiveListItem) {
  const value = item.publicValues?.['https://schema.org/image']
  if (Array.isArray(value) && value.length) {
    return String(value[0] || '')
  }
  return value == null ? '' : String(value)
}

function previewFields(item: ArchiveListItem) {
  return personCardFields(item, schema.value, options.value).slice(0, 4)
}

function open(iri: string) {
  router.push(`/archives/${encodeURIComponent(iri)}`)
}

function goSearch(value: string) {
  router.push({ path: '/search', query: value ? { q: value } : {} })
}

onMounted(async () => {
  try {
    currentUser.value = await fetchMe()
    const [personPage, orgPage, visibleTags, personSchema, personOptions] = await Promise.all([
      searchArchives({ type: 'Person', page: 1, size: 8 }),
      searchArchives({ type: 'Organization', page: 1, size: 6 }),
      listTags(),
      fetchSchema('Person'),
      fetchOptions('Person')
    ])
    schema.value = personSchema
    options.value = personOptions
    persons.value = personPage.items
    orgs.value = orgPage.items
    personTotal.value = personPage.total
    orgTotal.value = orgPage.total
    tags.value = visibleTags
    tagTotal.value = visibleTags.length
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载总览失败'
  }
})
</script>
