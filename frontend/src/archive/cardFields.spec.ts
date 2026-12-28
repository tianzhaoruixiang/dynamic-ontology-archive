import { ageFromBirthDate, personCardFields, schemaCardFields } from './cardFields'
import type { ArchiveListItem, UiSchema } from '../api/archive'

const schema: UiSchema = {
  type: 'Person',
  version: '1',
  properties: [
    {
      iri: 'https://schema.org/name',
      name: 'name',
      label: '显示名',
      valueType: 'string',
      multiValued: true,
      required: true,
      deprecated: false,
      group: '基本信息',
      order: 1,
      showInDetail: true,
      showInList: true,
      searchable: true
    },
    {
      iri: 'https://schema.org/jobTitle',
      name: 'jobTitle',
      label: '职务',
      valueType: 'string',
      multiValued: true,
      required: false,
      deprecated: false,
      group: '任职与教育',
      order: 30,
      showInDetail: true,
      showInList: true,
      searchable: true
    }
  ]
}

test('ageFromBirthDate uses calendar age on the given day', () => {
  expect(ageFromBirthDate(['1984-05-01'], new Date(2026, 11, 27))).toBe('42')
  expect(ageFromBirthDate('1984-12-28', new Date(2026, 11, 27))).toBe('41')
  expect(ageFromBirthDate('not-a-date', new Date(2026, 11, 27))).toBe('')
})

test('personCardFields prefers gender age nationality and identifier', () => {
  const record: ArchiveListItem = {
    iri: 'https://archive.local/id/person/1',
    type: 'Person',
    publicValues: {
      'https://schema.org/name': ['张衡鉴'],
      'https://schema.org/gender': ['男'],
      'https://schema.org/birthDate': ['1984-05-01'],
      'https://schema.org/nationality': ['中国'],
      'https://schema.org/identifier': ['110101198405011234'],
      'https://schema.org/jobTitle': ['研究员']
    }
  }
  expect(personCardFields(record, schema, {}, new Date(2026, 11, 27))).toEqual([
    { key: 'https://schema.org/gender', label: '性别', value: '男' },
    { key: 'age', label: '年龄', value: '42' },
    { key: 'https://schema.org/nationality', label: '国籍', value: '中国' },
    { key: 'https://schema.org/identifier', label: '证件号码', value: '110101198405011234' },
    { key: 'https://schema.org/jobTitle', label: '职务', value: '研究员' }
  ])
})

const orgSchema: UiSchema = {
  type: 'Organization',
  version: '1',
  properties: [
    {
      iri: 'https://schema.org/name',
      name: 'name',
      label: '显示名',
      valueType: 'string',
      multiValued: true,
      required: true,
      deprecated: false,
      group: '基本信息',
      order: 1,
      showInDetail: true,
      showInList: true,
      searchable: true
    },
    {
      iri: 'https://schema.org/taxID',
      name: 'taxID',
      label: '税号',
      valueType: 'string',
      multiValued: false,
      required: false,
      deprecated: false,
      group: '基本信息',
      order: 2,
      showInDetail: true,
      showInList: true,
      searchable: true
    },
    {
      iri: 'https://schema.org/address',
      name: 'address',
      label: '所在地',
      valueType: 'string',
      multiValued: false,
      required: false,
      deprecated: false,
      group: '基本信息',
      order: 3,
      showInDetail: true,
      showInList: true,
      searchable: true
    }
  ]
}

test('schemaCardFields keeps only valued organization fields', () => {
  const record: ArchiveListItem = {
    iri: 'https://archive.local/id/org/1',
    type: 'Organization',
    publicValues: {
      'https://schema.org/name': ['衡鉴实验室'],
      'https://schema.org/taxID': ['91110000MA0000001X'],
      'https://schema.org/address': ['']
    }
  }
  expect(schemaCardFields(record, orgSchema, {})).toEqual([
    { key: 'https://schema.org/taxID', label: '税号', value: '91110000MA0000001X' }
  ])
})

test('schemaCardFields hides unknown placeholders', () => {
  const record: ArchiveListItem = {
    iri: 'https://archive.local/id/org/2',
    type: 'Organization',
    publicValues: {
      'https://schema.org/name': ['空机构'],
      'https://schema.org/taxID': ['未知'],
      'https://schema.org/address': ['__unknown__']
    }
  }
  expect(schemaCardFields(record, orgSchema, {})).toEqual([])
})
