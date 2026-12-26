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
