<template>
  <div class="page-card">
    <GovernanceNav show-back />
    <div class="page-hero">
      <div>
        <h1>本体管理</h1>
        <p class="page-lead">新增本地扩展属性后发布，档案页刷新即可按新模式渲染，无需改前端代码。</p>
      </div>
      <a-space>
        <a-select v-model:value="form.type" :options="typeOptions" aria-label="类型" style="width: 160px" />
        <a-button type="primary" @click="openAdd">新增属性</a-button>
        <a-button :loading="publishing" @click="publish">发布</a-button>
      </a-space>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <div style="margin-bottom: 20px">
      <section class="home-panel">
        <h2>本体建议</h2>
        <a-form layout="vertical">
          <a-form-item label="本体建议原文">
            <a-textarea v-model:value="suggestSource" :rows="5" placeholder="粘贴未对齐原文，专家只返回建议，不会发布本体" />
          </a-form-item>
          <a-button :loading="suggesting" @click="suggest">获取本体建议</a-button>
          <ul v-if="suggestions.length" style="margin-top: 12px">
            <li v-for="item in suggestions" :key="item.iri + item.label">
              {{ item.action }} {{ item.type }} {{ item.label }}（{{ item.iri }}）：{{ item.reason }}
            </li>
          </ul>
        </a-form>
      </section>
    </div>
    <EditorModal v-if="addOpen" title="新增本地属性" save-text="新增" :busy="saving" :error="addError" @save="addProperty" @close="addOpen = false">
        <a-form class="editor-form" layout="vertical" :disabled="saving">
          <a-form-item label="类型">
            <a-select v-model:value="form.type" :options="typeOptions" />
          </a-form-item>
          <a-form-item label="属性 IRI">
            <a-input v-model:value="form.iri" placeholder="https://archive.local/ontology/archive#riskLevel" />
          </a-form-item>
          <a-form-item label="显示名">
            <a-input v-model:value="form.label" placeholder="风险等级" />
          </a-form-item>
          <a-form-item label="值类型">
            <a-select v-model:value="form.valueType" :options="valueTypeOptions" />
          </a-form-item>
          <a-form-item label="多值">
            <a-switch v-model:checked="form.multiValued" disabled />
          </a-form-item>
        </a-form>
    </EditorModal>
    <h3>抽取提出的属性建议</h3>
    <p class="page-lead">抽取专家提出的清单外属性先进入草稿。确认后请发布；驳回后对应待发布事实作废。发布前档案页不会展示这些值。</p>
    <a-table
      :columns="proposalColumns"
      :data-source="proposals"
      :pagination="false"
      row-key="iri"
      size="small"
      style="margin-bottom: 16px"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'label'">
          <a-input v-model:value="record.label" size="small" :disabled="record.status !== 'draft'" />
        </template>
        <template v-else-if="column.key === 'valueType'">
          <a-select
            v-model:value="record.valueType"
            :options="valueTypeOptions"
            size="small"
            style="min-width: 96px"
            :disabled="record.status !== 'draft'"
          />
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-space>
            <a-button
              size="small"
              :disabled="record.status !== 'draft'"
              :loading="updatingProposalIri === record.iri"
              @click="saveProposal(record)"
            >
              保存
            </a-button>
            <a-button
              size="small"
              danger
              :disabled="record.status !== 'draft'"
              :loading="rejectingIri === record.iri"
              @click="rejectProposal(record)"
            >
              驳回
            </a-button>
          </a-space>
        </template>
      </template>
    </a-table>
    <h3>待发布事实</h3>
    <a-table
      :columns="pendingColumns"
      :data-source="pendingFacts"
      :pagination="false"
      row-key="id"
      size="small"
      style="margin-bottom: 20px"
    />
    <h3>当前已发布模式</h3>
    <a-table
      :columns="schemaColumns"
      :data-source="schema?.properties || []"
      :pagination="false"
      row-key="iri"
      size="small"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'label'">
          <a-input v-model:value="record.label" size="small" />
        </template>
        <template v-else-if="column.key === 'description'">
          <a-input v-model:value="record.description" size="small" />
        </template>
        <template v-else-if="column.key === 'group'">
          <a-input v-model:value="record.group" size="small" />
        </template>
        <template v-else-if="column.key === 'order'">
          <a-input-number v-model:value="record.order" size="small" :min="0" />
        </template>
        <template v-else-if="column.key === 'showInDetail'">
          <a-switch v-model:checked="record.showInDetail" size="small" />
        </template>
        <template v-else-if="column.key === 'showInList'">
          <a-switch v-model:checked="record.showInList" size="small" />
        </template>
        <template v-else-if="column.key === 'searchable'">
          <a-switch v-model:checked="record.searchable" size="small" />
        </template>
        <template v-else-if="column.key === 'multiValued'">
          <a-switch
            v-model:checked="record.multiValued"
            size="small"
            disabled
          />
        </template>
        <template v-else-if="column.key === 'required'">
          <a-switch
            v-model:checked="record.required"
            size="small"
            :disabled="!isLocalProperty(record.iri)"
          />
        </template>
        <template v-else-if="column.key === 'valueType'">
          <a-select
            v-if="isLocalProperty(record.iri) && record.valueType !== 'record'"
            v-model:value="record.valueType"
            :options="valueTypeOptions"
            size="small"
            style="min-width: 96px"
          />
          <span v-else>{{ record.valueType }}</span>
        </template>
        <template v-else-if="column.key === 'deprecated'">
          {{ record.deprecated ? '是' : '否' }}
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-space>
            <a-button size="small" :loading="updatingIri === record.iri" @click="saveDisplay(record)">保存展示</a-button>
            <a-button
              size="small"
              danger
              :disabled="record.deprecated || !isLocalProperty(record.iri)"
              :loading="deprecatingIri === record.iri"
              @click="deprecate(record)"
            >
              停用
            </a-button>
          </a-space>
        </template>
      </template>
    </a-table>
    <p style="margin-top: 12px">修改显示名、分组、排序或展示开关后请发布，停用同样在发布后进入编辑模式。</p>
  </div>
</template>
<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import GovernanceNav from '../components/GovernanceNav.vue'
import EditorModal from '../components/dossier/EditorModal.vue'
import {
  addOntologyProperty,
  ApiError,
  deprecateOntologyProperty,
  fetchSchema,
  listOntologyProposals,
  listPendingFacts,
  publishOntology,
  rejectOntologyProposal,
  updateOntologyProposal,
  suggestOntology,
  updateOntologyProperty,
  type OntologyProposal,
  type OntologySuggestion,
  type PendingFact,
  type UiProperty,
  type UiSchema
} from '../api/archive'

const router = useRouter()
const schema = ref<UiSchema | null>(null)
const saving = ref(false)
const addOpen = ref(false)
const addError = ref('')
const publishing = ref(false)
const updatingIri = ref('')
const deprecatingIri = ref('')
const suggesting = ref(false)
const suggestSource = ref('')
const suggestions = ref<OntologySuggestion[]>([])
const proposals = ref<OntologyProposal[]>([])
const pendingFacts = ref<PendingFact[]>([])
const rejectingIri = ref('')
const updatingProposalIri = ref('')
const error = ref('')
const success = ref('')
const form = reactive({
  type: 'Person',
  iri: 'https://archive.local/ontology/archive#riskLevel',
  label: '风险等级',
  valueType: 'string',
  multiValued: true
})

const typeOptions = [
  { value: 'Person', label: 'Person' },
  { value: 'Organization', label: 'Organization' }
]
const valueTypeOptions = ['string', 'number', 'date', 'boolean', 'object', 'url'].map((value) => ({
  value,
  label: value
}))
const proposalColumns = [
  { title: '显示名', dataIndex: 'label', key: 'label' },
  { title: 'IRI', dataIndex: 'iri', key: 'iri' },
  { title: '类型', dataIndex: 'subjectType', key: 'subjectType' },
  { title: '值类型', dataIndex: 'valueType', key: 'valueType' },
  { title: '状态', dataIndex: 'status', key: 'status' },
  { title: '依据', dataIndex: 'evidence', key: 'evidence' },
  { title: '操作', key: 'actions' }
]
const pendingColumns = [
  { title: '主体', dataIndex: 'subjectIri', key: 'subjectIri' },
  { title: '属性', dataIndex: 'propertyIri', key: 'propertyIri' },
  { title: '值', dataIndex: 'value', key: 'value' },
  { title: '层', dataIndex: 'layer', key: 'layer' },
  { title: '置信度', dataIndex: 'confidence', key: 'confidence' }
]
const schemaColumns = [
  { title: '显示名', dataIndex: 'label', key: 'label' },
  { title: '说明', dataIndex: 'description', key: 'description' },
  { title: 'IRI', dataIndex: 'iri', key: 'iri' },
  { title: '类型', dataIndex: 'valueType', key: 'valueType' },
  { title: '分组', dataIndex: 'group', key: 'group' },
  { title: '排序', dataIndex: 'order', key: 'order' },
  { title: '详情', dataIndex: 'showInDetail', key: 'showInDetail' },
  { title: '列表', dataIndex: 'showInList', key: 'showInList' },
  { title: '检索', dataIndex: 'searchable', key: 'searchable' },
  { title: '多值', dataIndex: 'multiValued', key: 'multiValued' },
  { title: '必填', dataIndex: 'required', key: 'required' },
  { title: '停用', dataIndex: 'deprecated', key: 'deprecated' },
  { title: '操作', key: 'actions' }
]

function isLocalProperty(iri: string): boolean {
  return iri.startsWith('https://archive.local/ontology/archive#')
}

async function loadSchema() {
  error.value = ''
  try {
    schema.value = await fetchSchema(form.type as 'Person' | 'Organization')
    const proposalRows = await listOntologyProposals()
    proposals.value = Array.isArray(proposalRows) ? proposalRows : []
    const factRows = await listPendingFacts()
    pendingFacts.value = Array.isArray(factRows) ? factRows : []
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载模式失败'
  }
}

function openAdd() {
  addError.value = ''
  addOpen.value = true
}

async function addProperty() {
  if (saving.value) return
  saving.value = true
  addError.value = ''
  error.value = ''
  success.value = ''
  try {
    await addOntologyProperty({ ...form })
    addOpen.value = false
    success.value = '属性已加入草稿，请发布后生效'
  } catch (ex) {
    addError.value = ex instanceof Error ? ex.message : '新增属性失败'
  } finally {
    saving.value = false
  }
}

async function saveDisplay(record: UiProperty) {
  updatingIri.value = record.iri
  error.value = ''
  success.value = ''
  try {
    await updateOntologyProperty({
      iri: record.iri,
      label: record.label,
      description: record.description,
      group: record.group,
      order: record.order,
      showInDetail: record.showInDetail,
      showInList: record.showInList,
      searchable: record.searchable,
      ...(isLocalProperty(record.iri)
        ? { multiValued: record.multiValued, required: record.required, valueType: record.valueType }
        : {})
    })
    success.value = '展示信息已加入草稿，请发布后生效'
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '修改展示信息失败'
  } finally {
    updatingIri.value = ''
  }
}

async function deprecate(record: UiProperty) {
  deprecatingIri.value = record.iri
  error.value = ''
  success.value = ''
  try {
    await deprecateOntologyProperty(record.iri)
    success.value = '属性已标记停用，请发布后生效'
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '停用失败'
  } finally {
    deprecatingIri.value = ''
  }
}

async function suggest() {
  suggesting.value = true
  error.value = ''
  success.value = ''
  try {
    const result = await suggestOntology(suggestSource.value)
    suggestions.value = result.suggestions || []
    success.value = result.published ? '本体已发布' : '已返回本体建议，尚未发布'
  } catch (ex) {
    suggestions.value = []
    error.value = ex instanceof Error ? ex.message : '本体建议失败，可继续人工维护'
  } finally {
    suggesting.value = false
  }
}

async function saveProposal(record: OntologyProposal) {
  updatingProposalIri.value = record.iri
  error.value = ''
  success.value = ''
  try {
    await updateOntologyProposal(record.iri, record.label, record.valueType)
    success.value = '属性建议已更新，请发布后生效'
    await loadSchema()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '更新建议失败'
  } finally {
    updatingProposalIri.value = ''
  }
}

async function rejectProposal(record: OntologyProposal) {
  rejectingIri.value = record.iri
  error.value = ''
  success.value = ''
  try {
    await rejectOntologyProposal(record.iri, '管理员驳回')
    success.value = '属性建议已驳回，对应待发布事实已作废'
    await loadSchema()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '驳回失败'
  } finally {
    rejectingIri.value = ''
  }
}

async function publish() {
  publishing.value = true
  error.value = ''
  success.value = ''
  try {
    const result = await publishOntology()
    success.value = result.promoted ? `本体已发布，已转正 ${result.promoted} 条待发布事实` : '本体已发布'
    await loadSchema()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '发布失败'
  } finally {
    publishing.value = false
  }
}

onMounted(loadSchema)
watch(() => form.type, loadSchema)
</script>
