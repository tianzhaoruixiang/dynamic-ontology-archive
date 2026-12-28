import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

const NAME = 'https://schema.org/name'
const FIRST = 'https://archive.local/id/org/1'
const SECOND = 'https://archive.local/id/org/2'

async function mountOrg() {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const names: Record<string, unknown> = { [FIRST]: '机构一', [SECOND]: '机构二' }
  const writes: { iri: string; body: Record<string, unknown> }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/ontology/schema')) {
      data = {
        type: 'Organization', version: '1',
        properties: [{
          iri: NAME, name: 'name', label: '名称', valueType: 'string', multiValued: false, required: true,
          deprecated: false, group: '', order: 1, showInDetail: true, showInList: true, searchable: true
        },
          {
            iri: 'https://schema.org/taxID', name: 'taxID', label: '税号', valueType: 'string',
            multiValued: false, required: false, deprecated: false, group: '基本信息', order: 2,
            showInDetail: true, showInList: true, searchable: true
          }]
      }
    } else if (url.includes('/api/ontology/options')) data = {}
    else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles: ['ADMIN'], permissions: [] }
    } else if (url.includes('/api/archives/') && !url.includes('/tags')) {
      const iri = decodeURIComponent(url.split('/api/archives/')[1])
      if (init?.method === 'PUT') {
        const body = JSON.parse(String(init.body))
        writes.push({ iri, body })
        names[iri] = body[NAME]
      }
      data = { iri, type: 'Organization', publicValues: { [NAME]: names[iri] }, privateValues: {} }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: { template: '<div />' } }]
  })
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(FIRST) },
    global: { plugins: [router] }
  })
  const loadingText = wrapper.text()
  await flushPromises()
  const button = (text: string) => wrapper.findAll('button').find((item) => item.text() === text)
  const publicForm = () => wrapper.findAllComponents(SchemaForm)[0]
  return { wrapper, writes, button, publicForm, loadingText, router }
}

test('organization wording is used before and after loading', async () => {
  const { wrapper, loadingText, button, router } = await mountOrg()
  expect(loadingText).not.toContain('人物')
  expect(wrapper.find('.dossier-side .muted').text()).toBe('组织机构')
  await button('返回列表')!.trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/orgs')
})

test('organization detail reads first and hides empty fields', async () => {
  const { wrapper, button } = await mountOrg()
  expect(wrapper.text()).toContain('机构一')
  expect(wrapper.findAllComponents(SchemaForm)).toHaveLength(0)
  expect(wrapper.text()).toContain('编辑公开层')
  expect(wrapper.text()).toContain('当前没有私有补充')
  expect(wrapper.text()).not.toContain('税号')
  await button('编辑公开层')!.trigger('click')
  expect(wrapper.findAllComponents(SchemaForm).length).toBeGreaterThan(0)
})

test('saving the public layer leaves edit mode and shows the saved value', async () => {
  const { wrapper, writes, button, publicForm } = await mountOrg()
  await button('编辑公开层')!.trigger('click')
  publicForm().vm.$emit('update:values', { [NAME]: ['新名称'] })
  await button('保存公开层')!.trigger('click')
  await flushPromises()
  expect(writes).toEqual([{ iri: FIRST, body: { [NAME]: ['新名称'] } }])
  expect(button('保存公开层')).toBeUndefined()
  expect(button('编辑公开层')).toBeTruthy()
  expect(wrapper.find('h2').text()).toBe('新名称')
})

test('organization detail shows related archive names instead of raw identifiers', async () => {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const employee = 'https://schema.org/employee'
  const personIri = 'https://archive.local/id/person/480fe23c-6a7b-4f1a-a872-25f40607d561'
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/ontology/schema')) {
      data = {
        type: 'Organization', version: '1',
        properties: [
          {
            iri: NAME, name: 'name', label: '名称', valueType: 'string', multiValued: false, required: true,
            deprecated: false, group: '', order: 1, showInDetail: true, showInList: true, searchable: true
          },
          {
            iri: employee, name: 'employee', label: '员工', valueType: 'object', multiValued: true, required: false,
            deprecated: false, group: '关系', order: 2, showInDetail: true, showInList: false, searchable: false
          }
        ]
      }
    } else if (url.includes('/api/ontology/options')) {
      data = { [employee]: [{ value: personIri, label: '陈晓东' }] }
    } else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles: ['ADMIN'], permissions: [] }
    } else if (url.includes('/api/archives/') && !url.includes('/tags')) {
      data = { iri: FIRST, type: 'Organization', publicValues: { [NAME]: '华辰科技公司' }, privateValues: { [employee]: [personIri] } }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: { template: '<div />' } }]
  })
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(FIRST) },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.find('.dossier-side').text()).not.toContain(personIri)
  expect(wrapper.text()).toContain('陈晓东')
  expect(wrapper.text()).not.toContain(personIri)
  expect(wrapper.findAll('.schema-group').map((node) => node.text())).toContain('关系')
})

test('organization detail shows filled boolean fields as 是 or 否', async () => {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const listed = 'https://archive.local/ontology/listed'
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/ontology/schema')) {
      data = {
        type: 'Organization', version: '1',
        properties: [
          {
            iri: NAME, name: 'name', label: '名称', valueType: 'string', multiValued: false, required: true,
            deprecated: false, group: '', order: 1, showInDetail: true, showInList: true, searchable: true
          },
          {
            iri: listed, name: 'listed', label: '上市', valueType: 'boolean', multiValued: false, required: false,
            deprecated: false, group: '基本信息', order: 2, showInDetail: true, showInList: true, searchable: false
          }
        ]
      }
    } else if (url.includes('/api/ontology/options')) data = {}
    else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles: ['ADMIN'], permissions: [] }
    } else if (url.includes('/api/archives/') && !url.includes('/tags')) {
      data = { iri: FIRST, type: 'Organization', publicValues: { [NAME]: '机构一', [listed]: 'true' }, privateValues: {} }
    }
    return new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: { template: '<div />' } }]
  })
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(FIRST) },
    global: { plugins: [router] }
  })
  await flushPromises()
  expect(wrapper.findAllComponents(SchemaForm)).toHaveLength(0)
  expect(wrapper.text()).toContain('上市')
  expect(wrapper.text()).toContain('是')
  expect(wrapper.text()).not.toContain('true')
  expect(wrapper.text()).not.toContain('false')
})

test('switching to another organization resets edit mode and draft', async () => {
  const { wrapper, writes, button, publicForm } = await mountOrg()
  await button('编辑公开层')!.trigger('click')
  publicForm().vm.$emit('update:values', { [NAME]: ['未保存的草稿'] })
  await wrapper.setProps({ iri: encodeURIComponent(SECOND) })
  await flushPromises()
  expect(wrapper.find('h2').text()).toBe('机构二')
  expect(button('保存公开层')).toBeUndefined()
  await button('编辑公开层')!.trigger('click')
  await button('保存公开层')!.trigger('click')
  await flushPromises()
  expect(writes).toEqual([{ iri: SECOND, body: { [NAME]: ['机构二'] } }])
})
