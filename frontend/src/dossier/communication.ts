export const channels = [
  { value: 'call', label: '通话' },
  { value: 'sms', label: '短信' },
  { value: 'email', label: '邮件' },
  { value: 'im', label: '即时通讯' }
]

export function directionLabel(channel: string, direction: string): string {
  if (direction === 'outbound') return channel === 'call' ? '呼出' : '发出'
  if (direction === 'inbound') return channel === 'call' ? '呼入' : '收到'
  return '未知'
}
