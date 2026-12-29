import { fetchAttachment, loadSession, saveSession, uploadAttachment } from './archive'
import { base64Of, binaryEnvelope, parseRequest, readBlobText } from '../test-helpers'

const SESSION = { userId: '2', loginName: 'zhangsan', tgt: 'tgt-1' }

beforeEach(() => saveSession(SESSION))

afterEach(() => {
  localStorage.clear()
  vi.unstubAllGlobals()
})

function stubFetch(response: Response) {
  const calls: { url: string; init?: RequestInit }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    calls.push({ url: String(input), init })
    return response
  }))
  return calls
}

function expectSession(init?: RequestInit) {
  const headers = new Headers(init?.headers)
  expect(headers.get('tgt')).toBe(SESSION.tgt)
  const { generalArgument } = parseRequest(init)
  expect(generalArgument).toEqual({ userId: 2, loginName: SESSION.loginName, userIp: '127.0.0.1' })
}

function unauthorized() {
  return new Response(JSON.stringify({ code: 401, message: '登录已过期' }), { status: 401 })
}

test('uploadAttachment posts the file with session headers and clears the session on 401', async () => {
  const file = new File(['x'], 'a.pdf', { type: 'application/pdf' })
  const calls = stubFetch(new Response(JSON.stringify({ code: 0, data: { url: '/api/attachments/1' } })))
  expect(await uploadAttachment('https://archive.local/id/person/1', file)).toEqual({ url: '/api/attachments/1' })
  expect(calls[0].url).toBe(
    '/DynamicOntologyArchiveService/rest/api/archives/https%3A%2F%2Farchive.local%2Fid%2Fperson%2F1/attachments'
  )
  expect(calls[0].init?.method).toBe('POST')
  expect(parseRequest(calls[0].init).jsonArg).toEqual({
    fileName: 'a.pdf',
    contentType: 'application/pdf',
    contentBase64: base64Of('x')
  })
  expectSession(calls[0].init)

  stubFetch(unauthorized())
  await expect(uploadAttachment('p1', file)).rejects.toMatchObject({ status: 401, code: 401, message: '登录已过期' })
  expect(loadSession()).toBeNull()
})

test('fetchAttachment reads the file with session headers and clears the session on 401', async () => {
  const calls = stubFetch(binaryEnvelope('att-1.txt', 'text/plain', '内容'))
  const blob = await fetchAttachment('/api/attachments/1')
  expect(blob.type).toBe('text/plain')
  expect(await readBlobText(blob)).toBe('内容')
  expect(calls[0].url).toBe('/DynamicOntologyArchiveService/rest/api/attachments/1')
  expect(calls[0].init?.method).toBe('POST')
  expect(parseRequest(calls[0].init).jsonArg).toEqual({})
  expectSession(calls[0].init)

  stubFetch(unauthorized())
  await expect(fetchAttachment('/api/attachments/1')).rejects.toMatchObject({
    status: 401, code: 401, message: '登录已过期'
  })
  expect(loadSession()).toBeNull()
})
