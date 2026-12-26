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
