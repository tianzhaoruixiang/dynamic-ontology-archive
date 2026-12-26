<template>
  <div class="page-card">
    <h2>本体管理</h2>
    <p>新增本地扩展属性后发布，档案页刷新即可按新模式渲染，无需改前端代码。</p>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
    <a-alert v-if="success" type="success" :message="success" show-icon style="margin-bottom: 16px" />
    <a-form layout="vertical" style="max-width: 520px">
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
        <a-switch v-model:checked="form.multiValued" />
      </a-form-item>
      <a-space>
        <a-button type="primary" :loading="saving" @click="addProperty">新增属性</a-button>
        <a-button :loading="publishing" @click="publish">发布</a-button>
      </a-space>
    </a-form>
    <a-divider />
    <h3>当前已发布模式</h3>
    <a-table
      :columns="schemaColumns"
      :data-source="schema?.properties || []"
      :pagination="false"
      row-key="iri"
      size="small"
    />
  </div>
</template>
<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  addOntologyProperty,
  ApiError,
  fetchSchema,
  publishOntology,
  type UiSchema
} from '../api/archive'

const router = useRouter()
const schema = ref<UiSchema | null>(null)
const saving = ref(false)
const publishing = ref(false)
const error = ref('')
const success = ref('')
const form = reactive({
  type: 'Person',
  iri: 'https://archive.local/ontology/archive#riskLevel',
  label: '风险等级',
  valueType: 'string',
  multiValued: false
})

const typeOptions = [
  { value: 'Person', label: 'Person' },
  { value: 'Organization', label: 'Organization' }
]
const valueTypeOptions = ['string', 'number', 'date', 'boolean', 'object', 'url'].map((value) => ({
  value,
  label: value
}))
const schemaColumns = [
  { title: '显示名', dataIndex: 'label', key: 'label' },
  { title: 'IRI', dataIndex: 'iri', key: 'iri' },
  { title: '类型', dataIndex: 'valueType', key: 'valueType' },
  { title: '分组', dataIndex: 'group', key: 'group' }
]

async function loadSchema() {
  error.value = ''
  try {
    schema.value = await fetchSchema(form.type as 'Person' | 'Organization')
  } catch (ex) {
    if (ex instanceof ApiError && ex.status === 401) {
      await router.replace('/login')
      return
    }
    error.value = ex instanceof Error ? ex.message : '加载模式失败'
  }
}

async function addProperty() {
  saving.value = true
  error.value = ''
  success.value = ''
  try {
    await addOntologyProperty({ ...form })
    success.value = '属性已加入草稿，请发布后生效'
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '新增属性失败'
  } finally {
    saving.value = false
  }
}

async function publish() {
  publishing.value = true
  error.value = ''
  success.value = ''
  try {
    await publishOntology()
    success.value = '本体已发布'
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
