import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ImportPage from './ImportPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/import', component: ImportPage },
      { path: '/persons', component: { template: '<div>persons</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } },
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
  await structuredSubmitButton(wrapper)!.trigger('click')
  await flushPromises()
  for (let i = 0; i < 60; i++) {
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()
  }
  expect(wrapper.text()).toContain('completed')
  expect(polls).toBeGreaterThan(40)
  vi.useRealTimers()
})

test('import page can retry a failed batch', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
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
        data: { batchId: 'batch-fail' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/batches/batch-fail/retry') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-fail' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/batches/batch-fail')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          batchId: 'batch-fail',
          status: 'failed',
          total: 1,
          success: 0,
          failed: 1,
          pendingReview: 0
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/import')
  await router.isReady()
  const wrapper = mount(ImportPage, { global: { plugins: [router] } })
  await flushPromises()
  await structuredSubmitButton(wrapper)!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('failed')
  const retry = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('重试'))
  expect(retry).toBeTruthy()
  await retry!.trigger('click')
  await flushPromises()
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/retry'))).toBe(true)
})

function structuredSubmitButton(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交结构化导入'))
}

function fileSubmitButton(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交文件导入'))
}

test('clicking file import without a selected file asks the user to choose one', async () => {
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
          permissions: ['archive:import']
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
  const submit = fileSubmitButton(wrapper)
  expect(submit).toBeTruthy()
  await submit!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('请先选择要抽取的文件')
})

test('selected unstructured file is posted to the extract expert API', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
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
    if (url.includes('/api/extract/files') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-file' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/batches/batch-file')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          batchId: 'batch-file',
          status: 'completed',
          total: 1,
          success: 1,
          failed: 0,
          pendingReview: 0
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/import')
  await router.isReady()
  const wrapper = mount(ImportPage, { global: { plugins: [router] } })
  await flushPromises()
  const input = wrapper.findAll('input[type="file"]').find((item) => !String(item.attributes('accept') || '').includes('.csv'))
  expect(input).toBeTruthy()
  const selected = new File(['赵六 zhao@example.com'], 'resume.txt', { type: 'text/plain' })
  Object.defineProperty(input!.element, 'files', { value: [selected] })
  await input!.trigger('change')
  await flushPromises()
  expect(wrapper.text()).toContain('resume.txt')
  const submit = fileSubmitButton(wrapper)
  expect(submit).toBeTruthy()
  await submit!.trigger('click')
  await flushPromises()
  const uploadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/files'))
  expect(uploadCall).toBeTruthy()
  expect(uploadCall?.[1]?.method).toBe('POST')
  expect(uploadCall?.[1]?.body).toBeInstanceOf(FormData)
  expect((uploadCall?.[1]?.body as FormData).get('file')).toBe(selected)
  expect(wrapper.text()).toContain('batch-file')
})

test('selected csv file is posted to the structured tabular extract API', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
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
    if (url.includes('/api/extract/tabular') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-csv' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/batches/batch-csv')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          batchId: 'batch-csv',
          status: 'completed',
          total: 1,
          success: 1,
          failed: 0,
          pendingReview: 0
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/import')
  await router.isReady()
  const wrapper = mount(ImportPage, { global: { plugins: [router] } })
  await flushPromises()
  const input = wrapper.get('input[accept*=".csv"]')
  const selected = new File(['姓名,邮箱\n林档案,lin@example.com\n'], 'people.csv', { type: 'text/csv' })
  Object.defineProperty(input.element, 'files', { value: [selected] })
  await input.trigger('change')
  await flushPromises()
  expect(wrapper.text()).toContain('people.csv')
  const submit = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交表格文件'))
  expect(submit).toBeTruthy()
  await submit!.trigger('click')
  await flushPromises()
  const uploadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/tabular'))
  expect(uploadCall).toBeTruthy()
  expect(uploadCall?.[1]?.method).toBe('POST')
  expect(uploadCall?.[1]?.body).toBeInstanceOf(FormData)
  expect((uploadCall?.[1]?.body as FormData).get('file')).toBe(selected)
  expect(wrapper.text()).toContain('batch-csv')
})
