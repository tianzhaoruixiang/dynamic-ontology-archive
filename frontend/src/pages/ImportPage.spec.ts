import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { base64Of, parseRequest, settleFileRead } from '../test-helpers'
import ImportPage from './ImportPage.vue'

const CSV_CONTENT = '姓名,邮箱\n林档案,lin@example.com\n'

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

function meResponse() {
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

function batchPayload(batchId: string, status: string, success = 0, failed = 0) {
  return {
    batchId,
    status,
    total: 1,
    success,
    failed,
    pendingReview: 0,
    layer: 'private',
    kind: 'structured',
    filename: 'people.csv'
  }
}

function fileSubmitButton(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交文件导入'))
}

function tabularSubmitButton(wrapper: ReturnType<typeof mount>) {
  return wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交表格文件'))
}

async function selectCsv(wrapper: ReturnType<typeof mount>, name = 'people.csv') {
  const input = wrapper.get('input[accept*=".csv"]')
  const selected = new File([CSV_CONTENT], name, { type: 'text/csv' })
  Object.defineProperty(input.element, 'files', { value: [selected] })
  await input.trigger('change')
  await flushPromises()
  return selected
}

test('structured import only accepts csv or excel upload', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/import')
  await router.isReady()
  const wrapper = mount(ImportPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(wrapper.find('textarea').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('粘贴文本')
  expect(wrapper.text()).not.toContain('提交结构化导入')
  expect(wrapper.text()).toContain('提交表格文件')
  expect(wrapper.text()).toContain('导入任务列表')
})

test('tabular import succeeds immediately and later shows task outcome', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  let polls = 0
  let submitted = false
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.includes('/api/extract/tabular') && init?.method === 'POST') {
      submitted = true
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-csv' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.endsWith('/api/extract/batches')) {
      if (!submitted) {
        return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
      }
      polls += 1
      const done = polls > 1
      return new Response(JSON.stringify({
        code: 0,
        data: [batchPayload('batch-csv', done ? 'completed' : 'running', done ? 1 : 0)],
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
  const selected = await selectCsv(wrapper)
  const submit = tabularSubmitButton(wrapper)
  expect(submit).toBeTruthy()
  await submit!.trigger('click')
  await settleFileRead()
  await flushPromises()
  expect(wrapper.text()).toContain('导入已提交')
  expect(wrapper.text()).toContain('batch-csv')
  expect(wrapper.text()).toContain('running')
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/extract/tabular'))).toBe(true)
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/extract/structured'))).toBe(false)
  const uploadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/tabular'))
  expect(uploadCall?.[1]?.method).toBe('POST')
  expect(parseRequest(uploadCall?.[1]).jsonArg).toEqual({
    fileName: selected.name,
    contentType: selected.type,
    contentBase64: base64Of(CSV_CONTENT),
    layer: 'private'
  })
  expect(parseRequest(uploadCall?.[1]).generalArgument).toEqual({
    userId: 2,
    loginName: 'zhangsan',
    userIp: '127.0.0.1'
  })
  await new Promise((resolve) => setTimeout(resolve, 1100))
  await flushPromises()
  expect(wrapper.text()).toContain('completed')
})

test('import page can retry a failed batch from the task list', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.includes('/api/extract/tabular') && init?.method === 'POST') {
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
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          ...batchPayload('batch-fail', 'failed', 0, 1),
          filename: 'people.csv'
        }],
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
  await selectCsv(wrapper)
  await tabularSubmitButton(wrapper)!.trigger('click')
  await settleFileRead()
  await flushPromises()
  expect(wrapper.text()).toContain('导入已提交')
  expect(wrapper.text()).toContain('failed')
  const retry = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('重试'))
  expect(retry).toBeTruthy()
  await retry!.trigger('click')
  await flushPromises()
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/retry'))).toBe(true)
})

test('failed import task shows missing model reason', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          ...batchPayload('batch-nokey', 'failed', 0, 1),
          filename: 'resume.txt',
          kind: 'unstructured',
          error: '未配置大模型'
        }],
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
  expect(wrapper.text()).toContain('失败 1')
  expect(wrapper.text()).toContain('未配置大模型')
})

test('clicking file import without a selected file asks the user to choose one', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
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

test('selected unstructured file is posted and listed as an import task', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.includes('/api/extract/files') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { batchId: 'batch-file' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          batchId: 'batch-file',
          status: 'running',
          total: 1,
          success: 0,
          failed: 0,
          pendingReview: 0,
          layer: 'private',
          kind: 'unstructured',
          filename: 'resume.txt'
        }],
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
  await settleFileRead()
  await flushPromises()
  const uploadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/files'))
  expect(uploadCall).toBeTruthy()
  expect(uploadCall?.[1]?.method).toBe('POST')
  expect(parseRequest(uploadCall?.[1]).jsonArg).toEqual({
    fileName: 'resume.txt',
    contentType: 'text/plain',
    contentBase64: base64Of('赵六 zhao@example.com'),
    layer: 'private'
  })
  expect(wrapper.text()).toContain('导入已提交')
  expect(wrapper.text()).toContain('batch-file')
})

test('selected sql file is posted to the sql import endpoint', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '2',
    loginName: 'zhangsan',
    tgt: 'mock-tgt-zhangsan'
  }))
  let submitted = false
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return meResponse()
    }
    if (url.includes('/api/extract/sql') && init?.method === 'POST') {
      submitted = true
      return new Response(JSON.stringify({ code: 0, data: { batchId: 'batch-sql' }, message: 'success' }), { status: 200 })
    }
    if (url.endsWith('/api/extract/batches')) {
      return new Response(JSON.stringify({
        code: 0,
        data: submitted ? [{ ...batchPayload('batch-sql', 'completed', 1), kind: 'sql', filename: 'people.sql' }] : [],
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
  expect(wrapper.text()).toContain('SQL 文件')
  expect(wrapper.text()).toContain('只解析人物 INSERT')
  const submit = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('提交SQL文件'))
  await submit!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('请先选择 SQL 文件')

  const input = wrapper.get('input[accept*=".sql"]')
  const selected = new File(["INSERT INTO t (chinese_name) VALUES ('甲');"], 'people.sql', { type: 'application/sql' })
  Object.defineProperty(input.element, 'files', { value: [selected] })
  await input.trigger('change')
  await submit!.trigger('click')
  await settleFileRead()
  await flushPromises()
  const uploadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/sql'))
  expect(uploadCall?.[1]?.method).toBe('POST')
  expect(parseRequest(uploadCall?.[1]).jsonArg).toEqual({
    fileName: 'people.sql',
    contentType: 'application/sql',
    contentBase64: base64Of("INSERT INTO t (chinese_name) VALUES ('甲');"),
    layer: 'private'
  })
  expect(wrapper.text()).toContain('batch-sql')
  expect(wrapper.find('.task-list').text()).toContain('people.sql')
})
