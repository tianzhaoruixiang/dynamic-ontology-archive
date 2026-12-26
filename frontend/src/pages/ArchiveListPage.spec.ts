import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ArchiveListPage from './ArchiveListPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/persons', component: ArchiveListPage, props: { type: 'Person' } },
      { path: '/archives/:iri(.*)', component: { template: '<div>detail</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
}

test('list page searches with schema searchable properties and pagination', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          type: 'Person',
          version: '1',
          properties: [
            {
              iri: 'https://schema.org/name',
              name: 'name',
              label: '显示名',
              valueType: 'string',
              multiValued: false,
              required: true,
              deprecated: false,
              group: '基本信息',
              order: 1,
              showInDetail: true,
              showInList: true,
              searchable: true
            },
            {
              iri: 'https://schema.org/email',
              name: 'email',
              label: '邮箱',
              valueType: 'string',
              multiValued: false,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 2,
              showInDetail: true,
              showInList: false,
              searchable: true
            },
            {
              iri: 'https://schema.org/description',
              name: 'description',
              label: '简介',
              valueType: 'string',
              multiValued: false,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 3,
              showInDetail: true,
              showInList: false,
              searchable: false
            }
          ]
        },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/tags')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{ id: 'tag-1', name: '重点关注', ownerUserId: 1 }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          items: [{
            iri: 'https://archive.local/id/person/1',
            type: 'Person',
            publicValues: { 'https://schema.org/name': '赵六' }
          }],
          total: 1,
          page: 1,
          size: 20
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)

  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(ArchiveListPage, {
    props: { type: 'Person' },
    global: { plugins: [router] }
  })
  await flushPromises()

  expect(wrapper.text()).toContain('邮箱')
  expect(wrapper.text()).not.toContain('简介')
  const searchCalls = fetchMock.mock.calls.map((call) => String(call[0])).filter((url) => url.includes('/api/search'))
  expect(searchCalls.length).toBeGreaterThan(0)
  expect(searchCalls[0]).toContain('type=Person')
  expect(searchCalls[0]).toContain('page=1')
  expect(searchCalls[0]).toContain('size=20')
  expect(wrapper.text()).toContain('赵六')
})
