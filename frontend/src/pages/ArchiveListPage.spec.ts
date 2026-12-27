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

test('list page shows visible display name when public name is empty', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '3',
    loginName: 'lisi',
    tgt: 'mock-tgt-lisi'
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
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          items: [{
            iri: 'https://archive.local/id/person/private-only',
            type: 'Person',
            displayName: '王五',
            publicValues: {}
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

  expect(wrapper.text()).toContain('王五')
  expect(wrapper.text()).not.toContain('https://archive.local/id/person/private-only')
})

test('person list cards show gender, age, nationality and identifier', async () => {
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
            {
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
            },
            {
              iri: 'https://schema.org/gender',
              name: 'gender',
              label: '性别',
              valueType: 'string',
              multiValued: true,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 6,
              showInDetail: true,
              showInList: true,
              searchable: true
            },
            {
              iri: 'https://schema.org/birthDate',
              name: 'birthDate',
              label: '出生日期',
              valueType: 'date',
              multiValued: true,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 7,
              showInDetail: true,
              showInList: false,
              searchable: true
            },
            {
              iri: 'https://schema.org/nationality',
              name: 'nationality',
              label: '国籍',
              valueType: 'string',
              multiValued: true,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 8,
              showInDetail: true,
              showInList: false,
              searchable: true
            },
            {
              iri: 'https://schema.org/identifier',
              name: 'identifier',
              label: '标识',
              valueType: 'string',
              multiValued: true,
              required: false,
              deprecated: false,
              group: '基本信息',
              order: 9,
              showInDetail: true,
              showInList: true,
              searchable: true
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
      return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: {
          items: [{
            iri: 'https://archive.local/id/person/basic',
            type: 'Person',
            publicValues: {
              'https://schema.org/name': ['张衡鉴'],
              'https://schema.org/gender': ['男'],
              'https://schema.org/birthDate': ['1984-05-01'],
              'https://schema.org/nationality': ['中国'],
              'https://schema.org/identifier': ['110101198405011234']
            }
          }],
          total: 1,
          page: 1,
          size: 20
        },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: [], message: 'success' }), { status: 200 })
  }))

  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(ArchiveListPage, {
    props: { type: 'Person' },
    global: { plugins: [router] }
  })
  await flushPromises()

  const card = wrapper.find('.archive-card')
  expect(card.exists()).toBe(true)
  expect(card.text()).toContain('张衡鉴')
  expect(card.text()).toContain('性别')
  expect(card.text()).toContain('男')
  expect(card.text()).toContain('年龄')
  expect(card.text()).toContain('42')
  expect(card.text()).toContain('国籍')
  expect(card.text()).toContain('中国')
  expect(card.text()).toContain('证件号码')
  expect(card.text()).toContain('110101198405011234')
})

test('person list reveals governance subnav after clicking the governance button', async () => {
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
    if (url.includes('/api/ontology/schema')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { type: 'Person', version: '1', properties: [] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options') || url.includes('/api/tags')) {
      return new Response(JSON.stringify({ code: 0, data: url.includes('/api/tags') ? [] : {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { items: [], total: 0, page: 1, size: 20 },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/persons', component: ArchiveListPage, props: { type: 'Person' } },
      { path: '/tags', component: { template: '<div>tags</div>' } },
      { path: '/import', component: { template: '<div>import</div>' } },
      { path: '/reviews', component: { template: '<div>reviews</div>' } },
      { path: '/ontology', component: { template: '<div>ontology</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(ArchiveListPage, {
    props: { type: 'Person' },
    global: { plugins: [router] }
  })
  await flushPromises()

  expect(wrapper.text().replace(/\s/g, '')).toContain('治理')
  expect(wrapper.text()).not.toContain('标签授权')
  const governanceButton = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('治理'))
  expect(governanceButton).toBeTruthy()
  await governanceButton!.trigger('click')
  await flushPromises()

  expect(wrapper.text()).toContain('标签授权')
  expect(wrapper.text()).toContain('导入抽取')
  expect(wrapper.text()).toContain('审核中心')
  expect(wrapper.text()).toContain('本体管理')
})

test('organization list does not show governance entry', async () => {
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
        data: { type: 'Organization', version: '1', properties: [] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options') || url.includes('/api/tags')) {
      return new Response(JSON.stringify({ code: 0, data: url.includes('/api/tags') ? [] : {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { items: [], total: 0, page: 1, size: 20 },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  }))

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/orgs', component: ArchiveListPage, props: { type: 'Organization' } },
      { path: '/login', component: { template: '<div>login</div>' } }
    ]
  })
  await router.push('/orgs')
  await router.isReady()
  const wrapper = mount(ArchiveListPage, {
    props: { type: 'Organization' },
    global: { plugins: [router] }
  })
  await flushPromises()

  expect(wrapper.text()).toContain('机构档案')
  expect(wrapper.findAll('button').some((button) => button.text().replace(/\s/g, '').includes('治理'))).toBe(false)
})

test('list page shows all visible tags as top filters and searches by clicked tag', async () => {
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
        data: { type: 'Person', version: '1', properties: [] },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/ontology/options')) {
      return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
    }
    if (url.includes('/api/tags')) {
      return new Response(JSON.stringify({
        code: 0,
        data: [
          { id: 'tag-1', name: '重点关注', ownerUserId: 1 },
          { id: 'tag-2', name: '待核实', ownerUserId: 1 }
        ],
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/search')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { items: [], total: 0, page: 1, size: 20 },
        message: 'success'
      }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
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

  expect(wrapper.find('.tag-filter').exists()).toBe(true)
  expect(wrapper.find('.tag-filter').text()).toContain('全部')
  expect(wrapper.find('.tag-filter').text()).toContain('重点关注')
  expect(wrapper.find('.tag-filter').text()).toContain('待核实')
  expect(wrapper.find('.filter-bar').text()).not.toContain('标签')

  const tagButton = wrapper.findAll('.tag-filter button').find((button) => button.text().includes('重点关注'))
  expect(tagButton).toBeTruthy()
  await tagButton!.trigger('click')
  await flushPromises()

  const secondTag = wrapper.findAll('.tag-filter button').find((button) => button.text().includes('待核实'))
  expect(secondTag).toBeTruthy()
  await secondTag!.trigger('click')
  await flushPromises()

  const searchCalls = fetchMock.mock.calls.map((call) => String(call[0])).filter((url) => url.includes('/api/search'))
  expect(searchCalls.some((url) => url.includes('tag=tag-1'))).toBe(true)
  expect(searchCalls.some((url) => url.includes('tag=tag-1') && url.includes('tag=tag-2'))).toBe(true)
  expect(wrapper.findAll('.tag-chip.active').map((chip) => chip.text())).toEqual(['重点关注', '待核实'])
})
