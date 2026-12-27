import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import OrgStructurePage from './OrgStructurePage.vue'

const NAME = 'https://schema.org/name'
const PARENT = 'https://schema.org/parentOrganization'
const TYPE = 'https://archive.local/ontology/archive#organizationType'
const SUBTITLE = 'https://archive.local/ontology/archive#structureSubtitle'
const BASIS = 'https://archive.local/ontology/archive#structureBasis'
const CHART = 'https://archive.local/ontology/archive#orgChartNode'
const PARTY = 'https://archive.local/id/org/party'
const STATE = 'https://archive.local/id/org/state'
const SPORT = 'https://archive.local/id/org/sport'
const PERSON = 'https://archive.local/id/person/1'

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

const orgs = [
  {
    iri: PARTY,
    type: 'Organization',
    displayName: '朝鲜劳动党权力架构',
    publicValues: { [NAME]: '朝鲜劳动党权力架构', [TYPE]: '权力架构' }
  },
  {
    iri: STATE,
    type: 'Organization',
    displayName: '朝鲜国家政权架构',
    publicValues: { [NAME]: '朝鲜国家政权架构', [PARENT]: PARTY, [TYPE]: '权力架构' }
  },
  {
    iri: SPORT,
    type: 'Organization',
    displayName: '体育组织',
    publicValues: { [NAME]: '体育组织' }
  }
]

async function mountPage(path = '/orgs') {
  session()
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    if (url.includes('/api/search') && url.includes('type=Organization')) {
      const q = new URL(url, 'http://local').searchParams.get('q') || ''
      const items = orgs.filter((item) => !q || String(item.publicValues[NAME]).includes(q))
      return json({ items, total: items.length, page: 1, size: 100 })
    }
    if (url.includes('/api/search') && url.includes('type=Person')) {
      return json({
        items: [{
          iri: PERSON,
          type: 'Person',
          displayName: '金正恩',
          publicValues: {
            [NAME]: '金正恩',
            'https://schema.org/jobTitle': '总书记',
            'https://schema.org/image': 'https://example.com/kim.png'
          }
        }],
        total: 1,
        page: 1,
        size: 100
      })
    }
    if (url.includes('/api/ontology/schema')) {
      return json({ type: 'Organization', version: '1', properties: [] })
    }
    if (url.includes('/api/ontology/options') || url.includes('/api/tags') || url.includes('/tags')) {
      return json(url.includes('tags') ? [] : {})
    }
    if (url.includes('/api/me')) {
      return json({ userId: 1, loginName: 'admin', trueName: '管理员', departmentId: 1, roles: ['ADMIN'], permissions: ['*'] })
    }
    if (url.includes('/api/archives/')) {
      const iri = decodeURIComponent(url.split('/api/archives/')[1].split('/tags')[0])
      return json({
        iri,
        type: 'Organization',
        publicValues: {
          [NAME]: iri === PARTY ? '朝鲜劳动党权力架构' : '体育组织',
          [SUBTITLE]: '朝鲜公开权力结构与人员职务 | A4横向 | 2026年10月13日核查版',
          [BASIS]: '二月首届全会名单',
          [CHART]: [
            { name: '金正恩', role: '总书记；政治局常委；党中央军委委员长', level: 1, order: 1, emphasis: true },
            { name: '政治局常务委员会', role: '金正恩、朴泰成、赵甬元、李日焕', level: 2, order: 1 }
          ]
        },
        privateValues: {}
      })
    }
    return json({})
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/orgs', component: OrgStructurePage },
      { path: '/archives/:iri(.*)', component: OrgStructurePage, props: true },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(OrgStructurePage, {
    props: path.startsWith('/archives/') ? { iri: path.replace('/archives/', '') } : {},
    global: { plugins: [router] }
  })
  await flushPromises()
  return { wrapper, router }
}

test('organization archive page matches the prototype layout', async () => {
  const { wrapper } = await mountPage()
  expect(wrapper.text()).toContain('按机构类型')
  expect(wrapper.text()).toContain('按字母顺序')
  expect(wrapper.find('input').attributes('placeholder')).toBe('请输入关键字（回车查询）')
  expect(wrapper.text()).toContain('朝鲜劳动党权力架构')
  expect(wrapper.text()).toContain('全部机构')
  expect(wrapper.text()).toContain('体育组织')
  expect(wrapper.find('h1').text()).toBe('朝鲜劳动党权力架构')
  expect(wrapper.text()).toContain('朝鲜公开权力结构与人员职务')
  expect(wrapper.text()).toContain('依据：')
  expect(wrapper.text()).toContain('二月首届全会名单')
  expect(wrapper.text()).toContain('权力金字塔')
  expect(wrapper.text()).toContain('政治局常务委员会')
  expect(wrapper.text()).toContain('关键人物')
  expect(wrapper.text()).toContain('金正恩')
})

test('letter tab, keyword search and tree selection update the structure view', async () => {
  const { wrapper, router } = await mountPage()
  await wrapper.findAll('button').find((button) => button.text() === '按字母顺序')!.trigger('click')
  expect(wrapper.text()).toContain('体')
  expect(wrapper.text()).toContain('朝')

  const input = wrapper.find('input')
  await input.setValue('体育')
  await input.trigger('keydown.enter')
  await flushPromises()
  expect(wrapper.text()).toContain('体育组织')
  expect(wrapper.text()).not.toContain('朝鲜国家政权架构')

  await wrapper.findAll('button.tree-node').find((button) => button.text().includes('体育组织'))!.trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toContain('/archives/')
})
