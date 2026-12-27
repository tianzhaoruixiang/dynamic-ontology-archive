import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ReviewPage from './ReviewPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/reviews', component: ReviewPage },
      { path: '/persons', component: { template: '<div>persons</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
}

test('review page can request assist suggestions without approving', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 1,
          loginName: 'admin',
          trueName: '管理员',
          departmentId: 10000,
          roles: ['ADMIN'],
          permissions: ['*']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/pending-facts')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/extract/reviews') && (!init || init.method === undefined || init.method === 'GET')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          id: 'rev-1',
          batchId: 'batch-1',
          type: 'Person',
          layer: 'private',
          status: 'pending',
          reason: 'low confidence',
          candidate: { name: '赵六' }
        }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/agents/tag-reviews')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/agents/review-assist') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          approved: false,
          suggestion: { reviewId: 'rev-1', kind: 'extract', decision: 'approve', reason: '建议通过', confidence: 0.81 }
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/reviews')
  await router.isReady()
  const wrapper = mount(ReviewPage, { global: { plugins: [router] } })
  await flushPromises()
  const assist = wrapper.findAll('button').find((button) => button.text().includes('审核辅助'))
  expect(assist).toBeTruthy()
  await assist!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('建议通过')
  expect(wrapper.text()).toContain('通过')
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/approve'))).toBe(false)
})

test('review page shows tagging expert failure', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 1,
          loginName: 'admin',
          trueName: '管理员',
          departmentId: 10000,
          roles: ['ADMIN'],
          permissions: ['*']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/pending-facts')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/extract/reviews')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/agents/tag-reviews')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/agents/tagging/run') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 502,
        data: null,
        message: 'tag expert failed'
      }), { status: 502 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))
  const router = stubRouter()
  await router.push('/reviews')
  await router.isReady()
  const wrapper = mount(ReviewPage, { global: { plugins: [router] } })
  await flushPromises()
  const run = wrapper.findAll('button').find((button) => button.text().includes('立即打标'))
  expect(run).toBeTruthy()
  await run!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('tag expert failed')
  expect(wrapper.text()).not.toContain('打标完成')
})

test('tag review only user loads tag queue without calling extract reviews', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '9',
    loginName: 'tag-reviewer',
    tgt: 'mock-tgt-tag-reviewer'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 9,
          loginName: 'tag-reviewer',
          trueName: '打标审核',
          departmentId: 10002,
          roles: ['DEV'],
          permissions: ['tag:review']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/extract/reviews')) {
      return new Response(JSON.stringify({ code: 403, data: null, message: 'permission denied' }), { status: 403 })
    }
    if (url.includes('/api/agents/tag-reviews')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          id: 'tag-rev-1',
          archiveIri: 'https://archive.local/id/person/1',
          tagName: '待确认',
          layer: 'public',
          confidence: 0.4,
          status: 'pending'
        }],
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  const router = stubRouter()
  await router.push('/reviews')
  await router.isReady()
  const wrapper = mount(ReviewPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/extract/reviews'))).toBe(false)
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/agents/tag-reviews'))).toBe(true)
  expect(wrapper.text()).toContain('待确认')
  expect(wrapper.text()).toContain('打标审核')
})

test('review page maps person relation and communication types to Chinese labels', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 1,
          loginName: 'admin',
          trueName: '管理员',
          departmentId: 10000,
          roles: ['ADMIN'],
          permissions: ['*']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/pending-facts')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/extract/reviews')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [
          { id: 'rev-rel', batchId: 'batch-1', type: 'PersonRelation', layer: 'public', status: 'pending', reason: 'needs review', candidate: {} },
          { id: 'rev-comm', batchId: 'batch-1', type: 'Communication', layer: 'public', status: 'pending', reason: 'needs review', candidate: {} },
          { id: 'rev-person', batchId: 'batch-1', type: 'Person', layer: 'public', status: 'pending', reason: 'low confidence', candidate: {} }
        ],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/agents/tag-reviews')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))
  const router = stubRouter()
  await router.push('/reviews')
  await router.isReady()
  const wrapper = mount(ReviewPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(wrapper.text()).toContain('人物关系')
  expect(wrapper.text()).toContain('通联事件')
  expect(wrapper.text()).toContain('Person')
})

test('review page sends confirmed person IRIs when approving a relation', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          userId: 1,
          loginName: 'admin',
          trueName: '管理员',
          departmentId: 10000,
          roles: ['ADMIN'],
          permissions: ['*']
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/pending-facts')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/extract/reviews') && (!init || init.method === undefined || init.method === 'GET')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          id: 'rev-rel',
          batchId: 'batch-1',
          type: 'PersonRelation',
          layer: 'public',
          status: 'pending',
          reason: 'needs review',
          candidate: { fromIri: '', toIri: '' }
        }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/agents/tag-reviews')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/approve') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { id: 'rev-rel', status: 'approved' },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  const router = stubRouter()
  await router.push('/reviews')
  await router.isReady()
  const wrapper = mount(ReviewPage, { global: { plugins: [router] } })
  await flushPromises()
  const fromInput = wrapper.find('input[data-iri-field="fromIri"]')
  const toInput = wrapper.find('input[data-iri-field="toIri"]')
  expect(fromInput.exists()).toBe(true)
  expect(toInput.exists()).toBe(true)
  await fromInput.setValue('https://archive.local/id/person/jia')
  await toInput.setValue('https://archive.local/id/person/yi')
  const approve = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '') === '通过')
  expect(approve).toBeTruthy()
  await approve!.trigger('click')
  await flushPromises()
  const approveCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/extract/reviews/rev-rel/approve'))
  expect(approveCall).toBeTruthy()
  const body = JSON.parse(String((approveCall![1] as RequestInit).body))
  expect(body.fromIri).toBe('https://archive.local/id/person/jia')
  expect(body.toIri).toBe('https://archive.local/id/person/yi')
})
