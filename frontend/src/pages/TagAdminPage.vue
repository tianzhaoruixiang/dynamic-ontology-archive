<template>
  <div class="page-card">
    <GovernanceNav show-back />
    <div class="page-hero">
      <div>
        <h1>标签授权</h1>
        <p class="page-lead">新建标签默认仅创建者可见。创建者或具备标签管理权限的用户可授权给用户、部门、角色或用户组。</p>
      </div>
      <a-button type="primary" @click="openCreate">新建标签</a-button>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <EditorModal
      v-if="createOpen"
      title="新建标签"
      save-text="创建"
      :busy="creating"
      :disabled="!newName.trim()"
      :error="createError"
      :width="420"
      @save="create"
      @close="createOpen = false"
    >
      <a-form class="editor-form" layout="vertical" :disabled="creating">
        <a-form-item label="标签名称" required>
          <a-input v-model:value="newName" placeholder="标签名称" @press-enter="create" />
        </a-form-item>
      </a-form>
    </EditorModal>
    <div v-if="tags.length" class="tag-grid">
      <article v-for="record in tags" :key="record.id" class="tag-card">
        <div class="tag-card-head">
          <h3>{{ record.name }}</h3>
          <span class="muted">所有者 {{ record.ownerUserId }}</span>
        </div>
        <a-space v-if="canGrant(record)" wrap>
          <a-select v-model:value="grantType[record.id]" :options="subjectTypeOptions" style="width: 120px" />
          <a-input v-model:value="grantId[record.id]" placeholder="对象 ID" style="width: 140px" />
          <a-button size="small" :loading="grantingId === record.id" @click="grant(record)">授权</a-button>
        </a-space>
        <span v-else class="muted">仅所有者可授权</span>
      </article>
    </div>
    <a-empty v-else description="当前没有可管理的标签" />
  </div>
</template>
<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import GovernanceNav from '../components/GovernanceNav.vue'
import EditorModal from '../components/dossier/EditorModal.vue'
import {
  ApiError,
  createTag,
  fetchMe,
  grantTag,
  listManageableTags,
  type ArchiveTag,
  type CurrentUser
} from '../api/archive'
import { canGrantTag } from '../auth/access'

const router = useRouter()
const tags = ref<ArchiveTag[]>([])
const currentUser = ref<CurrentUser | null>(null)
const newName = ref('')
const creating = ref(false)
const createOpen = ref(false)
const createError = ref('')
const grantingId = ref('')
const error = ref('')
const success = ref('')
const grantType = reactive<Record<string, string>>({})
const grantId = reactive<Record<string, string>>({})

const subjectTypeOptions = [
  { value: 'user', label: '用户' },
  { value: 'department', label: '部门' },
  { value: 'role', label: '角色' },
  { value: 'userGroup', label: '用户组' }
]

function canGrant(tag: ArchiveTag) {
  return canGrantTag(currentUser.value, tag)
}

async function load() {
  error.value = ''
  try {
    currentUser.value = await fetchMe()
    tags.value = await listManageableTags()
    for (const tag of tags.value) {
      if (!grantType[tag.id]) {
        grantType[tag.id] = 'user'
      }
      if (grantId[tag.id] == null) {
        grantId[tag.id] = ''
      }
    }
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载标签失败'
  }
}

function openCreate() {
  newName.value = ''
  createError.value = ''
  createOpen.value = true
}

async function create() {
  if (creating.value || !newName.value.trim()) return
  creating.value = true
  createError.value = ''
  error.value = ''
  success.value = ''
  try {
    await createTag(newName.value)
    newName.value = ''
    createOpen.value = false
    success.value = '标签已创建，默认仅自己可见'
    await load()
  } catch (ex) {
    createError.value = ex instanceof Error ? ex.message : '创建失败'
  } finally {
    creating.value = false
  }
}

async function grant(tag: ArchiveTag) {
  grantingId.value = tag.id
  error.value = ''
  success.value = ''
  try {
    await grantTag(tag.id, grantType[tag.id] || 'user', grantId[tag.id] || '')
    success.value = '已授权'
    grantId[tag.id] = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '授权失败'
  } finally {
    grantingId.value = ''
  }
}

onMounted(load)
</script>
