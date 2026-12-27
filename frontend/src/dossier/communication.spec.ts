import { directionLabel } from './communication'

test('direction wording depends on the channel', () => {
  expect(['outbound', 'inbound', 'unknown'].map((item) => directionLabel('call', item))).toEqual(['呼出', '呼入', '未知'])
  for (const channel of ['sms', 'email', 'im']) {
    expect(['outbound', 'inbound', 'unknown'].map((item) => directionLabel(channel, item))).toEqual(['发出', '收到', '未知'])
  }
  expect(directionLabel('call', '')).toBe('未知')
})
