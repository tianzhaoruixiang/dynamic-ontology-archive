import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import GovernanceNav from './GovernanceNav.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/persons', component: { template: '<div>persons</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } }
    ]
  })
}

test('governance nav hides review and ontology entries without permission', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 2,
          loginName: 'zhangsan',
          trueName: '张三',
          departmentId: 10001,
          roles: ['DEV'],
          permissions: ['archive:read']
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/tags')
  await router.isReady()
  const wrapper = mount(GovernanceNav, {
    props: { showBack: true },
    global: { plugins: [router] }
  })
  await flushPromises()

  expect(wrapper.text()).toContain('人物档案')
  expect(wrapper.text()).toContain('标签授权')
  expect(wrapper.text()).toContain('导入抽取')
  expect(wrapper.text()).not.toContain('审核中心')
  expect(wrapper.text()).not.toContain('本体管理')
})
