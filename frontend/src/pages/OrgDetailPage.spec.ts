import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

const NAME = 'https://schema.org/name'
const FIRST = 'https://archive.local/id/org/1'
const SECOND = 'https://archive.local/id/org/2'

async function mountOrg() {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo) => {
    const url = String(input)
    let data: unknown = []
    if (url.includes('/api/ontology/schema')) {
      data = { type: 'Organization', version: '1', properties: [] }
    } else if (url.includes('/api/ontology/options') || url.includes('/api/tags') || url.includes('/tags')) {
      data = url.includes('tags') ? [] : {}
    } else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles: ['ADMIN'], permissions: [] }
    } else if (url.includes('/api/search') && url.includes('type=Organization')) {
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
      data = { items: [], total: 0, page: 1, size: 100 }
    } else if (url.includes('/api/archives/')) {
      const iri = decodeURIComponent(url.split('/api/archives/')[1])
      data = { iri, type: 'Organization', publicValues: { [NAME]: iri === FIRST ? '机构一' : '机构二' }, privateValues: {} }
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

test('organization detail uses the prototype structure layout', async () => {
  const { wrapper } = await mountOrg()
  expect(wrapper.text()).toContain('按机构类型')
  expect(wrapper.text()).toContain('权力金字塔')
  expect(wrapper.text()).toContain('关键人物')
  expect(wrapper.find('h1').text()).toBe('机构一')
  expect(wrapper.text()).not.toContain('关系图谱')
  expect(wrapper.text()).not.toContain('通联行为')
})

test('switching to another organization reloads the structure view', async () => {
  const { wrapper } = await mountOrg()
  await wrapper.setProps({ iri: encodeURIComponent(SECOND) })
  await flushPromises()
  expect(wrapper.find('h1').text()).toBe('机构二')
})
