import { formatTime } from './formatTime'

test('formats valid times and keeps invalid ones as entered', () => {
  const time = '2026-12-01T10:00:00Z'
  expect(formatTime(time)).toBe(new Date(time).toLocaleString())
  expect(formatTime('时间不详')).toBe('时间不详')
  expect(formatTime('')).toBe('')
})
