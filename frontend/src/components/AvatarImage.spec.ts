import { flushPromises, mount } from '@vue/test-utils'
import AvatarImage from './AvatarImage.vue'
import { binaryEnvelope, parseRequest } from '../test-helpers'

test('avatar image fetches protected archive avatar with session headers', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  const fetchMock = vi.fn(async () => binaryEnvelope('avatar.png', 'image/png', 'png'))
  vi.stubGlobal('fetch', fetchMock)
  vi.stubGlobal('URL', {
    createObjectURL: vi.fn(() => 'blob:avatar'),
    revokeObjectURL: vi.fn()
  })

  const wrapper = mount(AvatarImage, {
    props: { src: '/api/avatars/avatar-1', fallback: '赵' }
  })
  await flushPromises()

  expect(fetchMock).toHaveBeenCalled()
  const firstCall = fetchMock.mock.calls[0] as unknown as [RequestInfo, RequestInit]
  expect(String(firstCall[0])).toBe('/DynamicOntologyArchiveService/rest/api/avatars/avatar-1')
  expect(firstCall[1]?.method).toBe('POST')
  expect(new Headers(firstCall[1]?.headers).get('tgt')).toBe('mock-tgt-admin')
  expect(parseRequest(firstCall[1]).jsonArg).toEqual({})
  expect(parseRequest(firstCall[1]).generalArgument).toEqual({
    userId: 1,
    loginName: 'admin',
    userIp: '127.0.0.1'
  })
  expect(wrapper.find('img').attributes('src')).toBe('blob:avatar')
})

test('avatar image falls back to initial when source is empty', () => {
  const wrapper = mount(AvatarImage, {
    props: { src: '', fallback: '赵' }
  })
  expect(wrapper.text()).toContain('赵')
  expect(wrapper.find('img').exists()).toBe(false)
})
