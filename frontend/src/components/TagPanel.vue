<template>
  <section class="layer-card" :class="{ compact: compact }">
    <div class="layer-head">
      <h3>标签</h3>
      <span v-if="!compact" class="layer-badge">按授权可见</span>
      <a-button v-if="compact" data-test="manage-tags" size="small" @click="managing = !managing">
        {{ managing ? '收起标签' : '管理标签' }}
      </a-button>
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
    <template v-if="showEditor">
      <a-space wrap style="margin-bottom: 12px">
        <a-select
          v-model:value="selectedTagId"
          :options="tagOptions"
          placeholder="选择可见标签"
          style="width: 220px"
          allow-clear
        />
        <a-select v-model:value="tagLayer" :options="layerOptions" style="width: 140px" />
        <a-button type="primary" :loading="tagging" @click="applyTag">打标</a-button>
      </a-space>
      <a-space wrap style="margin-bottom: 12px">
        <a-input v-model:value="newTagName" placeholder="新建标签" style="width: 220px" />
        <a-button :loading="creatingTag" @click="createAndMaybeApply">创建标签</a-button>
      </a-space>
      <div v-for="tag in grantableTags" :key="tag.id" class="tag-grant">
        <span>{{ tag.name }} 授权：</span>
        <a-select :value="grantType[tag.id] || 'user'" :options="subjectTypeOptions" style="width: 120px" @update:value="grantType[tag.id] = $event" />
        <a-input v-model:value="grantSubjectId[tag.id]" placeholder="对象 ID" style="width: 140px" />
        <a-button size="small" :loading="grantingId === tag.id" @click="grant(tag)">授权</a-button>
      </div>
    </template>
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
const showEditor = computed(() => !props.compact || managing.value)
const selectedTagId = ref<string | undefined>()
const tagLayer = ref<Layer>('public')
const newTagName = ref('')
const tagging = ref(false)
const creatingTag = ref(false)
const grantingId = ref('')
const grantType = ref<Record<string, string>>({})
const grantSubjectId = ref<Record<string, string>>({})
const layerOptions = [
  { value: 'public', label: '公开层' },
  { value: 'private', label: '私有补充层' }
]
const subjectTypeOptions = [
  { value: 'user', label: '用户' },
  { value: 'department', label: '部门' },
  { value: 'role', label: '角色' },
  { value: 'userGroup', label: '用户组' }
]
const tagOptions = computed(() => props.availableTags.map((tag) => ({ value: tag.id, label: tag.name })))
const grantableTags = computed(() => props.archiveTags.filter((tag) => canGrantTag(props.currentUser, tag)))

async function run(action: () => Promise<unknown>, fallback: string, reload = true) {
  emit('error', '')
  try {
    await action()
    if (reload) emit('changed')
  } catch (ex) {
    emit('error', ex instanceof Error ? ex.message : fallback)
  }
}

function removeTag(tag: ArchiveTag) {
  const layer = tag.layer === 'private' ? 'private' : 'public'
  return run(() => untagArchive(props.iri, tag.id, layer, tag.assignmentOwnerUserId ?? null), '删除标签失败')
}

async function applyTag() {
  if (!selectedTagId.value) return
  tagging.value = true
  await run(() => tagArchive(props.iri, selectedTagId.value!, tagLayer.value), '打标失败')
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
  }, '创建标签失败')
  creatingTag.value = false
}

async function grant(tag: ArchiveTag) {
  grantingId.value = tag.id
  await run(async () => {
    await grantTag(tag.id, grantType.value[tag.id] || 'user', grantSubjectId.value[tag.id] || '')
    grantSubjectId.value[tag.id] = ''
  }, '授权失败', false)
  grantingId.value = ''
}
</script>
