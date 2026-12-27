import { onBeforeUnmount, ref, watch } from 'vue'

/** 编辑器的忙碌状态，变化时通知页面 */
export function useEditorBusy(emit: (event: 'busy', value: boolean) => void) {
  const busy = ref(false)
  // 同步通知，页面才能赶在下一次点击和组件卸载之前更新
  watch(busy, (value) => emit('busy', value), { flush: 'sync' })
  // 卸载后发不出事件，保存途中被卸载时要提前复位页面的忙碌状态
  onBeforeUnmount(() => { busy.value = false })
  return busy
}
