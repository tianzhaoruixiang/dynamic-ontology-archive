<template>
  <div>
    <div class="dossier-toolbar">
      <a-button data-test="back-to-list" @click="router.push('/orgs')">返回列表</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive && schema" class="person-dossier">
        <aside class="dossier-side">
          <AvatarImage :src="firstOrOthers(ORG_LOGO)" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <h2>{{ title }}</h2>
          <p v-if="alternateName" class="muted">{{ alternateName }}</p>
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label" :class="{ private: fact.isPrivate }">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value }}<em v-if="fact.isPrivate" class="private-mark">私有</em></strong>
            </div>
          </div>
          <a-button v-if="hasEditable(side)" size="small" :disabled="writing" @click="editing = { kind: 'fields', key: 'side', title: '编辑机构信息', properties: side }">编辑机构信息</a-button>
          <TagPanel compact :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
        </aside>
        <main class="dossier-main">
          <DossierSection v-for="section in shownSections" :key="section.key" :section-key="section.key" :title="section.title" :empty="isEmpty(section)">
            <template #actions>
              <a-space v-if="section.kind !== 'people'">
                <a-button v-if="hasEditable(section.fields)" size="small" :disabled="writing" @click="editing = { kind: 'fields', key: section.key, title: `编辑${section.title}`, properties: section.fields }">编辑</a-button>
                <a-button v-for="property in creatable(section)" :key="property.iri" size="small" type="primary" :disabled="writing" @click="editing = { kind: 'record', key: section.key, property }">
                  新增{{ creatable(section).length > 1 ? property.label : '' }}
                </a-button>
              </a-space>
            </template>
            <template v-if="section.kind === 'people'">
              <a-alert v-if="peopleError" type="error" :message="peopleError" show-icon />
              <div v-if="people.length" class="org-people">
                <button v-for="person in people" :key="person.iri" type="button" class="org-person" @click="openArchive(person.iri)">
                  <AvatarImage :src="person.image" :fallback="person.name.slice(0, 1)" :alt="person.name" />
                  <strong>{{ person.name }}</strong>
                  <span v-if="person.title">{{ person.title }}</span>
                </button>
              </div>
            </template>
            <template v-else-if="section.kind === 'structure'">
              <FieldList :properties="section.fields" :archive="archive" :options="options" />
              <div v-if="rows.length" class="org-pyramid">
                <span v-if="chart.isPrivate" class="private-mark">私有</span>
                <div v-for="row in rows" :key="row.level" class="org-pyramid-row">
                  <article v-for="(node, index) in row.nodes" :key="index" class="org-pyramid-node" :class="{ emphasis: node.emphasis }">
                    <strong>{{ node.name }}</strong>
                    <span v-if="node.role">{{ node.role }}</span>
                  </article>
                </div>
              </div>
              <template v-for="property in section.records" :key="property.iri">
                <a-collapse v-if="property.iri === ORG_IRI.orgChartNode && chart.items.length && canEdit(property)" v-model:activeKey="maintaining" ghost class="org-chart-edit">
                  <a-collapse-panel key="chart" header="维护金字塔节点" force-render>
                    <RecordList :property="property" v-bind="chart" editable :busy="writing" @edit="editRecord(section.key, property, $event)" @remove="removeRecord(property, $event)" />
                  </a-collapse-panel>
                </a-collapse>
                <RecordList v-else-if="property.iri !== ORG_IRI.orgChartNode" :property="property" v-bind="overlay(archive, property.iri)" show-title :editable="canEdit(property)" :busy="writing" @edit="editRecord(section.key, property, $event)" @remove="removeRecord(property, $event)" />
              </template>
            </template>
            <template v-else>
              <FieldList :properties="section.fields" :archive="archive" :options="options" />
              <RecordList v-for="property in section.records" :key="property.iri" :property="property" v-bind="overlay(archive, property.iri)" :show-title="section.records.length > 1 || section.fields.length > 0" :editable="canEdit(property)" :busy="writing" @edit="editRecord(section.key, property, $event)" @remove="removeRecord(property, $event)" />
            </template>
          </DossierSection>
          <section v-if="adminEntries.length" class="dossier-others">
            <h3>他人私有</h3>
            <div v-for="entry in adminEntries" :key="entry.userId">
              <h4>用户 {{ entry.userId }}</h4>
              <FieldList :properties="scalarProperties" :archive="othersView(entry.values)" :options="options" />
              <RecordList v-for="property in recordProperties" :key="property.iri" :property="property" :items="asItems(entry.values[property.iri])" :is-private="true" show-title />
            </div>
          </section>
        </main>
        <DossierNav v-model:show-empty="showEmpty" :items="navItems" />
        <FieldEditor v-if="editing?.kind === 'fields'" :title="editing.title" :properties="editing.properties" :archive="archive" :options="options" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
        <RecordEditor v-else-if="editing?.kind === 'record'" :key="editing.property.iri + JSON.stringify(editing.record ?? '')" :iri="archive.iri" :property="editing.property" :record="editing.record" :record-layer="editing.layer" :has-private="overlay(archive, editing.property.iri).isPrivate" :can-write-public="canWrite" :disabled="removing" @busy="editorBusy = $event" @saved="onSaved" @close="editing = null" />
      </div>
    </a-spin>
  </div>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  encodeArchiveIri, fetchArchive, searchArchives,
  type ArchiveListItem, type ArchiveView, type Layer, type UiProperty
} from '../api/archive'
import { ORG_LOGO, orgCardTitle } from '../archive/orgList'
import { keyPeople, ORG_IRI, overlayText, pyramidRows, relatedPersonIris, type KeyPerson } from '../archive/orgStructure'
import { useArchiveDetail } from '../archive/useArchiveDetail'
import AvatarImage from '../components/AvatarImage.vue'
import TagPanel from '../components/TagPanel.vue'
import DossierNav from '../components/dossier/DossierNav.vue'
import DossierSection from '../components/dossier/DossierSection.vue'
import FieldEditor from '../components/dossier/FieldEditor.vue'
import FieldList from '../components/dossier/FieldList.vue'
import RecordEditor from '../components/dossier/RecordEditor.vue'
import RecordList from '../components/dossier/RecordList.vue'
import { orgSideProperties, resolveOrgSections, type OrgSection } from '../dossier/orgSections'
import { asItems, overlay } from '../dossier/overlay'
import { deleteRecord, type RecordValue } from '../dossier/recordOps'
import { IRI } from '../dossier/sections'

type Editing =
  | { kind: 'fields'; key: string; title: string; properties: UiProperty[] }
  | { kind: 'record'; key: string; property: UiProperty; record?: RecordValue; layer?: Layer }

const props = defineProps<{ iri: string }>()
const router = useRouter()
const decodedIri = computed(() => decodeURIComponent(props.iri))
const people = ref<KeyPerson[]>([])
const peopleError = ref('')
const orgs = ref<ArchiveListItem[]>([])
const showEmpty = ref(true)
const maintaining = ref<string[]>([])
const editing = ref<Editing | null>(null)
const editorBusy = ref(false)
const removing = ref(false)
const writing = computed(() => editorBusy.value || removing.value)

const {
  schema, archive, options, currentUser, canWrite, archiveTags, availableTags, adminEntries, loading, error, load
} = useArchiveDetail(decodedIri, async () => {
  const view = archive.value!
  const [related, all] = await Promise.allSettled([loadPeople(view), allItems({ type: 'Organization' })])
  people.value = related.status === 'fulfilled' ? related.value : []
  peopleError.value = related.status === 'rejected'
    ? `关键人物加载失败${related.reason instanceof Error ? `：${related.reason.message}` : ''}`
    : ''
  orgs.value = all.status === 'fulfilled' ? all.value : []
})

const sections = computed(() => (schema.value ? resolveOrgSections(schema.value) : []))
const shownSections = computed(() =>
  sections.value.filter((item) => showEmpty.value || !isEmpty(item) || editing.value?.key === item.key)
)
const navItems = computed(() =>
  shownSections.value.map((item) => ({ key: item.key, title: item.title, empty: isEmpty(item) }))
)
const side = computed(() => (schema.value ? orgSideProperties(schema.value) : []))
const detailProperties = computed(() => schema.value?.properties.filter((item) => item.showInDetail) ?? [])
const scalarProperties = computed(() => detailProperties.value.filter((item) => item.valueType !== 'record'))
const recordProperties = computed(() => detailProperties.value.filter((item) => item.valueType === 'record'))
const title = computed(() => {
  const current = orgs.value.find((item) => item.iri === archive.value?.iri)
  return firstOrOthers(ORG_IRI.name) || (current ? orgCardTitle(current) : '未命名机构')
})
const alternateName = computed(() =>
  detailProperties.value.some((item) => item.iri === IRI.alternateName) ? first(IRI.alternateName) : ''
)
const chart = computed(() => overlay(archive.value, ORG_IRI.orgChartNode))
const rows = computed(() => pyramidRows(archive.value, Object.fromEntries(orgs.value.map((item) => [item.iri, item]))))
const sideFacts = computed(() =>
  side.value
    .filter((item) => item.iri !== ORG_IRI.name && item.iri !== ORG_LOGO)
    .map((property) => {
      const { items, isPrivate } = overlay(archive.value, property.iri)
      const value = items
        .map((item) => options.value[property.iri]?.find((option) => option.value === item)?.label ?? String(item))
        .join('、')
      return { label: property.label, value, isPrivate }
    })
    .filter((row) => row.value)
)

function first(iri: string) {
  return String(overlay(archive.value, iri).items[0] ?? '')
}

function firstOrOthers(iri: string) {
  return first(iri)
    || adminEntries.value.map((entry) => String(asItems(entry.values[iri])[0] ?? '')).find(Boolean)
    || ''
}

async function allItems(params: { type: 'Person' | 'Organization'; org?: string }) {
  const items: ArchiveListItem[] = []
  for (let page = 1; ; page++) {
    const result = await searchArchives({ ...params, page, size: 100 })
    const batch = result?.items ?? []
    items.push(...batch.map((item) => ({ ...item, publicValues: item.visibleValues ?? item.publicValues })))
    if (!batch.length || items.length >= result.total) return items
  }
}

async function loadPeople(view: ArchiveView) {
  const found = new Map((await allItems({ type: 'Person', org: view.iri })).map((item) => [item.iri, item]))
  const missing = await Promise.allSettled(relatedPersonIris(view).filter((iri) => !found.has(iri)).map((iri) => fetchArchive(iri)))
  for (const result of missing) {
    // 不可见人物不进入关键人物
    if (result.status !== 'fulfilled') continue
    const person = result.value
    found.set(person.iri, {
      iri: person.iri, type: 'Person', publicValues: { ...person.publicValues, ...person.privateValues },
      displayName: overlayText(person, ORG_IRI.name).value
    })
  }
  return keyPeople([...found.values()])
}

function isEmpty(section: OrgSection) {
  if (section.kind === 'people') return !people.value.length && !peopleError.value
  if (section.kind === 'structure') return rows.value.length === 0 && section.fields.every((item) => !overlay(archive.value, item.iri).items.length)
  return [...section.fields, ...section.records].every((item) => !overlay(archive.value, item.iri).items.length)
}

function othersView(values: Record<string, unknown>): ArchiveView {
  return { iri: decodedIri.value, type: 'Organization', publicValues: {}, privateValues: values }
}

function openArchive(iri: string) {
  router.push(`/archives/${encodeArchiveIri(iri)}`)
}

function hasEditable(properties: UiProperty[]) {
  return properties.some((item) => !item.deprecated)
}

function shownLayer(property: UiProperty): Layer {
  return overlay(archive.value, property.iri).isPrivate ? 'private' : 'public'
}

function creatable(section: OrgSection) {
  return section.records.filter((item) => !item.deprecated && item.iri !== IRI.provenance)
}

function canEdit(property: UiProperty) {
  return property.iri !== IRI.provenance && !property.deprecated && (canWrite.value || shownLayer(property) === 'private')
}

function editRecord(key: string, property: UiProperty, record: RecordValue) {
  editing.value = { kind: 'record', key, property, record, layer: shownLayer(property) }
}

async function onSaved() {
  editing.value = null
  await load()
}

async function removeRecord(property: UiProperty, record: RecordValue) {
  if (writing.value || !archive.value) return
  removing.value = true
  try {
    await deleteRecord(archive.value.iri, property.iri, shownLayer(property), record)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  } finally {
    removing.value = false
  }
}
</script>
