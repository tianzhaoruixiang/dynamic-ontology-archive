import { flushPromises, mount } from '@vue/test-utils'
import { createRouter, createMemoryHistory } from 'vue-router'
import { binaryEnvelope, parseRequest, requestJsonArg } from '../test-helpers'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/archives/:iri(.*)', component: ArchiveDetailPage, props: true },
      { path: '/persons', component: { template: '<div>list</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
}

const emptyPersonAnalysis = {
  relatedPersons: [],
  graph: { nodes: [], edges: [] },
  communications: { items: [], total: 0, page: 1, size: 20 },
  stats: { byChannel: { call: 0, sms: 0, email: 0, im: 0 }, callDurationSeconds: 0, byHour: [], byWeekday: [], topPeers: [] },
  statsError: null
}

function personAnalysisOk(data: unknown = emptyPersonAnalysis) {
  return new Response(JSON.stringify({ code: 0, data, message: 'success' }), { status: 200 })
}

test('schema load failure does not render hard-coded business fields', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({ code: 500, data: null, message: 'schema failed' }), { status: 500 })
    }
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: { 'https://schema.org/email': 'a@example.com' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('失败')
  expect(wrapper.text()).not.toContain('邮箱')
  expect(wrapper.text()).not.toContain('电话')
  expect(wrapper.find('form').exists()).toBe(false)
})

test('archive detail refetches schema when ontology version is behind archive data', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  let schemaCalls = 0
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      schemaCalls += 1
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Organization',
          version: schemaCalls === 1 ? '1' : '2',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
            ...(schemaCalls === 1 ? [] : [{ iri: 'https://archive.local/ontology/archive#riskLevel', name: 'riskLevel', label: '风险等级', valueType: 'string', multiValued: false, required: false, deprecated: false, group: '扩展', order: 2, showInDetail: true, showInList: false, searchable: true }])
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 10000, roles: ['ADMIN'], permissions: ['*'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { items: [], total: 0, page: 1, size: 100 },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/org/1',
        type: 'Organization',
        ontologyVersion: '2',
        publicValues: { 'https://schema.org/name': '赵六' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/org/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/org/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(schemaCalls).toBeGreaterThan(1)
  const edit = wrapper.find('#dossier-other button')
  expect(edit.exists()).toBe(true)
  await edit.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('风险等级')
})

test('archive detail title uses visible private name when public name is empty', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '3',
    loginName: 'lisi',
    tgt: 'mock-tgt-lisi'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Person',
          version: '1',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 3, loginName: 'lisi', trueName: '李四', departmentId: 10002, roles: ['PM'], permissions: ['archive:read'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/private-only',
        type: 'Person',
        publicValues: {},
        privateValues: { 'https://schema.org/name': '王五' }
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/private-only'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/private-only') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.find('h2').text()).toBe('王五')
})

test('archive detail marks auto tags', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { type: 'Person', version: '1', properties: [] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/tags') && url.includes('/api/archives/')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{ id: 't1', name: '重点关注', ownerUserId: 1, auto: true }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/tags')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{ id: 't1', name: '重点关注', ownerUserId: 1, auto: true }],
        message: 'success'
      }), { status: 200 })
    }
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
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: { 'https://schema.org/name': '张三' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('重点关注')
  expect(wrapper.text()).toContain('自动')
})

test('deleting a tag uses the assignment layer rather than the selected layer', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { type: 'Person', version: '1', properties: [] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/tags') && url.includes('/api/archives/') && url.endsWith('/tags/remove')) {
      return new Response(JSON.stringify({ code: 0, data: { untagged: true }, message: 'success' }), { status: 200 })
    }
    if (url.includes('/tags') && url.includes('/api/archives/')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          id: 't-private',
          name: '私有自动',
          ownerUserId: 2,
          auto: true,
          layer: 'private',
          assignmentOwnerUserId: 2
        }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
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
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: { 'https://schema.org/name': '张三' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  const closer = wrapper.find('.ant-tag-close-icon')
  expect(closer.exists()).toBe(true)
  await closer.trigger('click')
  await flushPromises()
  const deleted = fetchMock.mock.calls.find((call) => (
    String(call[0]).endsWith('/tags/remove') && (call[1] as RequestInit | undefined)?.method === 'POST'
  ))
  expect(deleted).toBeTruthy()
  expect(requestJsonArg(deleted![1] as RequestInit)).toEqual({
    tagId: 't-private',
    layer: 'private',
    assignmentOwnerUserId: 2
  })
})

test('person dossier shows avatar upload and stored image', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Person',
          version: '1',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
            { iri: 'https://schema.org/image', name: 'image', label: '头像或照片', valueType: 'url', multiValued: true, required: false, deprecated: false, group: '其他', order: 43, showInDetail: true, showInList: false, searchable: false }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 10000, roles: ['ADMIN'], permissions: ['*'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/avatars/')) {
      return binaryEnvelope('avatar-1.png', 'image/png', 'png')
    }
    if (url.includes('/api/person-analysis')) {
      return personAnalysisOk()
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: {
          'https://schema.org/name': '张三',
          'https://schema.org/image': '/api/avatars/avatar-1'
        },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))
  vi.stubGlobal('URL', {
    createObjectURL: vi.fn(() => 'blob:avatar'),
    revokeObjectURL: vi.fn()
  })

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('上传头像')
  expect(wrapper.find('img').exists()).toBe(true)
})

const personAnalysisPayload = {
  relatedPersons: [{ iri: 'https://archive.local/id/person/2', name: '乙', type: 'colleague', typeLabel: '同事', directionLabel: '', layer: 'public' }],
  graph: {
    nodes: [
      { iri: 'https://archive.local/id/person/1', label: '甲', center: true },
      { iri: 'https://archive.local/id/person/2', label: '乙', center: false }
    ],
    edges: [{ from: 'https://archive.local/id/person/1', to: 'https://archive.local/id/person/2', label: '同事', kind: 'relation' }]
  },
  communications: { items: [], total: 0, page: 1, size: 20 },
  stats: { byChannel: { call: 0, sms: 0, email: 0, im: 0 }, callDurationSeconds: 0, byHour: [], byWeekday: [], topPeers: [] },
  statsError: null
}

function stubPersonDetailFetch(options?: {
  type?: 'Person' | 'Organization'
  iri?: string
  analysis?: unknown
  analysisCalls?: Array<{ url: string; jsonArg: Record<string, any>; method?: string }>
}) {
  const type = options?.type ?? 'Person'
  const iri = options?.iri ?? (type === 'Organization' ? 'https://archive.local/id/org/1' : 'https://archive.local/id/person/1')
  const analysis = options?.analysis ?? personAnalysisPayload
  return vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/person-analysis')) {
      options?.analysisCalls?.push({ url, jsonArg: requestJsonArg(init), method: init?.method })
      return new Response(JSON.stringify({ code: 0, data: analysis, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type,
          version: '1',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 10000, roles: ['ADMIN'], permissions: ['*'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { items: [], total: 0, page: 1, size: 100 },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri,
        type,
        publicValues: { 'https://schema.org/name': type === 'Organization' ? '某机构' : '甲' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  })
}

test('person detail requests analysis after schema and archive load and shows analysis blocks', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const analysisCalls: Array<{ url: string; jsonArg: Record<string, any>; method?: string }> = []
  const fetchMock = stubPersonDetailFetch({ analysisCalls })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(analysisCalls.some((call) => (
    call.url.includes('/api/person-analysis') &&
    call.method === 'POST' &&
    call.jsonArg.iri === 'https://archive.local/id/person/1'
  ))).toBe(true)
  expect(wrapper.text()).toContain('关系人')
  expect(wrapper.text()).toContain('关系图')
  expect(wrapper.text()).toContain('通联行为')
  expect(wrapper.text()).toContain('乙')
  expect(wrapper.text()).toContain('同事')
  const relatedLink = wrapper.findAll('a').find((link) => link.text().includes('乙'))
  expect(relatedLink?.attributes('href')).toBe('/dynamicontologyarchive/archives/' + encodeURIComponent('https://archive.local/id/person/2'))
})

test('organization detail does not request or show person analysis blocks', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const analysisCalls: Array<{ url: string; jsonArg: Record<string, any>; method?: string }> = []
  const fetchMock = stubPersonDetailFetch({
    type: 'Organization',
    iri: 'https://archive.local/id/org/1',
    analysisCalls
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/org/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/org/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(analysisCalls).toEqual([])
  expect(fetchMock.mock.calls.some((call) => String(call[0]).includes('/api/person-analysis'))).toBe(false)
  expect(wrapper.text()).not.toContain('关系人')
  expect(wrapper.text()).not.toContain('关系图')
  expect(wrapper.text()).not.toContain('通联行为')
})

test('person detail shows stats failure only in communication analysis and still renders other blocks', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', stubPersonDetailFetch({
    analysis: {
      ...personAnalysisPayload,
      stats: null,
      statsError: '统计查询失败'
    }
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('关系人')
  expect(wrapper.text()).toContain('关系图')
  expect(wrapper.text()).toContain('通联行为')
  expect(wrapper.text()).toContain('统计查询失败')
  expect(wrapper.text()).toContain('乙')
})

test('communication pagination refetches person analysis', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const analysisCalls: Array<{ url: string; jsonArg: Record<string, any>; method?: string }> = []
  vi.stubGlobal('fetch', stubPersonDetailFetch({
    analysisCalls,
    analysis: {
      ...personAnalysisPayload,
      communications: {
        items: [{
          id: 'c1',
          peerIri: 'https://archive.local/id/person/2',
          peerName: '乙',
          channel: 'call',
          occurredAt: '2026-12-01T10:00:00Z',
          direction: 'outbound',
          durationSeconds: 30,
          size: null,
          layer: 'public'
        }],
        total: 21,
        page: 1,
        size: 20
      }
    }
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(analysisCalls.length).toBeGreaterThan(0)
  const next = wrapper.findAll('button, li, a').find((node) => node.text() === '下一页' || node.attributes('title') === '下一页' || node.classes().includes('ant-pagination-next'))
  expect(next).toBeTruthy()
  await next!.trigger('click')
  await flushPromises()
  expect(analysisCalls.some((call) => call.jsonArg.page === 2)).toBe(true)
})

test('person detail analysis failure shows error instead of empty analysis copy', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/person-analysis')) {
      return new Response(JSON.stringify({ code: 500, data: null, message: 'analysis failed' }), { status: 500 })
    }
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Person',
          version: '1',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 10000, roles: ['ADMIN'], permissions: ['*'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: { 'https://schema.org/name': '甲' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('甲')
  expect(wrapper.text()).toContain('关系图谱')
  expect(wrapper.text()).toContain('通联行为')
  expect(wrapper.text()).toContain('analysis failed')
  expect(wrapper.text()).not.toContain('当前没有可见关系人')
  expect(wrapper.text()).not.toContain('当前没有可见通联记录')
})

test('communication pagination failure keeps last successful analysis', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('/api/person-analysis')) {
      if (requestJsonArg(init).page === 2) {
        return new Response(JSON.stringify({ code: 500, data: null, message: 'page failed' }), { status: 500 })
      }
      return personAnalysisOk({
        ...personAnalysisPayload,
        communications: {
          items: [{
            id: 'c1',
            peerIri: 'https://archive.local/id/person/2',
            peerName: '乙',
            channel: 'call',
            occurredAt: '2026-12-01T10:00:00Z',
            direction: 'outbound',
            durationSeconds: 30,
            size: null,
            layer: 'public'
          }],
          total: 21,
          page: 1,
          size: 20
        }
      })
    }
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Person',
          version: '1',
          properties: [
            { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/me')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 10000, roles: ['ADMIN'], permissions: ['*'] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/tags')) {
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        publicValues: { 'https://schema.org/name': '甲' },
        privateValues: {}
      },
      message: 'success'
    }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/archives/' + encodeURIComponent('https://archive.local/id/person/1'))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent('https://archive.local/id/person/1') },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.text()).toContain('乙')
  const next = wrapper.findAll('button, li, a').find((node) => node.text() === '下一页' || node.attributes('title') === '下一页' || node.classes().includes('ant-pagination-next'))
  expect(next).toBeTruthy()
  await next!.trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('page failed')
  expect(wrapper.text()).toContain('乙')
  expect(wrapper.text()).toContain('同事')
  expect(wrapper.text()).not.toContain('当前没有可见关系人')
  expect(wrapper.text()).not.toContain('当前没有可见通联记录')
})
