<template>
  <section class="layer-card" :class="{ compact: compact }">
    <div class="layer-head">
      <h3>标签</h3>
      <span v-if="!compact" class="layer-badge">按授权可见</span>
      <a-button data-test="manage-tags" size="small" @click="openManager">管理标签</a-button>
    </div>
    <a-space v-if="archiveTags.length" wrap style="margin-bottom: 12px">
      <a-tag
        v-for="tag in archiveTags"
        :key="`${tag.id}-${tag.layer || 'public'}-${tag.assignmentOwnerUserId ?? ''}`"
        :closable="true"
        @close.prevent="removeTag(tag)"
      >
        {{ tag.name }}<span v-if="tag.auto">（自动）</span>
      </a-tag>
    </a-space>
    <span v-else-if="!compact">当前没有可见标签</span>
    <a-modal
      v-if="managing"
      :open="true"
      title="管理标签"
      :width="560"
      :footer="null"
      :closable="!busy"
      :keyboard="!busy"
      :mask-closable="false"
      @cancel="managing = false"
    >
      <a-form class="editor-form" layout="vertical">
        <a-form-item label="可见范围">
          <a-radio-group v-model:value="tagLayer" :options="layerOptions" />
        </a-form-item>
        <a-form-item label="已有标签">
          <a-space-compact block>
            <a-select
              v-model:value="selectedTagId"
              :options="tagOptions"
              placeholder="选择可见标签"
              style="flex: 1; min-width: 0"
              show-search
              option-filter-prop="label"
              allow-clear
            />
            <a-button type="primary" :loading="tagging" :disabled="!selectedTagId" @click="applyTag">打标</a-button>
          </a-space-compact>
        </a-form-item>
        <a-form-item label="新建标签">
          <a-space-compact block>
            <a-input v-model:value="newTagName" placeholder="标签名称" style="flex: 1; min-width: 0" />
            <a-button :loading="creatingTag" :disabled="!newTagName.trim()" @click="createAndMaybeApply">创建标签</a-button>
          </a-space-compact>
        </a-form-item>
        <a-form-item v-if="grantableTags.length" label="授权">
          <a-space-compact v-for="tag in grantableTags" :key="tag.id" class="tag-grant" block>
            <a-input :value="tag.name" readonly style="width: 120px" />
            <a-select :value="grantType[tag.id] || 'user'" :options="subjectTypeOptions" style="width: 96px" @update:value="grantType[tag.id] = String($event)" />
            <a-input v-model:value="grantSubjectId[tag.id]" placeholder="对象 ID" style="flex: 1; min-width: 0" />
            <a-button :loading="grantingId === tag.id" @click="grant(tag)">授权</a-button>
          </a-space-compact>
        </a-form-item>
      </a-form>
      <a-alert v-if="modalError" type="error" :message="modalError" show-icon />
      <a-alert v-else-if="modalSuccess" type="success" :message="modalSuccess" show-icon />
    </a-modal>
  </section>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  createTag, grantTag, tagArchive, untagArchive,
  type ArchiveTag, type CurrentUser, type Layer
} from '../api/archive'
import { canGrantTag } from '../auth/access'

const props = defineProps<{
  iri: string
  archiveTags: ArchiveTag[]
  availableTags: ArchiveTag[]
  currentUser: CurrentUser | null
  compact?: boolean
}>()
const emit = defineEmits<{ changed: []; error: [message: string] }>()

const managing = ref(false)
const modalError = ref('')
const modalSuccess = ref('')
const selectedTagId = ref<string | undefined>()
const tagLayer = ref<Layer>('public')
const newTagName = ref('')
const tagging = ref(false)
const creatingTag = ref(false)
const grantingId = ref('')
const grantType = ref<Record<string, string>>({})
const grantSubjectId = ref<Record<string, string>>({})
const layerOptions = [
  { value: 'public', label: '公开' },
  { value: 'private', label: '私有' }
]
const subjectTypeOptions = [
  { value: 'user', label: '用户' },
  { value: 'department', label: '部门' },
  { value: 'role', label: '角色' },
  { value: 'userGroup', label: '用户组' }
]
const tagOptions = computed(() => props.availableTags.map((tag) => ({ value: tag.id, label: tag.name })))
const grantableTags = computed(() => props.archiveTags.filter((tag) => canGrantTag(props.currentUser, tag)))

const busy = computed(() => tagging.value || creatingTag.value || Boolean(grantingId.value))

function openManager() {
  modalError.value = ''
  modalSuccess.value = ''
  managing.value = true
}

async function run(action: () => Promise<unknown>, fallback: string, reload = true, done = '') {
  emit('error', '')
  modalError.value = ''
  modalSuccess.value = ''
  try {
    await action()
    modalSuccess.value = done
    if (reload) emit('changed')
  } catch (ex) {
    const message = ex instanceof Error ? ex.message : fallback
    if (managing.value) modalError.value = message
    else emit('error', message)
  }
}

function removeTag(tag: ArchiveTag) {
  const layer = tag.layer === 'private' ? 'private' : 'public'
  return run(() => untagArchive(props.iri, tag.id, layer, tag.assignmentOwnerUserId ?? null), '删除标签失败')
}

async function applyTag() {
  if (!selectedTagId.value) return
  tagging.value = true
  await run(() => tagArchive(props.iri, selectedTagId.value!, tagLayer.value), '打标失败', true, '已打标')
  tagging.value = false
}

async function createAndMaybeApply() {
  const name = newTagName.value.trim()
  if (!name) return
  creatingTag.value = true
  await run(async () => {
    const tag = await createTag(name)
    newTagName.value = ''
    selectedTagId.value = tag.id
    await tagArchive(props.iri, tag.id, tagLayer.value)
  }, '创建标签失败', true, '已创建并打标')
  creatingTag.value = false
}

async function grant(tag: ArchiveTag) {
  grantingId.value = tag.id
  await run(async () => {
    await grantTag(tag.id, grantType.value[tag.id] || 'user', grantSubjectId.value[tag.id] || '')
    grantSubjectId.value[tag.id] = ''
  }, '授权失败', false, '已授权')
  grantingId.value = ''
}
</script>
