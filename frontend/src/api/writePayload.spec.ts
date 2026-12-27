import { writableValues } from './writePayload'

test('saving filters out deprecated properties', () => {
  const schema = {
    type: 'Person',
    version: '1',
    properties: [
      { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
      { iri: 'https://schema.org/award', name: 'award', label: '旧奖项', valueType: 'string', multiValued: false, required: false, deprecated: true, group: '其他', order: 2, showInDetail: true, showInList: false, searchable: false }
    ]
  }
  expect(writableValues(schema, {
    'https://schema.org/name': '赵六',
    'https://schema.org/award': '旧奖'
  })).toEqual({
    'https://schema.org/name': ['赵六']
  })
})
