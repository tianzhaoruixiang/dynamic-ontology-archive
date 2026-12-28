import { config } from '@vue/test-utils'
import Antd from 'ant-design-vue'
import PortalWrapper from 'ant-design-vue/lib/_util/PortalWrapper'

Object.defineProperty(window, 'matchMedia', {
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false
  })
})

config.global.plugins = [Antd]
// 弹窗留在挂载节点内，测试可以直接在组件里查找表单
const setupPortal = (PortalWrapper as any).setup
;(PortalWrapper as any).setup = (props: any, ctx: any) => {
  const render = setupPortal(props, ctx)
  return () => {
    const node = render()
    if (node && props.autoLock) return ctx.slots.default?.({ getOpenCount: () => 2, getContainer: () => document.body })
    return node
  }
}
