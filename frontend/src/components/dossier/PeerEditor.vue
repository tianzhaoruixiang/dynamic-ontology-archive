<template>
  <EditorModal :title="kind === 'relations' ? '新增关系' : '新增通联'" :busy="busy" :disabled="disabled" :error="error" @save="save" @close="emit('close')">
    <a-form class="editor-form" layout="vertical" :disabled="busy" @finish="save">
      <a-form-item label="可见范围">
        <a-radio-group v-model:value="layer" :disabled="busy">
          <a-radio value="public" :disabled="!canWritePublic">公开</a-radio>
          <a-radio value="private">私有</a-radio>
        </a-radio-group>
      </a-form-item>
      <a-form-item label="对端人物" required data-item="peer" :extra="peerHint">
        <a-select
          v-model:value="peerIri"
          show-search
          allow-clear
          :options="peerOptions"
          :filter-option="false"
          :loading="searching"
          :not-found-content="searching ? '查找中…' : '没有找到人物'"
          placeholder="输入姓名查找人物"
          @search="onSearch"
          @change="onPick"
        />
      </a-form-item>
      <template v-if="kind === 'relations'">
        <a-form-item label="关系类型" data-item="type">
          <a-select v-model:value="type" :options="relationTypes" />
        </a-form-item>
        <a-form-item v-if="type === 'superior'" label="当前人物是" data-item="relation-direction">
          <a-radio-group v-model:value="relationDirection" option-type="button" :options="relationDirections" />
        </a-form-item>
      </template>
      <template v-else>
        <a-form-item label="渠道" data-item="channel">
          <a-select v-model:value="channel" :options="channels" />
        </a-form-item>
        <a-form-item label="发生时间" required data-item="occurredAt">
          <a-date-picker
            :value="occurredAt || undefined"
            :show-time="{ format: 'HH:mm' }"
            format="YYYY-MM-DD HH:mm"
            value-format="YYYY-MM-DDTHH:mm"
            placeholder="请选择时间"
            style="width: 100%"
            @update:value="occurredAt = $event ? String($event) : ''"
          />
        </a-form-item>
        <a-form-item label="方向" data-item="direction">
          <a-select v-model:value="direction" :options="directionOptions" />
        </a-form-item>
        <a-form-item :label="channel === 'call' ? '时长（秒）' : '篇幅'" data-item="amount">
          <a-input-number
            :value="amount ?? ''"
            string-mode
            style="width: 100%"
            @update:value="amount = $event == null || $event === '' ? undefined : String($event)"
          />
        </a-form-item>
      </template>
    </a-form>
  </EditorModal>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  addCommunication, addRelation, searchArchives, type ArchiveListItem, type Layer
} from '../../api/archive'
import { channels, directionLabel } from '../../dossier/communication'
import { asItems } from '../../dossier/overlay'
import { IRI } from '../../dossier/sections'
import { useEditorBusy } from '../../dossier/useEditorBusy'
import EditorModal from './EditorModal.vue'

const props = defineProps<{
  iri: string
  kind: 'relations' | 'communications'
  canWritePublic: boolean
  /** 页面上有其他写入正在进行，暂时不能保存 */
  disabled?: boolean
}>()
const emit = defineEmits<{ saved: []; close: []; busy: [value: boolean] }>()

const relationTypes = [
  { value: 'family', label: '亲属' },
  { value: 'colleague', label: '同事' },
  { value: 'classmate', label: '同学' },
  { value: 'superior', label: '上下级' },
  { value: 'associate', label: '其他关联' }
]
const relationDirections = [{ value: 'superior', label: '上级' }, { value: 'subordinate', label: '下级' }]
const directions = ['outbound', 'inbound', 'unknown']
const layer = ref<Layer>(props.canWritePublic ? 'public' : 'private')
const keyword = ref('')
const peers = ref<ArchiveListItem[]>([])
const notFound = ref(false)
const hasMore = ref(false)
const searching = ref(false)
const peerIri = ref<string | undefined>()
const type = ref('colleague')
const relationDirection = ref('superior')
const channel = ref('call')
const occurredAt = ref('')
const direction = ref('outbound')
const amount = ref<string | undefined>()
const busy = useEditorBusy(emit)
const error = ref('')
let lastSearch = 0
let shownKeyword = ''
let timer: ReturnType<typeof setTimeout> | undefined

const directionOptions = computed(() => directions.map((value) => ({ value, label: directionLabel(channel.value, value) })))
const peerHint = computed(() =>
  notFound.value ? '没有找到人物' : hasMore.value ? '结果较多，请输入更完整的姓名' : undefined)

// 允许同名建档，选项要带上能区分的信息，避免写到别人的档案里
const peerOptions = computed(() => {
  const rows = peers.value.map((peer) => ({ value: peer.iri, label: describe(peer) }))
  return rows.map(({ value, label }) => ({
    value,
    label: rows.filter((item) => item.label === label).length > 1
      ? `${label} · ${value.slice(value.lastIndexOf('/') + 1).slice(0, 8)}`
      : label
  }))
})

function describe(peer: ArchiveListItem) {
  const details = [IRI.birthDate, IRI.jobTitle]
    .map((iri) => asItems(peer.publicValues?.[iri]).join('、'))
    .filter(Boolean)
  return (peer.displayName || peer.iri) + (details.length ? `（${details.join('，')}）` : '')
}

function cancelSearch() {
  clearTimeout(timer)
  timer = undefined
  lastSearch++
  searching.value = false
}

function onSearch(value: string) {
  cancelSearch()
  const next = value.trim()
  if (next === shownKeyword) return
  searching.value = true
  timer = setTimeout(() => {
    timer = undefined
    keyword.value = next
    search()
  }, 250)
}

function onPick() {
  cancelSearch()
}

async function search() {
  const current = ++lastSearch
  error.value = ''
  notFound.value = false
  hasMore.value = false
  searching.value = true
  const q = keyword.value
  try {
    const page = await searchArchives({ type: 'Person', q: q || undefined, page: 1, size: 20 })
    // 请求可能乱序返回，只采用最后一次搜索的结果
    if (current !== lastSearch) return
    shownKeyword = q
    peers.value = page.items.filter((item) => item.iri !== props.iri)
    notFound.value = !peers.value.length
    hasMore.value = page.total > page.items.length
    if (!peers.value.some((item) => item.iri === peerIri.value)) {
      peerIri.value = undefined
    }
  } catch (ex) {
    if (current !== lastSearch) return
    error.value = ex instanceof Error ? ex.message : '查找人物失败'
  } finally {
    if (current === lastSearch) searching.value = false
  }
}

function amountValid() {
  return amount.value === undefined || amount.value === '' || /^\d+$/.test(amount.value)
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
  cancelSearch()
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
      const measure = amount.value === undefined || amount.value === ''
        ? {}
        : { [channel.value === 'call' ? 'durationSeconds' : 'size']: Number(amount.value) }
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
onBeforeUnmount(cancelSearch)
</script>
