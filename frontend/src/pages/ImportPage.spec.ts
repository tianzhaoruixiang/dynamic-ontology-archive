import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ImportPage from './ImportPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/import', component: ImportPage },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
}

test('import page keeps polling until the batch reaches a terminal state', async () => {
  vi.useFakeTimers()
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  let polls = 0
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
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
          permissions: ['archive:import']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/structured') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-1' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/batches/batch-1')) {
      polls += 1
      const done = polls > 50
      return new Response(JSON.stringify({
        code: 0,
        data: {
          batchId: 'batch-1',
          status: done ? 'completed' : 'running',
          total: 1,
          success: done ? 1 : 0,
          failed: 0,
          pendingReview: 0
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/import')
  await router.isReady()
  const wrapper = mount(ImportPage, { global: { plugins: [router] } })
  await flushPromises()
  await wrapper.get('button').trigger('click')
  await flushPromises()
  for (let i = 0; i < 60; i++) {
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()
  }
  expect(wrapper.text()).toContain('completed')
  expect(polls).toBeGreaterThan(40)
  vi.useRealTimers()
})
