<template>
  <div class="org-detail">
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-spin :spinning="loading">
      <div v-if="archive" class="org-dossier">
        <aside class="dossier-side">
          <a-button size="small" @click="router.push('/orgs')">返回列表</a-button>
          <AvatarImage :src="avatarSrc" :fallback="title.slice(0, 1)" :alt="title" size="dossier" />
          <h2>{{ title }}</h2>
          <p class="muted">组织机构</p>
          <div class="dossier-facts">
            <div v-for="fact in sideFacts" :key="fact.label">
              <span>{{ fact.label }}</span>
              <strong>{{ fact.value }}</strong>
            </div>
          </div>
          <TagPanel compact :iri="archive.iri" :archive-tags="archiveTags" :available-tags="availableTags" :current-user="currentUser" @changed="load" @error="error = $event" />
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
              v-if="editingPublic && schema"
              :schema="schema"
              :values="publicDraft"
              :readonly="false"
              :options="options"
              @update:values="publicDraft = $event"
            />
            <template v-else-if="publicEntries.length">
              <div v-for="group in publicGroups" :key="group.name || 'default'">
                <h3 v-if="group.name" class="schema-group">{{ group.name }}</h3>
                <dl class="dossier-fields">
                  <div v-for="entry in group.entries" :key="entry.iri">
                    <dt>{{ entry.label }}</dt>
                    <dd>
                      <template v-for="(part, index) in entry.parts" :key="index">
                        <a v-if="part.href" :href="part.href">{{ part.text }}</a>
                        <span v-else>{{ part.text }}</span>
                        <span v-if="index < entry.parts.length - 1">、</span>
                      </template>
                    </dd>
                  </div>
                </dl>
              </div>
            </template>
            <p v-else-if="!editingPublic" class="muted">公开层暂无已填写字段。</p>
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
              v-if="editingPrivate && schema"
              :schema="schema"
              :values="privateDraft"
              :readonly="false"
              :options="options"
              @update:values="privateDraft = $event"
            />
            <template v-else-if="privateEntries.length">
              <div v-for="group in privateGroups" :key="group.name || 'default'">
                <h3 v-if="group.name" class="schema-group">{{ group.name }}</h3>
                <dl class="dossier-fields">
                  <div v-for="entry in group.entries" :key="entry.iri">
                    <dt>{{ entry.label }}</dt>
                    <dd>
                      <template v-for="(part, index) in entry.parts" :key="index">
                        <a v-if="part.href" :href="part.href">{{ part.text }}</a>
                        <span v-else>{{ part.text }}</span>
                        <span v-if="index < entry.parts.length - 1">、</span>
                      </template>
                    </dd>
                  </div>
                </dl>
              </div>
            </template>
            <a-space v-if="editingPrivate">
              <a-button type="primary" :loading="savingPrivate" @click="savePrivate">保存私有补充</a-button>
              <a-button @click="cancelPrivateEdit">取消</a-button>
            </a-space>
            <p v-if="!editingPrivate && !privateEntries.length" class="muted">当前没有私有补充。需要时可写入仅本人可见的属性。</p>
          </section>
          <section v-if="schema && adminEntries.length" class="layer-card private">
            <h3>管理员可见的他人私有层</h3>
            <div v-for="entry in adminEntries" :key="entry.userId" class="admin-private">
              <h4>用户 {{ entry.userId }}</h4>
              <div v-for="group in groupedEntries(filledEntries(entry.values))" :key="group.name || 'default'">
                <h3 v-if="group.name" class="schema-group">{{ group.name }}</h3>
                <dl class="dossier-fields">
                  <div v-for="item in group.entries" :key="item.iri">
                    <dt>{{ item.label }}</dt>
                    <dd>
                      <template v-for="(part, index) in item.parts" :key="index">
                        <a v-if="part.href" :href="part.href">{{ part.text }}</a>
                        <span v-else>{{ part.text }}</span>
                        <span v-if="index < item.parts.length - 1">、</span>
                      </template>
                    </dd>
                  </div>
                </dl>
              </div>
            </div>
          </section>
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
import { encodeArchiveIri, putPrivate, putPublic, type UiProperty } from '../api/archive'
import { appHref } from '../api/paths'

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
    .filter((prop) => prop.showInDetail && !prop.deprecated && prop.valueType !== 'object' && prop.valueType !== 'record' && prop.iri !== 'https://schema.org/name' && prop.iri !== IMAGE_IRI)
    .sort((a, b) => a.order - b.order)
    .map((prop) => {
      const parts = displayParts(prop, values[prop.iri])
      const value = parts.map((part) => part.text).join('、')
      return value ? { label: prop.label, value } : null
    })
    .filter((item): item is { label: string; value: string } => Boolean(item))
    .slice(0, 4)
})

const publicEntries = computed(() => filledEntries(archive.value?.publicValues))
const privateEntries = computed(() => filledEntries(archive.value?.privateValues))
const publicGroups = computed(() => groupedEntries(publicEntries.value))
const privateGroups = computed(() => groupedEntries(privateEntries.value))

type FieldEntry = { iri: string; label: string; group: string; parts: { text: string; href?: string }[] }

function filledEntries(values: Record<string, unknown> | undefined) {
  return [...(schema.value?.properties ?? [])]
    .filter((prop) => prop.showInDetail && prop.valueType !== 'record' && prop.iri !== 'https://schema.org/name' && prop.iri !== IMAGE_IRI)
    .sort((a, b) => a.order - b.order)
    .map((prop) => {
      const parts = displayParts(prop, values?.[prop.iri])
      return parts.length ? { iri: prop.iri, label: prop.label, group: prop.group, parts } : null
    })
    .filter((item): item is FieldEntry => Boolean(item))
}

function groupedEntries(entries: FieldEntry[]) {
  const groups: { name: string; entries: FieldEntry[] }[] = []
  const byGroup = new Map<string, FieldEntry[]>()
  for (const entry of entries) {
    const name = entry.group || ''
    if (!byGroup.has(name)) {
      byGroup.set(name, [])
      groups.push({ name, entries: byGroup.get(name)! })
    }
    byGroup.get(name)!.push(entry)
  }
  return groups
}

function displayParts(prop: UiProperty, raw: unknown) {
  const items = Array.isArray(raw) ? raw : raw === undefined || raw === null || raw === '' ? [] : [raw]
  return items
    .map((item) => {
      const value = String(item ?? '').trim()
      if (!value) {
        return null
      }
      if (prop.valueType === 'boolean') {
        return { text: item === true || item === 'true' ? '是' : '否' }
      }
      const label = options.value[prop.iri]?.find((option) => option.value === value)?.label
      if (label) {
        return isArchiveIri(value) ? { text: label, href: appHref(`/archives/${encodeArchiveIri(value)}`) } : { text: label }
      }
      if (isArchiveIri(value)) {
        return { text: '查看档案', href: appHref(`/archives/${encodeArchiveIri(value)}`) }
      }
      return { text: value }
    })
    .filter((item): item is { text: string; href?: string } => Boolean(item))
}

function isArchiveIri(value: string) {
  return value.startsWith('https://archive.local/id/')
}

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
