import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { binaryEnvelope, parseRequest, requestJsonArg } from '../test-helpers'
import PersonListPage from './PersonListPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/persons', component: PersonListPage },
      { path: '/archives/:iri(.*)', component: { template: '<div>detail</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } }
    ]
  })
}

function json(data: unknown) {
  return new Response(JSON.stringify({ code: 0, data, message: 'success' }), { status: 200 })
}

function session() {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
}

const personItem = {
  iri: 'https://archive.local/id/person/1',
  type: 'Person',
  displayName: '吴永展',
  publicValues: {
    'https://schema.org/name': '吴永展',
    'https://schema.org/gender': '男',
    'https://schema.org/nationality': '中国',
    'https://schema.org/birthDate': '1958-07-17',
    'https://schema.org/address': '平壤市中区域',
    'https://schema.org/identifier': '745220551',
    'https://schema.org/telephone': '13800000001'
  }
}

const genderFacet = {
  key: 'https://schema.org/gender',
  label: '性别',
  options: [
    { value: '__unknown__', label: '未知', count: 0 },
    { value: '男', label: '男', count: 1 }
  ]
}

function personSearch(overrides: Record<string, unknown> = {}) {
  return {
    items: [personItem],
    total: 1,
    page: 1,
    size: 20,
    elapsedMs: 12,
    facets: [genderFacet],
    ...overrides
  }
}

async function mountPage(fetchMock: ReturnType<typeof vi.fn>) {
  session()
  vi.stubGlobal('fetch', fetchMock)
  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(PersonListPage, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

test('person list filters by facet, switches card tabs, and keeps create export governance', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return json({ type: 'Person', version: '1', properties: [] })
    }
    if (url.includes('/api/ontology/options') || url.includes('/api/me')) {
      return json(url.includes('/api/me') ? { userId: 1, loginName: 'admin', trueName: '管理员', roles: ['ADMIN'], permissions: ['*'] } : {})
    }
    if (url.includes('/api/tags')) {
      return json([{ id: 'tag-1', name: '人员类别', ownerUserId: 1 }])
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json({
        items: [{
          iri: 'https://archive.local/id/person/1',
          type: 'Person',
          displayName: '吴永展',
          publicValues: {
            'https://schema.org/name': '吴永展',
            'https://schema.org/gender': '男',
            'https://schema.org/nationality': '中国',
            'https://schema.org/birthDate': '1958-07-17',
            'https://schema.org/address': '平壤市中区域',
            'https://schema.org/identifier': '745220551',
            'https://schema.org/telephone': '13800000001'
          }
        }],
        total: 1,
        page: 1,
        size: 20,
        elapsedMs: 12,
        facets: [{
          key: 'https://schema.org/gender',
          label: '性别',
          options: [
            { value: '__unknown__', label: '未知', count: 0 },
            { value: '男', label: '男', count: 1 }
          ]
        }]
      })
    }
    if (url.endsWith('/api/exports') && init?.method === 'POST') {
      return json({ jobId: 'job-1', status: 'queued' })
    }
    return json({})
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(PersonListPage, { global: { plugins: [router] } })
  await flushPromises()

  expect(wrapper.text()).toContain('吴永展')
  expect(wrapper.text()).toContain('性别')
  expect(wrapper.text()).toContain('男')
  expect(wrapper.text()).toContain('住址')
  expect(wrapper.text()).toContain('平壤市中区域')
  expect(wrapper.text()).toContain('身份证号')
  expect(wrapper.text()).toContain('745220551')
  expect(wrapper.find('.person-id-card').exists()).toBe(true)
  expect(wrapper.text().replace(/\s/g, '')).toContain('新建')
  expect(wrapper.text().replace(/\s/g, '')).toContain('导出')
  expect(wrapper.text().replace(/\s/g, '')).toContain('治理')

  const gender = wrapper.findAll('button').find((button) => button.text().includes('男'))
  expect(gender).toBeTruthy()
  await gender!.trigger('click')
  await flushPromises()
  const searchCalls = fetchMock.mock.calls
    .filter((call) => String(call[0]).includes('/api/search') && requestJsonArg(call[1]).type === 'Person')
  expect(searchCalls.some((call) => (
    requestJsonArg(call[1]).facetFilters?.['https://schema.org/gender']?.includes('男')
  ))).toBe(true)

  const beforeTab = fetchMock.mock.calls.length
  const comms = wrapper.findAll('button').find((button) => button.text().includes('通信码址'))
  await comms!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('手机号')
  expect(wrapper.text()).toContain('13800000001')
  expect(fetchMock.mock.calls.length).toBe(beforeTab)
})

test('person list loads tags and organizations, and does not offer image search', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/tags')) {
      return json([{ id: 'tag-1', name: '重点关注', ownerUserId: 1 }])
    }
    if (url.includes('/api/ontology/options')) {
      return json({
        'https://schema.org/worksFor': [
          { value: 'https://archive.local/id/org/1', label: '朝鲜贸易促进委员会会长代表处' }
        ]
      })
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({
        items: [{
          iri: 'https://archive.local/id/org/1',
          type: 'Organization',
          displayName: '朝鲜贸易促进委员会会长代表处',
          publicValues: { 'https://schema.org/name': '朝鲜贸易促进委员会会长代表处' }
        }],
        total: 1,
        page: 1,
        size: 100,
        facets: []
      })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({
        items: [{
          ...personItem,
          publicValues: {
            ...personItem.publicValues,
            'https://schema.org/worksFor': 'https://archive.local/id/org/1'
          }
        }]
      }))
    }
    return json({})
  })
  const { wrapper } = await mountPage(fetchMock)

  expect(wrapper.text()).toContain('重点关注')
  expect(wrapper.text()).toContain('朝鲜贸易促进委员会会长代表处')
  expect(wrapper.text()).not.toContain('以图搜图')
  expect(wrapper.text()).toContain('性别')
  expect(wrapper.text()).not.toContain('最高学历')
  expect(wrapper.text()).not.toContain('婚姻状况')
  expect(wrapper.text()).not.toContain('宗教信仰')
})

test('person list collapse keeps selected filters, and clear resets facets and tags', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/tags')) {
      return json([{ id: 'tag-1', name: '重点关注', ownerUserId: 1 }])
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch())
    }
    return json({})
  })
  const { wrapper } = await mountPage(fetchMock)

  const gender = wrapper.findAll('button').find((button) => button.text().includes('男'))
  await gender!.trigger('click')
  await flushPromises()
  const tag = wrapper.findAll('button').find((button) => button.text().includes('重点关注'))
  await tag!.trigger('click')
  await flushPromises()

  const collapse = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('收起'))
  expect(collapse).toBeTruthy()
  await collapse!.trigger('click')
  await flushPromises()
  expect(wrapper.find('.person-facet').isVisible()).toBe(false)
  expect(wrapper.text()).toContain('男')
  expect(wrapper.text()).toContain('重点关注')

  const clear = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('清空'))
  expect(clear).toBeTruthy()
  await clear!.trigger('click')
  await flushPromises()

  const lastPersonSearch = fetchMock.mock.calls
    .filter((call) => String(call[0]).includes('/api/search') && requestJsonArg(call[1]).type === 'Person')
    .at(-1)
  expect(lastPersonSearch).toBeTruthy()
  expect(requestJsonArg(lastPersonSearch![1]).facetFilters ?? {}).toEqual({})
  expect(requestJsonArg(lastPersonSearch![1]).tag).toEqual([])
})

test('person list paginates from the result pager', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      const page = requestJsonArg(init).page === 2 ? 2 : 1
      return json(personSearch({ total: 25, page, size: 20 }))
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)

  const next = wrapper.find('.ant-pagination-next')
  expect(next.exists()).toBe(true)
  await next.trigger('click')
  await flushPromises()

  const searchCalls = fetchMock.mock.calls
    .filter((call) => String(call[0]).includes('/api/search') && requestJsonArg(call[1]).type === 'Person')
  expect(searchCalls.some((call) => requestJsonArg(call[1]).page === 2)).toBe(true)
})

test('person list redirects to login on 401', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Person') {
      return new Response(JSON.stringify({ code: 401, message: '未登录或登录已失效' }), { status: 401 })
    }
    if (url.includes('/api/search')) {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { router } = await mountPage(fetchMock)
  expect(router.currentRoute.value.path).toBe('/login')
})

test('person list keeps the last successful result when a later search fails', async () => {
  let personSearches = 0
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      personSearches += 1
      if (personSearches > 1) {
        return new Response(JSON.stringify({ code: 500, message: '检索失败' }), { status: 500 })
      }
      return json(personSearch())
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).toContain('吴永展')

  const gender = wrapper.findAll('button').find((button) => button.text().includes('男'))
  await gender!.trigger('click')
  await flushPromises()

  expect(wrapper.text()).toContain('检索失败')
  expect(wrapper.text()).toContain('吴永展')
  expect(wrapper.text()).toContain('745220551')
})

test('person list ignores a slower earlier search response', async () => {
  let personSearches = 0
  let releaseSlow: ((value: Response) => void) | undefined
  const slowSearch = new Promise<Response>((resolve) => {
    releaseSlow = resolve
  })
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      personSearches += 1
      if (personSearches === 1) {
        return json(personSearch())
      }
      if (personSearches === 2) {
        return slowSearch
      }
      return json(personSearch({
        items: [{
          ...personItem,
          displayName: '新结果',
          publicValues: {
            ...personItem.publicValues,
            'https://schema.org/name': '新结果',
            'https://schema.org/identifier': 'new-id'
          }
        }]
      }))
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).toContain('吴永展')

  const searchButton = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('检索'))
  expect(searchButton).toBeTruthy()
  await searchButton!.trigger('click')
  await flushPromises()
  await searchButton!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('新结果')
  expect(wrapper.text()).toContain('new-id')

  releaseSlow!(json(personSearch({
    items: [{
      ...personItem,
      displayName: '旧结果',
      publicValues: {
        ...personItem.publicValues,
        'https://schema.org/name': '旧结果',
        'https://schema.org/identifier': 'old-id'
      }
    }]
  })))
  await flushPromises()

  expect(wrapper.text()).toContain('新结果')
  expect(wrapper.text()).toContain('new-id')
  expect(wrapper.text()).not.toContain('旧结果')
  expect(wrapper.text()).not.toContain('old-id')
})

test('person list resolves organization names from person ontology options', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/ontology/options')) {
      return json({
        'https://schema.org/worksFor': [
          { value: 'https://archive.local/id/org/101', label: '第一百零一机构' }
        ],
        'https://schema.org/affiliation': [
          { value: 'https://archive.local/id/org/202', label: '第二百零二机构' }
        ]
      })
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({
        items: [{
          ...personItem,
          publicValues: {
            ...personItem.publicValues,
            'https://schema.org/worksFor': 'https://archive.local/id/org/101'
          }
        }]
      }))
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).toContain('第一百零一机构')
  expect(wrapper.text()).not.toContain('https://archive.local/id/org/101')
})

test('person list reveals governance navigation', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/me')) {
      return json({ userId: 1, loginName: 'admin', trueName: '管理员', roles: ['ADMIN'], permissions: ['*'] })
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({ items: [], total: 0 }))
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)

  expect(wrapper.text()).not.toContain('标签授权')
  const governance = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('治理'))
  await governance!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('标签授权')
  expect(wrapper.text()).toContain('导入抽取')
})

test('person list polls export job and downloads csv', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({ items: [], total: 0 }))
    }
    if (url.endsWith('/api/exports') && init?.method === 'POST') {
      return json({ jobId: 'job-1', status: 'queued' })
    }
    if (url.includes('/api/exports/job-1') && !url.endsWith('/file')) {
      return json({ jobId: 'job-1', status: 'completed', total: 0 })
    }
    if (url.includes('/api/exports/job-1/file')) {
      return binaryEnvelope('persons.csv', 'text/csv;charset=UTF-8', 'IRI,显示名\n')
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  vi.stubGlobal('URL', {
    createObjectURL: vi.fn(() => 'blob:export'),
    revokeObjectURL: vi.fn()
  })
  const { wrapper } = await mountPage(fetchMock)

  const gender = wrapper.findAll('button').find((button) => button.text().includes('男'))
  if (gender) {
    await gender.trigger('click')
    await flushPromises()
  }
  const exportButton = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('导出'))
  await exportButton!.trigger('click')
  await flushPromises()
  await new Promise((resolve) => setTimeout(resolve, 200))
  await flushPromises()

  const exportPost = fetchMock.mock.calls.find((call) => String(call[0]).endsWith('/api/exports') && call[1]?.method === 'POST')
  expect(exportPost).toBeTruthy()
  expect(requestJsonArg(exportPost![1]).facetFilters).toEqual({ 'https://schema.org/gender': ['男'] })
  const downloadCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/exports/job-1/file'))
  expect(downloadCall?.[1]?.method).toBe('POST')
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/exports/job-1/file'))).toBe(true)
})

test('person list creates a person from the schema form', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return json({
        type: 'Person',
        version: '1',
        properties: [{
          iri: 'https://schema.org/name',
          name: 'name',
          label: '显示名',
          valueType: 'string',
          multiValued: true,
          required: true,
          deprecated: false,
          group: '基本信息',
          order: 1,
          showInDetail: true,
          showInList: true,
          searchable: true
        }]
      })
    }
    if (url.includes('/api/ontology/options')) {
      return json({})
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({ items: [], total: 0 }))
    }
    if (url.endsWith('/api/persons/create') && init?.method === 'POST') {
      return json({ iri: 'https://archive.local/id/person/new' })
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  session()
  vi.stubGlobal('fetch', fetchMock)
  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(PersonListPage, {
    attachTo: document.body,
    global: { plugins: [router] }
  })
  await flushPromises()

  const createButton = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('新建'))
  await createButton!.trigger('click')
  await flushPromises()

  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/ontology/schema'))).toBe(true)
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/ontology/options'))).toBe(true)

  const ok = [...document.querySelectorAll('button')].find((button) => button.textContent?.replace(/\s/g, '').includes('创建'))
  expect(ok).toBeTruthy()
  ok!.click()
  await flushPromises()

  const createCall = fetchMock.mock.calls.find((call) => String(call[0]).endsWith('/api/persons/create'))
  expect(createCall?.[1]?.method).toBe('POST')
  expect(parseRequest(createCall![1]).generalArgument).toEqual({
    userId: 1,
    loginName: 'admin',
    userIp: '127.0.0.1'
  })
  expect(router.currentRoute.value.path).toContain('/archives/')
  wrapper.unmount()
})

test('person list cards show visible private identity fields', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({
        items: [{
          iri: 'https://archive.local/id/person/9',
          type: 'Person',
          displayName: '赵明远',
          publicValues: {},
          visibleValues: {
            'https://schema.org/gender': '男',
            'https://schema.org/birthDate': '1982-05-17',
            'https://schema.org/address': '上海市徐汇区梅陇路130号',
            'https://schema.org/identifier': '330101198205177712',
            'https://schema.org/jobTitle': '教授'
          }
        }]
      }))
    }
    return json(url.includes('/api/tags') ? [] : {})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).toContain('赵明远')
  expect(wrapper.text()).toContain('教授')
  expect(wrapper.text()).toContain('上海市徐汇区梅陇路130号')
  expect(wrapper.text()).toContain('330101198205177712')
})

test('person list hides unknown facets and empty tag rows', async () => {
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/tags')) {
      return json([])
    }
    if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      return json({ items: [], total: 0, page: 1, size: 100, facets: [] })
    }
    if (url.includes('/api/search')) {
      return json(personSearch({
        facets: [
          {
            key: 'https://schema.org/gender',
            label: '性别',
            options: [
              { value: '__unknown__', label: '未知', count: 6 }
            ]
          },
          {
            key: 'https://schema.org/nationality',
            label: '国籍',
            options: [
              { value: '__unknown__', label: '未知', count: 5 },
              { value: '中国', label: '中国', count: 1 }
            ]
          }
        ]
      }))
    }
    return json({})
  })
  const { wrapper } = await mountPage(fetchMock)
  expect(wrapper.text()).not.toContain('未知')
  expect(wrapper.findAll('.person-facet').some((row) => row.text().includes('性别'))).toBe(false)
  expect(wrapper.text()).toContain('国籍')
  expect(wrapper.text()).toContain('中国')
  expect(wrapper.text()).not.toContain('人员类别')
})
