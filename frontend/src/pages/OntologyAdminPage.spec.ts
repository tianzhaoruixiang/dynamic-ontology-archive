import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import OntologyAdminPage from './OntologyAdminPage.vue'

function stubRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/ontology', component: OntologyAdminPage },
      { path: '/persons', component: { template: '<div>persons</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
}

test('record property shows its value type as text while other local types stay selectable', async () => {
  const property = (name: string, label: string, valueType: string) => ({
    iri: `https://archive.local/ontology/archive#${name}`,
    label,
    valueType,
    group: '基本信息',
    order: 1,
    showInDetail: true,
    showInList: false,
    searchable: false,
    multiValued: true,
    required: false,
    deprecated: false
  })
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const data = String(input).includes('/api/ontology/schema')
      ? {
          type: 'Person',
          version: '1',
          properties: [property('researchReport', '研究报告', 'record'), property('riskLevel', '风险等级', 'string')]
        }
      : []
    return new Response(JSON.stringify({ code: 0, data, message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/ontology')
  await router.isReady()
  const wrapper = mount(OntologyAdminPage, { global: { plugins: [router] } })
  await flushPromises()
  const row = (name: string) => wrapper.find(`tr[data-row-key="https://archive.local/ontology/archive#${name}"]`)
  expect(row('researchReport').find('.ant-select').exists()).toBe(false)
  expect(row('researchReport').text()).toContain('record')
  expect(row('riskLevel').find('.ant-select').exists()).toBe(true)
})

test('ontology admin lists extract proposals and pending facts', async () => {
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
    if (url.includes('/api/ontology/proposals') && !url.includes('/reject') && !url.includes('/update')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          iri: 'https://archive.local/ontology/archive#riskLevel',
          subjectType: 'Person',
          proposedName: 'riskLevel',
          label: '风险等级',
          valueType: 'string',
          multiValued: false,
          status: 'draft',
          evidence: '风险高'
        }],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/pending-facts')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [{
          id: 'pf-1',
          subjectIri: 'https://archive.local/id/person/1',
          propertyIri: 'https://archive.local/ontology/archive#riskLevel',
          value: '高',
          confidence: 0.96,
          layer: 'private',
          status: 'pending'
        }],
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/ontology')
  await router.isReady()
  const wrapper = mount(OntologyAdminPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(wrapper.text()).toContain('抽取提出的属性建议')
  expect(wrapper.findAll('input').some((input) => input.element.value === '风险等级')).toBe(true)
  expect(wrapper.text()).toContain('待发布事实')
  expect(wrapper.text()).toContain('高')
})
