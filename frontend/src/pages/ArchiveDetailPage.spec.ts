import { flushPromises, mount } from '@vue/test-utils'
import { createRouter, createMemoryHistory } from 'vue-router'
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
          type: 'Person',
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
    return new Response(JSON.stringify({
      code: 0,
      data: {
        iri: 'https://archive.local/id/person/1',
        type: 'Person',
        ontologyVersion: '2',
        publicValues: { 'https://schema.org/name': '赵六' },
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
  expect(schemaCalls).toBeGreaterThan(1)
  const edit = wrapper.findAll('button').find((button) => button.text().includes('编辑公开层'))
  expect(edit).toBeTruthy()
  await edit!.trigger('click')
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
    if (url.includes('/tags') && url.includes('/api/archives/') && init?.method === 'DELETE') {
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
  const deleted = fetchMock.mock.calls.find((call) => (call[1] as RequestInit | undefined)?.method === 'DELETE')
  expect(deleted).toBeTruthy()
  expect(String((deleted![1] as RequestInit).body)).toContain('"layer":"private"')
  expect(String((deleted![1] as RequestInit).body)).toContain('"assignmentOwnerUserId":2')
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
      return new Response(new Blob(['png'], { type: 'image/png' }), { status: 200 })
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
