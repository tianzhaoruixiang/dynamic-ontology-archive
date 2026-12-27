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
  expect(loadingText).toContain('机构卷宗 · 公开事实与私有补充按层展示')
  expect(loadingText).not.toContain('人物')
  expect(wrapper.find('.page-lead').text()).toBe('机构卷宗 · 公开事实与私有补充按层展示')
  expect(wrapper.find('.dossier-side .muted').text()).toBe('组织机构')
  await button('返回列表')!.trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/orgs')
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
