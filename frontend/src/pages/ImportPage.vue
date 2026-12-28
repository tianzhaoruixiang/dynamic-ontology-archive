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
        <a-radio value="private">私有</a-radio>
        <a-radio value="public" :disabled="!canWritePublic">公开</a-radio>
      </a-radio-group>
    </div>
    <div class="import-grid">
      <section class="home-panel">
        <h2>结构化记录</h2>
        <p class="page-lead">上传 CSV 或 Excel。提交后立即受理，成败请在导入任务列表中查看。</p>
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
      <section class="home-panel">
        <h2>SQL 文件</h2>
        <p class="page-lead">只解析人物 INSERT，不执行上传的 SQL。按字段直接生成人物和机构档案，不调用抽取专家。</p>
        <label class="file-drop">
          <input ref="sqlInput" type="file" accept=".sql,application/sql" @change="onSqlFile" />
          <strong>{{ sqlFile ? sqlFile.name : '选择 SQL 文件' }}</strong>
          <span class="muted">支持 Navicat 或 MySQL 导出的人物档案 INSERT 转储</span>
        </label>
        <a-button :loading="submittingSql" style="margin-top: 16px" @click="submitSql">提交 SQL 文件</a-button>
      </section>
    </div>
    <section class="home-panel" style="margin-top: 16px">
      <h2>导入任务列表</h2>
      <p class="page-lead">提交成功只表示任务已受理。处理中、成功或失败会在这里更新。</p>
      <p v-if="!tasks.length" class="muted">暂无导入任务</p>
      <div v-else class="task-list">
        <article v-for="task in tasks" :key="task.batchId" class="task-row">
          <div>
            <strong>{{ task.filename || (task.kind === 'unstructured' ? '未命名文件' : '结构化表格') }}</strong>
            <p class="muted">批次号：{{ task.batchId }}</p>
          </div>
          <div class="task-meta">
            <span>{{ statusLabel(task.status) }}</span>
            <span>成功 {{ task.success }}</span>
            <span>失败 {{ task.failed }}</span>
            <span>待审核 {{ task.pendingReview }}</span>
            <span>合计 {{ task.total }}</span>
            <span v-if="task.failed > 0 && task.error">{{ task.error }}</span>
          </div>
          <a-button
            v-if="task.failed > 0"
            :loading="retryingId === task.batchId"
            @click="retryFailed(task.batchId)"
          >重试失败项</a-button>
        </article>
      </div>
    </section>
  </div>
</template>
<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import GovernanceNav from '../components/GovernanceNav.vue'
import {
  ApiError,
  fetchMe,
  listExtractBatches,
  retryExtractBatch,
  submitExtractFile,
  submitExtractSql,
  submitExtractTabular,
  type BatchTask,
  type CurrentUser
} from '../api/archive'
import { canWriteArchives } from '../auth/access'

const TERMINAL = ['completed', 'failed', 'pending_review', 'completed_with_errors']

const router = useRouter()
const currentUser = ref<CurrentUser | null>(null)
const layer = ref<'private' | 'public'>('private')
const file = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const tabularFile = ref<File | null>(null)
const tabularInput = ref<HTMLInputElement | null>(null)
const submittingTabular = ref(false)
const sqlFile = ref<File | null>(null)
const sqlInput = ref<HTMLInputElement | null>(null)
const submittingSql = ref(false)
const submittingFile = ref(false)
const retryingId = ref('')
const error = ref('')
const success = ref('')
const tasks = ref<BatchTask[]>([])
const canWritePublic = ref(false)
let pollTimer: ReturnType<typeof setTimeout> | null = null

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

function onSqlFile(event: Event) {
  const input = event.target as HTMLInputElement
  sqlFile.value = input.files && input.files[0] ? input.files[0] : null
  if (sqlFile.value) {
    error.value = ''
  }
}

function openFilePicker() {
  fileInput.value?.click()
}

function openTabularPicker() {
  tabularInput.value?.click()
}

function statusLabel(status: string) {
  const labels: Record<string, string> = {
    queued: '排队中',
    running: '处理中',
    completed: '成功',
    failed: '失败',
    pending_review: '待审核',
    completed_with_errors: '部分失败'
  }
  return labels[status] ? `${labels[status]}（${status}）` : status
}

function hasOpenTask() {
  return tasks.value.some((task) => !TERMINAL.includes(task.status))
}

function stopPolling() {
  if (pollTimer != null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function schedulePoll() {
  stopPolling()
  if (!hasOpenTask()) {
    return
  }
  pollTimer = setTimeout(async () => {
    await refreshTasks()
  }, 1000)
}

async function refreshTasks() {
  try {
    tasks.value = await listExtractBatches()
    schedulePoll()
  } catch (ex) {
    handleError(ex)
    if (!(ex instanceof ApiError && ex.status === 401)) {
      schedulePoll()
    }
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
    success.value = '导入已提交 ' + result.batchId
    await refreshTasks()
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingTabular.value = false
  }
}

async function submitSql() {
  if (!sqlFile.value) {
    error.value = '请先选择 SQL 文件'
    success.value = ''
    sqlInput.value?.click()
    return
  }
  if (!sqlFile.value.name.toLowerCase().endsWith('.sql')) {
    error.value = '请上传 .sql 文件'
    success.value = ''
    return
  }
  error.value = ''
  success.value = ''
  submittingSql.value = true
  try {
    const result = await submitExtractSql(sqlFile.value, layer.value)
    success.value = '导入已提交 ' + result.batchId
    await refreshTasks()
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingSql.value = false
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
    success.value = '导入已提交 ' + result.batchId
    await refreshTasks()
  } catch (ex) {
    handleError(ex)
  } finally {
    submittingFile.value = false
  }
}

async function retryFailed(batchId: string) {
  error.value = ''
  success.value = ''
  retryingId.value = batchId
  try {
    const result = await retryExtractBatch(batchId)
    success.value = '已重试批次 ' + result.batchId
    await refreshTasks()
  } catch (ex) {
    handleError(ex)
  } finally {
    retryingId.value = ''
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
    await refreshTasks()
  } catch (ex) {
    handleError(ex)
  }
})

onUnmounted(() => {
  stopPolling()
})
</script>
