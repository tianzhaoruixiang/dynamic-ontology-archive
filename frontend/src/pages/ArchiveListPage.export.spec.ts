import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { binaryEnvelope, parseRequest, requestJsonArg } from '../test-helpers'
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

test('list page can submit async export for current search', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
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
    if (url.endsWith('/api/exports') && init?.method === 'POST') {
      return new Response(JSON.stringify({
        code: 0,
        data: { jobId: 'job-1', status: 'queued' },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/exports/job-1') && !url.endsWith('/file')) {
      return new Response(JSON.stringify({
        code: 0,
        data: { jobId: 'job-1', status: 'completed', total: 0 },
        message: 'success'
      }), { status: 200 })
    }
    if (url.includes('/api/exports/job-1/file')) {
      return binaryEnvelope('persons.csv', 'text/csv;charset=UTF-8', 'IRI,显示名\n')
    }
    return new Response(JSON.stringify({ code: 0, data: {}, message: 'success' }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  vi.stubGlobal('URL', {
    createObjectURL: vi.fn(() => 'blob:export'),
    revokeObjectURL: vi.fn()
  })

  const router = stubRouter()
  await router.push('/persons')
  await router.isReady()
  const wrapper = mount(ArchiveListPage, {
    props: { type: 'Person' },
    global: { plugins: [router] }
  })
  await flushPromises()

  const exportButton = wrapper.findAll('button').find((button) => button.text().replace(/\s/g, '').includes('导出'))
  expect(exportButton).toBeTruthy()
  await exportButton!.trigger('click')
  await flushPromises()
  await new Promise((resolve) => setTimeout(resolve, 200))
  await flushPromises()

  const exportPost = fetchMock.mock.calls.find((call) => String(call[0]).endsWith('/api/exports'))
  expect(exportPost).toBeTruthy()
  expect(exportPost![1]?.method).toBe('POST')
  expect(requestJsonArg(exportPost![1])).toMatchObject({ type: 'Person' })
  expect(parseRequest(exportPost![1]).generalArgument).toEqual({
    userId: 1,
    loginName: 'admin',
    userIp: '127.0.0.1'
  })
  const fileCall = fetchMock.mock.calls.find((call) => String(call[0]).includes('/api/exports/job-1/file'))
  expect(fileCall?.[1]?.method).toBe('POST')
})
