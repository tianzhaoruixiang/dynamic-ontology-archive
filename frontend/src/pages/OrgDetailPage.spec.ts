import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { UiProperty } from '../api/archive'
import { ORG_IRI } from '../archive/orgStructure'
import { resolveOrgSections } from '../dossier/orgSections'
import { requestJsonArg } from '../test-helpers'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

enableAutoUnmount(afterEach)

const NAME = ORG_IRI.name
const FIRST = 'https://archive.local/id/org/1'
const SECOND = 'https://archive.local/id/org/2'
const PERSON = 'https://archive.local/id/person/1'

function property(iri: string, label: string, group: string, extra: Partial<UiProperty> = {}): UiProperty {
  return {
    iri, name: iri.split(/[/#]/).pop()!, label, valueType: 'string', multiValued: false, required: false, deprecated: false,
    group, order: 1, showInDetail: true, showInList: false, searchable: false, ...extra
  }
}

const properties = [
  property(NAME, '显示名', '基本信息'),
  property(ORG_IRI.organizationType, '机构类型', '基本信息'),
  property(ORG_IRI.parent, '上级机构', '组织关系', { valueType: 'object' }),
  property(ORG_IRI.basis, '依据', '组织结构'),
  property(ORG_IRI.orgChartNode, '权力金字塔', '组织结构', {
    valueType: 'record', multiValued: true,
    recordFields: [{ name: 'name', label: '节点名称', valueType: 'string', required: true, order: 1 }]
  }),
  property('https://archive.local/ontology/archive#orgWatch', '机构关注', '扩展')
]

async function mountOrg() {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/ontology/schema')) {
      data = { type: 'Organization', version: '1', properties }
    } else if (url.includes('/api/ontology/options') || url.includes('/api/tags') || url.includes('/tags')) {
      data = url.includes('tags') ? [] : { [ORG_IRI.parent]: [{ value: SECOND, label: '机构二' }] }
    } else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles: ['ADMIN'], permissions: ['*'] }
    } else if (url.includes('/api/search') && requestJsonArg(init).type === 'Organization') {
      data = {
        items: [
          { iri: FIRST, type: 'Organization', displayName: '机构一', publicValues: { [NAME]: '机构一' } },
          { iri: SECOND, type: 'Organization', displayName: '机构二', publicValues: { [NAME]: '机构二' } }
        ],
        total: 2,
        page: 1,
        size: 100
      }
    } else if (url.includes('/api/search')) {
      data = { items: [{ iri: PERSON, type: 'Person', publicValues: { [NAME]: '张三', [ORG_IRI.jobTitle]: '负责人' } }], total: 1, page: 1, size: 100 }
    } else if (url.includes('/api/archives/')) {
      const iri = decodeURIComponent(url.split('/api/archives/')[1])
      data = {
        iri, type: 'Organization', privateValues: { [ORG_IRI.basis]: '内部依据' },
        publicValues: iri === FIRST
          ? {
              [NAME]: '机构一', [ORG_IRI.organizationType]: '研究所', [ORG_IRI.parent]: SECOND,
              [ORG_IRI.orgChartNode]: [{ name: '领导班子', level: 1 }, { name: '业务部门', level: 2 }]
            }
          : { [NAME]: '机构二' }
      }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/archives/:iri(.*)', component: ArchiveDetailPage, props: true },
      { path: '/orgs', component: { template: '<div />' } }
    ]
  })
  await router.push('/archives/' + encodeURIComponent(FIRST))
  await router.isReady()
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(FIRST) },
    global: { plugins: [router] }
  })
  await flushPromises()
  return { wrapper, router }
}

test('organization detail uses the same dossier layout as person archives', async () => {
  const { wrapper, router } = await mountOrg()
  expect(wrapper.find('.person-dossier .dossier-side .archive-avatar.dossier').exists()).toBe(true)
  expect(wrapper.find('.dossier-side h2').text()).toBe('机构一')
  expect(wrapper.find('.dossier-facts').text()).toContain('机构二')
  expect(wrapper.findAll('.dossier-nav > button').map((item) => item.text())).toEqual(['基本信息', '权力金字塔', '关键人物', '组织关系', '联系方式', '其他信息'])
  expect(wrapper.findAll('.org-pyramid-node').map((item) => item.text())).toEqual(['领导班子', '业务部门'])
  expect(wrapper.find('#dossier-structure').text()).toContain('内部依据')
  expect(wrapper.find('#dossier-structure .private .private-mark').text()).toBe('私有')
  await wrapper.find('.org-person').trigger('click')
  await flushPromises()
  expect(decodeURIComponent(router.currentRoute.value.path)).toContain(PERSON)
  await wrapper.find('[data-test="back-to-list"]').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/orgs')
})

test('organization detail edits fields and pyramid nodes in modals', async () => {
  const { wrapper } = await mountOrg()
  await wrapper.find('#dossier-basic button').trigger('click')
  expect(wrapper.find('.ant-modal').text()).toContain('编辑基本信息')
  await wrapper.find('[data-test="cancel"]').trigger('click')
  await wrapper.find('.org-chart-edit .record-actions button').trigger('click')
  expect((wrapper.find('.ant-modal [data-field="name"]').element as HTMLInputElement).value).toBe('领导班子')
})

test('unmapped organization properties fall into the other section', () => {
  const sections = resolveOrgSections({ type: 'Organization', version: '1', properties })
  expect(sections.find((item) => item.key === 'other')!.fields.map((item) => item.label)).toEqual(['机构关注'])
  expect(sections.find((item) => item.key === 'structure')!.records.map((item) => item.iri)).toEqual([ORG_IRI.orgChartNode])
})

test('switching to another organization reloads the dossier', async () => {
  const { wrapper } = await mountOrg()
  await wrapper.setProps({ iri: encodeURIComponent(SECOND) })
  await flushPromises()
  expect(wrapper.find('.dossier-side h2').text()).toBe('机构二')
})
