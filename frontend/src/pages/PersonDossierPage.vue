<template>
  <div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive && schema" class="person-dossier">
        <aside class="dossier-side">
          <a-button size="small" @click="router.push('/persons')">返回列表</a-button>
          <AvatarImage :src="firstOrOthers(IRI.image)" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <div class="avatar-actions">
            <label v-if="canWrite" class="avatar-upload">上传头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" :disabled="writing" @change="onAvatar($event, 'public')" />
            </label>
            <label class="avatar-upload">上传私有头像
              <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" :disabled="writing" @change="onAvatar($event, 'private')" />
            </label>
            <a-popconfirm v-if="canWrite && hasAvatar('public')" title="确定移除公开头像？所有人都将看不到它。" ok-text="移除" cancel-text="取消" :disabled="writing" @confirm="removeAvatar('public')">
              <a-button data-test="remove-public-avatar" size="small" type="link" danger :disabled="writing">移除公开头像</a-button>
            </a-popconfirm>
            <a-popconfirm v-if="hasAvatar('private')" title="确定移除私有头像？" ok-text="移除" cancel-text="取消" :disabled="writing" @confirm="removeAvatar('private')">
              <a-button data-test="remove-private-avatar" size="small" type="link" danger :disabled="writing">移除私有头像</a-button>
            </a-popconfirm>
          </div>
          <h2>{{ title }}</h2>
          <p class="muted">{{ alternateName }}</p>
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label" :class="{ private: fact.isPrivate }">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value }}<em v-if="fact.isPrivate" class="private-mark">私有补充</em></strong>
            </div>
          </div>
          <a-button v-if="hasEditable(sideProperties(schema))" size="small" :disabled="writing" @click="editing = { kind: 'fields', key: 'side', title: '编辑身份信息', properties: sideProperties(schema) }">编辑身份信息</a-button>
          <FieldEditor v-if="editing?.kind === 'fields' && editing.key === 'side'" :title="editing.title" :properties="editing.properties" :archive="archive" :options="options" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
          <TagPanel compact :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
        </aside>
        <main class="dossier-main">
          <DossierSection v-for="section in shownSections" :key="section.key" :section-key="section.key" :title="section.title" :empty="isEmpty(section)">
            <template #actions>
              <a-space v-if="section.kind === 'values'">
                <a-button v-if="hasEditable(section.fields)" size="small" :disabled="writing" @click="editing = { kind: 'fields', key: section.key, title: `编辑${section.title}`, properties: section.fields }">编辑</a-button>
                <a-button v-for="property in section.records.filter((item) => !item.deprecated)" :key="property.iri" size="small" type="primary" :disabled="writing" @click="editing = { kind: 'record', key: section.key, property }">
                  {{ uploads.includes(section.key) ? '上传' : '新增' }}{{ section.records.length > 1 ? property.label : '' }}
                </a-button>
              </a-space>
              <a-button v-else size="small" type="primary" :disabled="writing" @click="editing = { kind: 'peer', key: section.key, target: section.kind }">新增</a-button>
            </template>
            <FieldEditor v-if="editing?.kind === 'fields' && editing.key === section.key" :title="editing.title" :properties="editing.properties" :archive="archive" :options="options" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
            <RecordEditor v-if="editing?.kind === 'record' && editing.key === section.key" :key="editing.property.iri + JSON.stringify(editing.record ?? '')" :iri="archive.iri" :property="editing.property" :record="editing.record" :record-layer="editing.layer" :has-private="overlay(archive, editing.property.iri).isPrivate" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
            <PeerEditor v-if="editing?.kind === 'peer' && editing.key === section.key" :iri="archive.iri" :kind="editing.target" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
            <RelationPanel v-if="section.kind === 'relations'" :analysis="analysis" :error="relationError" @select="openArchive" />
            <CommunicationPanel v-else-if="section.kind === 'communications'" :analysis="analysis" :error="analysisError" @page="loadAnalysis" />
            <template v-else>
              <FieldList :properties="section.fields" :archive="archive" :options="options" />
              <RecordList v-for="property in section.records" :key="property.iri" :property="property" v-bind="overlay(archive, property.iri)" :show-title="section.records.length > 1 || section.fields.length > 0" :editable="canEdit(property)" :busy="writing" @edit="editRecord(section.key, property, $event)" @remove="removeRecord(property, $event)" />
            </template>
          </DossierSection>
          <section v-if="adminEntries.length" class="dossier-others">
            <h3>他人私有补充</h3>
            <div v-for="entry in adminEntries" :key="entry.userId">
              <h4>用户 {{ entry.userId }}</h4>
              <FieldList :properties="scalarProperties" :archive="othersView(entry.values)" :options="options" />
              <RecordList v-for="property in recordProperties" :key="property.iri" :property="property" :items="asItems(entry.values[property.iri])" :is-private="true" show-title />
            </div>
          </section>
        </main>
        <DossierNav v-model:show-empty="showEmpty" :items="navItems" />
      </div>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ApiError, encodeArchiveIri, fetchPersonAnalysis, putPrivate, putPublic, uploadAvatar,
  type ArchiveView, type Layer, type PersonAnalysis, type UiProperty
} from '../api/archive'
import { useArchiveDetail } from '../archive/useArchiveDetail'
import AvatarImage from '../components/AvatarImage.vue'
import TagPanel from '../components/TagPanel.vue'
import CommunicationPanel from '../components/dossier/CommunicationPanel.vue'
import DossierNav from '../components/dossier/DossierNav.vue'
import DossierSection from '../components/dossier/DossierSection.vue'
import FieldEditor from '../components/dossier/FieldEditor.vue'
import FieldList from '../components/dossier/FieldList.vue'
import PeerEditor from '../components/dossier/PeerEditor.vue'
import RecordEditor from '../components/dossier/RecordEditor.vue'
import RecordList from '../components/dossier/RecordList.vue'
import RelationPanel from '../components/dossier/RelationPanel.vue'
import { asItems, layerItems, overlay } from '../dossier/overlay'
import { deleteRecord, type RecordValue } from '../dossier/recordOps'
import { IRI, resolveSections, sideProperties, type ResolvedSection } from '../dossier/sections'

type Editing =
  | { kind: 'fields'; key: string; title: string; properties: UiProperty[] }
  | { kind: 'record'; key: string; property: UiProperty; record?: RecordValue; layer?: Layer }
  | { kind: 'peer'; key: string; target: 'relations' | 'communications' }

const uploads = ['reports', 'health', 'biometrics', 'handwriting']

const props = defineProps<{ iri: string }>()
const router = useRouter()
const decodedIri = computed(() => decodeURIComponent(props.iri))
const analysis = ref<PersonAnalysis | null>(null)
const analysisError = ref('')
// 翻页失败时关系数据仍有效，错误只在通联区块显示
const relationError = computed(() => (analysis.value ? '' : analysisError.value))
const showEmpty = ref(true)
const editing = ref<Editing | null>(null)
const editorBusy = ref(false)
const removing = ref(false)
// 接口按属性整体替换，并行写入会互相覆盖，所以同一时间只允许一个写入
const writing = computed(() => editorBusy.value || removing.value)

const {
  schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load
} = useArchiveDetail(decodedIri, async () => {
  analysis.value = null
  analysisError.value = ''
  await loadAnalysis(1)
})

const sections = computed(() => (schema.value ? resolveSections(schema.value) : []))
const shownSections = computed(() =>
  sections.value.filter((item) => showEmpty.value || !isEmpty(item) || editing.value?.key === item.key)
)
const navItems = computed(() =>
  shownSections.value.map((item) => ({ key: item.key, title: item.title, empty: isEmpty(item) }))
)
const detailProperties = computed(() => schema.value?.properties.filter((item) => item.showInDetail) ?? [])
const scalarProperties = computed(() => detailProperties.value.filter((item) => item.valueType !== 'record'))
const recordProperties = computed(() => detailProperties.value.filter((item) => item.valueType === 'record'))
const title = computed(() => firstOrOthers(IRI.name) || '档案详情')
const alternateName = computed(() =>
  detailProperties.value.some((item) => item.iri === IRI.alternateName) ? first(IRI.alternateName) : ''
)
const sideFacts = computed(() => {
  const shown = new Set(schema.value ? sideProperties(schema.value).map((item) => item.iri) : [])
  const rows: [label: string, iris: string[]][] = [
    ['机构与职务', [IRI.worksFor, IRI.jobTitle]],
    ['出生日期', [IRI.birthDate]],
    ['证件号码', [IRI.identifier]],
    ['家庭地址', [IRI.address]]
  ]
  return rows
    .map(([label, iris]) => ({ label, iris: iris.filter((iri) => shown.has(iri)) }))
    .filter((row) => row.iris.length > 0)
    .map((row) => fact(row.label, row.iris))
    .filter((row) => row.value)
})

function first(iri: string) {
  return String(overlay(archive.value, iri).items[0] ?? '')
}

function firstOrOthers(iri: string) {
  return first(iri)
    || adminEntries.value.map((entry) => String(asItems(entry.values[iri])[0] ?? '')).find(Boolean)
    || ''
}

function fact(label: string, iris: string[]) {
  const values = iris.map((iri) => ({ iri, ...overlay(archive.value, iri) }))
  return {
    label,
    isPrivate: values.some((item) => item.isPrivate),
    value: values
      .flatMap(({ iri, items }) => items.map((item) =>
        options.value[iri]?.find((option) => option.value === item)?.label ?? String(item)))
      .join(' ')
  }
}

function isEmpty(section: ResolvedSection) {
  if (section.kind === 'relations') {
    return !relationError.value && !analysis.value?.graph.edges.length && !analysis.value?.relatedPersons.length
  }
  if (section.kind === 'communications') {
    return !analysisError.value && !analysis.value?.statsError && !analysis.value?.communications.total
  }
  return [...section.fields, ...section.records].every((item) => !overlay(archive.value, item.iri).items.length)
}

function othersView(values: Record<string, unknown>): ArchiveView {
  return { iri: decodedIri.value, type: 'Person', publicValues: {}, privateValues: values }
}

function openArchive(iri: string) {
  router.push(`/archives/${encodeArchiveIri(iri)}`)
}

async function loadAnalysis(page: number) {
  try {
    analysis.value = await fetchPersonAnalysis(decodedIri.value, page, 20)
    analysisError.value = ''
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    analysisError.value = ex instanceof Error ? `分析加载失败：${ex.message}` : '分析加载失败'
  }
}

function hasEditable(properties: UiProperty[]) {
  return properties.some((item) => !item.deprecated)
}

function shownLayer(property: UiProperty): Layer {
  return overlay(archive.value, property.iri).isPrivate ? 'private' : 'public'
}

function canEdit(property: UiProperty) {
  return !property.deprecated && (canWrite.value || shownLayer(property) === 'private')
}

function editRecord(key: string, property: UiProperty, record: RecordValue) {
  editing.value = { kind: 'record', key, property, record, layer: shownLayer(property) }
}

async function onSaved() {
  editing.value = null
  await load()
}

async function remove(write: (iri: string) => Promise<unknown>, fallback: string) {
  if (writing.value || !archive.value) return
  removing.value = true
  try {
    await write(archive.value.iri)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : fallback
  } finally {
    removing.value = false
  }
}

function removeRecord(property: UiProperty, record: RecordValue) {
  return remove((iri) => deleteRecord(iri, property.iri, shownLayer(property), record), '删除失败')
}

function hasAvatar(layer: Layer) {
  return layerItems(archive.value, IRI.image, layer).length > 0
}

function removeAvatar(layer: Layer) {
  const write = layer === 'private' ? putPrivate : putPublic
  return remove((iri) => write(iri, { [IRI.image]: [] }), '头像移除失败')
}

async function onAvatar(event: Event, layer: Layer) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !archive.value || writing.value) return
  try {
    await uploadAvatar(archive.value.iri, file, layer)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '头像上传失败'
  }
}
</script>
