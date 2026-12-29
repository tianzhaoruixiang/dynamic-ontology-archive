import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ORG_IRI } from '../archive/orgStructure'
import { parseRequest } from '../test-helpers'
import OrgListPage from './OrgListPage.vue'

enableAutoUnmount(afterEach)

const PARENT = 'https://archive.local/id/org/parent'
const CHILD = 'https://archive.local/id/org/child'

async function mountList() {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const fetchMock = vi.fn(async (input: RequestInfo, _init?: RequestInit) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/search')) {
      data = {
        items: [{
          iri: CHILD, type: 'Organization', displayName: '分部', publicValues: {},
          visibleValues: { [ORG_IRI.name]: '分部', [ORG_IRI.parent]: PARENT, 'https://schema.org/telephone': '010-1234' }
        }],
        total: 1, page: 1, size: 20,
        facets: [
          { key: ORG_IRI.organizationType, label: '机构类型', options: [{ value: '研究所', label: '研究所', count: 1 }] },
          { key: ORG_IRI.parent, label: '上级机构', options: [{ value: PARENT, label: PARENT, count: 1 }] }
        ]
      }
    } else if (url.includes('/api/ontology/options')) {
      data = { [ORG_IRI.parent]: [{ value: PARENT, label: '总部' }] }
    } else if (url.includes('/api/ontology/schema')) {
      data = { type: 'Organization', version: '1', properties: [] }
    } else if (url.endsWith('/api/orgs/create')) {
      data = { iri: CHILD }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/orgs', component: OrgListPage }, { path: '/archives/:iri(.*)', component: { template: '<div />' } }]
  })
  await router.push('/orgs')
  await router.isReady()
  const wrapper = mount(OrgListPage, { global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router, fetchMock }
}

test('organization list reuses the person list layout with organization facets', async () => {
  const { wrapper, fetchMock } = await mountList()
  const firstSearch = fetchMock.mock.calls.find(([url]) => String(url).includes('/api/search'))!
  expect(parseRequest(firstSearch[1]).jsonArg.type).toBe('Organization')
  expect(wrapper.find('.person-result-card').text()).toContain('分部')
  expect(wrapper.find('.person-result-card').text()).toContain('总部')
  expect(wrapper.text()).not.toContain(PARENT)
  await wrapper.findAll('.person-facet button').find((item) => item.text() === '总部 (1)')!.trigger('click')
  await flushPromises()
  const last = fetchMock.mock.calls.filter(([url]) => String(url).includes('/api/search')).pop()!
  expect(parseRequest(last[1]).jsonArg.facetFilters).toEqual({ [ORG_IRI.parent]: [PARENT] })
  expect(wrapper.find('.person-chip').text()).toBe('上级机构：总部')
  await wrapper.findAll('.person-tabs button')[1].trigger('click')
  expect(wrapper.find('.person-result-card').text()).toContain('010-1234')
})

test('organization list creates an organization and opens it', async () => {
  const { wrapper, router, fetchMock } = await mountList()
  await wrapper.findAll('.person-result-bar button').find((item) => item.text().replace(/\s/g, '') === '新建')!.trigger('click')
  await flushPromises()
  expect(wrapper.find('.ant-modal').text()).toContain('新建机构')
  await wrapper.find('.ant-modal-footer .ant-btn-primary').trigger('click')
  await flushPromises()
  expect(fetchMock.mock.calls.some(([url, init]) => (
    String(url).endsWith('/api/orgs/create') &&
    init?.method === 'POST' &&
    parseRequest(init).generalArgument.userId === 1
  ))).toBe(true)
  expect(decodeURIComponent(router.currentRoute.value.path)).toContain(CHILD)
})
