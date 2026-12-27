<template>
  <form class="dossier-editor" @submit.prevent="save">
    <h4>{{ kind === 'relations' ? '新增关系' : '新增通联' }}</h4>
    <a-radio-group v-model:value="layer" :disabled="busy">
      <a-radio value="public" :disabled="!canWritePublic">公开层</a-radio>
      <a-radio value="private">私有补充层</a-radio>
    </a-radio-group>
    <label><span>查找人物</span>
      <input v-model="keyword" data-field="keyword" :disabled="busy" placeholder="输入姓名后回车" @keydown.enter="onEnter" />
    </label>
    <label><span>对端人物<em> *</em></span>
      <select v-model="peerIri" data-field="peer" :disabled="busy">
        <option value="">请选择</option>
        <option v-for="peer in peerOptions" :key="peer.iri" :value="peer.iri">{{ peer.label }}</option>
      </select>
    </label>
    <p v-if="notFound" class="muted">没有找到人物</p>
    <p v-if="hasMore" class="muted">结果较多，请输入更完整的姓名</p>
    <template v-if="kind === 'relations'">
      <label><span>关系类型</span>
        <select v-model="type" data-field="type" :disabled="busy">
          <option value="family">亲属</option>
          <option value="colleague">同事</option>
          <option value="classmate">同学</option>
          <option value="superior">上下级</option>
          <option value="associate">其他关联</option>
        </select>
      </label>
      <label v-if="type === 'superior'"><span>当前人物是</span>
        <select v-model="relationDirection" data-field="relation-direction" :disabled="busy">
          <option value="superior">上级</option>
          <option value="subordinate">下级</option>
        </select>
      </label>
    </template>
    <template v-else>
      <label><span>渠道</span>
        <select v-model="channel" data-field="channel" :disabled="busy">
          <option v-for="item in channels" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label><span>发生时间<em> *</em></span>
        <input v-model="occurredAt" data-field="occurredAt" :disabled="busy" type="datetime-local" />
      </label>
      <label><span>方向</span>
        <select v-model="direction" data-field="direction" :disabled="busy">
          <option v-for="item in directions" :key="item" :value="item">{{ directionLabel(channel, item) }}</option>
        </select>
      </label>
      <label><span>{{ channel === 'call' ? '时长（秒）' : '篇幅' }}</span>
        <input ref="amountInput" v-model="amount" data-field="amount" :disabled="busy" type="number" min="0" step="1" />
      </label>
    </template>
    <p v-if="error" class="record-error">{{ error }}</p>
    <a-space>
      <a-button data-test="save" type="primary" :loading="busy" :disabled="disabled" @click="save">保存</a-button>
      <a-button :disabled="busy" @click="emit('close')">取消</a-button>
    </a-space>
  </form>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  addCommunication, addRelation, searchArchives, type ArchiveListItem, type Layer
} from '../../api/archive'
import { channels, directionLabel } from '../../dossier/communication'
import { asItems } from '../../dossier/overlay'
import { IRI } from '../../dossier/sections'
import { useEditorBusy } from '../../dossier/useEditorBusy'

const props = defineProps<{
  iri: string
  kind: 'relations' | 'communications'
  canWritePublic: boolean
  /** 页面上有其他写入正在进行，暂时不能保存 */
  disabled?: boolean
}>()
const emit = defineEmits<{ saved: []; close: []; busy: [value: boolean] }>()

const directions = ['outbound', 'inbound', 'unknown']
const layer = ref<Layer>(props.canWritePublic ? 'public' : 'private')
const keyword = ref('')
const peers = ref<ArchiveListItem[]>([])
const notFound = ref(false)
const hasMore = ref(false)
const peerIri = ref('')
const type = ref('colleague')
const relationDirection = ref('superior')
const channel = ref('call')
const occurredAt = ref('')
const direction = ref('outbound')
const amount = ref<string | number>('')
const amountInput = ref<HTMLInputElement>()
const busy = useEditorBusy(emit)
const error = ref('')
let lastSearch = 0

// 允许同名建档，选项要带上能区分的信息，避免写到别人的档案里
const peerOptions = computed(() => {
  const rows = peers.value.map((peer) => ({ iri: peer.iri, label: describe(peer) }))
  return rows.map(({ iri, label }) => ({
    iri,
    label: rows.filter((item) => item.label === label).length > 1
      ? `${label} · ${iri.slice(iri.lastIndexOf('/') + 1).slice(0, 8)}`
      : label
  }))
})

function describe(peer: ArchiveListItem) {
  const details = [IRI.birthDate, IRI.jobTitle]
    .map((iri) => asItems(peer.publicValues?.[iri]).join('、'))
    .filter(Boolean)
  return (peer.displayName || peer.iri) + (details.length ? `（${details.join('，')}）` : '')
}

function onEnter(event: KeyboardEvent) {
  // 输入法组字时的回车用于确认文字；Safari 此时 isComposing 已为 false，只能靠 229 识别
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  search()
}

async function search() {
  const current = ++lastSearch
  error.value = ''
  notFound.value = false
  hasMore.value = false
  try {
    const page = await searchArchives({ type: 'Person', q: keyword.value.trim() || undefined, page: 1, size: 20 })
    // 请求可能乱序返回，只采用最后一次搜索的结果
    if (current !== lastSearch) return
    peers.value = page.items.filter((item) => item.iri !== props.iri)
    notFound.value = !peers.value.length
    hasMore.value = page.total > page.items.length
    if (!peers.value.some((item) => item.iri === peerIri.value)) {
      peerIri.value = ''
    }
  } catch (ex) {
    if (current !== lastSearch) return
    error.value = ex instanceof Error ? ex.message : '查找人物失败'
  }
}

function amountValid() {
  // 内容无效时浏览器给出空字符串，不能当作没填
  if (amountInput.value?.validity.badInput) return false
  return amount.value === '' || (Number.isInteger(Number(amount.value)) && Number(amount.value) >= 0)
}

async function save() {
  if (busy.value || props.disabled) return
  error.value = ''
  if (!peerIri.value) {
    error.value = '请选择对端人物'
    return
  }
  if (props.kind === 'communications' && !occurredAt.value) {
    error.value = '请填写发生时间'
    return
  }
  if (props.kind === 'communications' && !amountValid()) {
    error.value = `${channel.value === 'call' ? '时长' : '篇幅'}须为非负整数`
    return
  }
  // 作废未返回的搜索，避免保存失败后已选的人物被清空
  lastSearch++
  busy.value = true
  try {
    if (props.kind === 'relations') {
      await addRelation(props.iri, {
        peerIri: peerIri.value,
        type: type.value,
        ...(type.value === 'superior' ? { direction: relationDirection.value } : {}),
        layer: layer.value
      })
    } else {
      const measure = amount.value === '' ? {} : { [channel.value === 'call' ? 'durationSeconds' : 'size']: Number(amount.value) }
      await addCommunication(props.iri, {
        peerIri: peerIri.value,
        channel: channel.value,
        occurredAt: new Date(occurredAt.value).toISOString(),
        direction: direction.value,
        ...measure,
        layer: layer.value
      })
    }
    emit('saved')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    busy.value = false
  }
}

onMounted(search)
</script>
