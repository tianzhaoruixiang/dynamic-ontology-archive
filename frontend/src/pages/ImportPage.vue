<template>
  <div class="page-card">
    <h2>导入抽取</h2>
    <p>结构化和非结构化导入都调用千寻抽取专家。高置信度且对齐唯一时自动入库，其余进入审核。</p>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <a-form layout="vertical" style="max-width: 720px">
      <a-form-item label="写入层">
        <a-radio-group v-model:value="layer">
          <a-radio value="private">私有补充层</a-radio>
          <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
        </a-radio-group>
      </a-form-item>
      <a-form-item label="结构化记录">
        <a-textarea
          v-model:value="structuredText"
          :rows="6"
          placeholder='每行一条文本，或 JSON 数组，例如 [{"text":"赵六 zhao@example.com"}]'
        />
      </a-form-item>
      <a-space style="margin-bottom: 16px">
        <a-button type="primary" :loading="submittingStructured" @click="submitStructured">提交结构化导入</a-button>
      </a-space>
      <a-form-item label="非结构化文件">
        <input type="file" @change="onFile" />
      </a-form-item>
      <a-button :loading="submittingFile" :disabled="!file" @click="submitFile">提交文件导入</a-button>
    </a-form>
    <a-divider />
    <div v-if="batchId">
      <p>批次号：{{ batchId }}</p>
      <p v-if="progress">
        状态 {{ progress.status }}，成功 {{ progress.success }}，失败 {{ progress.failed }}，待审核 {{ progress.pendingReview }}，合计 {{ progress.total }}
      </p>
    </div>
  </div>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ApiError,
  fetchExtractBatch,
  fetchMe,
  submitExtractFile,
  submitExtractStructured,
  type BatchProgress,
  type CurrentUser
} from '../api/archive'
import { canWriteArchives } from '../auth/access'

const router = useRouter()
const currentUser = ref<CurrentUser | null>(null)
const layer = ref<'private' | 'public'>('private')
const structuredText = ref('赵六 zhao@example.com')
const file = ref<File | null>(null)
const submittingStructured = ref(false)
const submittingFile = ref(false)
const error = ref('')
const success = ref('')
const batchId = ref('')
const progress = ref<BatchProgress | null>(null)
const canWritePublic = ref(false)

function onFile(event: Event) {
  const input = event.target as HTMLInputElement
  file.value = input.files && input.files[0] ? input.files[0] : null
}

function parseRecords(text: string): Array<Record<string, unknown>> {
  const trimmed = text.trim()
  if (!trimmed) {
    return []
  }
  if (trimmed.startsWith('[')) {
    const parsed = JSON.parse(trimmed) as unknown
    if (!Array.isArray(parsed)) {
      throw new Error('结构化记录必须是数组')
    }
    return parsed.map((item) => (typeof item === 'string' ? { text: item } : item as Record<string, unknown>))
  }
  return trimmed.split('\n').map((line) => line.trim()).filter(Boolean).map((line) => ({ text: line }))
}

async function poll(id: string) {
  for (let i = 0; i < 40; i++) {
    progress.value = await fetchExtractBatch(id)
    if (['completed', 'failed', 'pending_review', 'completed_with_errors'].includes(progress.value.status)) {
      return
    }
    await new Promise((resolve) => setTimeout(resolve, 150))
  }
}

async function submitStructured() {
  error.value = ''
  success.value = ''
  submittingStructured.value = true
  try {
    const result = await submitExtractStructured(parseRecords(structuredText.value), layer.value)
    batchId.value = result.batchId
    await poll(result.batchId)
    success.value = '已提交批次 ' + result.batchId
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingStructured.value = false
  }
}

async function submitFile() {
  if (!file.value) {
    return
  }
  error.value = ''
  success.value = ''
  submittingFile.value = true
  try {
    const result = await submitExtractFile(file.value, layer.value)
    batchId.value = result.batchId
    await poll(result.batchId)
    success.value = '已提交批次 ' + result.batchId
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingFile.value = false
  }
}

function handleError(ex: unknown) {
  if (ex instanceof ApiError && ex.status === 401) {
    router.push('/login')
    return
  }
  error.value = ex instanceof Error ? ex.message : '导入失败'
}

onMounted(async () => {
  try {
    currentUser.value = await fetchMe()
    canWritePublic.value = canWriteArchives(currentUser.value)
  } catch (ex) {
    handleError(ex)
  }
})
</script>
