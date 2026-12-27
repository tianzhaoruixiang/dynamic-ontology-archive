<template>
  <div class="page-card">
    <GovernanceNav show-back />
    <div class="page-hero">
      <div>
        <h1>导入抽取</h1>
        <p class="page-lead">结构化导入优先调用千寻抽取专家；未配置专家时改由 DeepSeek 大模型抽取。非结构化材料仍需导入专家。高置信度且对齐唯一时自动入库，其余进入审核。</p>
      </div>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <div class="filter-bar">
      <span>写入层</span>
      <a-radio-group v-model:value="layer">
        <a-radio value="private">私有补充层</a-radio>
        <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      </a-radio-group>
    </div>
    <div class="import-grid">
      <section class="home-panel">
        <h2>结构化记录</h2>
        <p class="page-lead">上传 CSV 或 Excel，也可以粘贴文本或 JSON。提交后对齐人物与机构。</p>
        <label class="file-drop">
          <input
            ref="tabularInput"
            type="file"
            accept=".csv,.xlsx,.xls,text/csv,application/vnd.ms-excel,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            @change="onTabularFile"
          />
          <strong>{{ tabularFile ? tabularFile.name : '选择 CSV 或 Excel 文件' }}</strong>
          <span class="muted">首行作为表头，每一行生成一条结构化记录</span>
        </label>
        <a-button :loading="submittingTabular" style="margin-top: 16px" @click="submitTabular">提交表格文件</a-button>
        <a-textarea
          v-model:value="structuredText"
          :rows="6"
          style="margin-top: 16px"
          placeholder='每行一条文本，或 JSON 数组，例如 [{"text":"赵六 zhao@example.com"}]'
        />
        <a-button type="primary" :loading="submittingStructured" style="margin-top: 16px" @click="submitStructured">提交结构化导入</a-button>
      </section>
      <section class="home-panel">
        <h2>非结构化文件</h2>
        <p class="page-lead">上传简历、纪要或其他材料。文件同样走抽取专家，不在前端本地解析。</p>
        <label class="file-drop">
          <input ref="fileInput" type="file" @change="onFile" />
          <strong>{{ file ? file.name : '选择要抽取的文件' }}</strong>
          <span class="muted">点击选择简历、纪要或其他材料</span>
        </label>
        <a-button :loading="submittingFile" style="margin-top: 16px" @click="submitFile">提交文件导入</a-button>
      </section>
    </div>
    <section v-if="batchId" class="home-panel" style="margin-top: 16px">
      <h2>批次进度</h2>
      <p>批次号：{{ batchId }}</p>
      <div v-if="progress" class="stat-grid">
        <div class="stat-card"><strong>{{ progress.status }}</strong><span>状态</span></div>
        <div class="stat-card"><strong>{{ progress.success }}</strong><span>成功</span></div>
        <div class="stat-card"><strong>{{ progress.failed }}</strong><span>失败</span></div>
        <div class="stat-card"><strong>{{ progress.pendingReview }}</strong><span>待审核</span></div>
      </div>
      <p v-if="progress">合计 {{ progress.total }}</p>
      <a-button
        v-if="progress && progress.failed > 0"
        :loading="retrying"
        @click="retryFailed"
      >重试失败项</a-button>
    </section>
  </div>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import GovernanceNav from '../components/GovernanceNav.vue'
import {
  ApiError,
  fetchExtractBatch,
  fetchMe,
  retryExtractBatch,
  submitExtractFile,
  submitExtractStructured,
  submitExtractTabular,
  type BatchProgress,
  type CurrentUser
} from '../api/archive'
import { canWriteArchives } from '../auth/access'

const router = useRouter()
const currentUser = ref<CurrentUser | null>(null)
const layer = ref<'private' | 'public'>('private')
const structuredText = ref('赵六 zhao@example.com')
const file = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const tabularFile = ref<File | null>(null)
const tabularInput = ref<HTMLInputElement | null>(null)
const submittingStructured = ref(false)
const submittingTabular = ref(false)
const submittingFile = ref(false)
const retrying = ref(false)
const error = ref('')
const success = ref('')
const batchId = ref('')
const progress = ref<BatchProgress | null>(null)
const canWritePublic = ref(false)

function onFile(event: Event) {
  const input = event.target as HTMLInputElement
  file.value = input.files && input.files[0] ? input.files[0] : null
  if (file.value) {
    error.value = ''
  }
}

function onTabularFile(event: Event) {
  const input = event.target as HTMLInputElement
  tabularFile.value = input.files && input.files[0] ? input.files[0] : null
  if (tabularFile.value) {
    error.value = ''
  }
}

function openFilePicker() {
  fileInput.value?.click()
}

function openTabularPicker() {
  tabularInput.value?.click()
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
  while (true) {
    progress.value = await fetchExtractBatch(id)
    if (['completed', 'failed', 'pending_review', 'completed_with_errors'].includes(progress.value.status)) {
      return
    }
    await new Promise((resolve) => setTimeout(resolve, 300))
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

async function submitTabular() {
  if (!tabularFile.value) {
    error.value = '请先选择 CSV 或 Excel 文件'
    success.value = ''
    openTabularPicker()
    return
  }
  error.value = ''
  success.value = ''
  submittingTabular.value = true
  try {
    const result = await submitExtractTabular(tabularFile.value, layer.value)
    batchId.value = result.batchId
    await poll(result.batchId)
    success.value = '已提交批次 ' + result.batchId
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingTabular.value = false
  }
}

async function submitFile() {
  if (!file.value) {
    error.value = '请先选择要抽取的文件'
    success.value = ''
    openFilePicker()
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

async function retryFailed() {
  if (!batchId.value) {
    return
  }
  error.value = ''
  success.value = ''
  retrying.value = true
  try {
    const result = await retryExtractBatch(batchId.value)
    batchId.value = result.batchId
    await poll(result.batchId)
    success.value = '已重试批次 ' + result.batchId
  } catch (ex) {
    handleError(ex)
  } finally {
    retrying.value = false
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
