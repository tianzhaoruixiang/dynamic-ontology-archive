import { UNKNOWN_FACET_VALUE, personCardTitle, personListFields, visibleFacetOptions } from './personList'

const record = {
  iri: 'https://archive.local/id/person/1',
  type: 'Person',
  displayName: '吴永展',
  publicValues: {
    'https://schema.org/name': '吴永展',
    'https://schema.org/gender': '男',
    'https://schema.org/nationality': '中国',
    'https://schema.org/worksFor': 'https://archive.local/id/org/1',
    'https://schema.org/jobTitle': '会长',
    'https://schema.org/birthDate': '1958-07-17',
    'https://schema.org/address': '平壤市中区域',
    'https://schema.org/identifier': '745220551',
    'https://schema.org/telephone': '13800000001',
    'https://archive.local/ontology/archive#wechatAccount': 'wx-1',
    'https://archive.local/ontology/archive#highestEducation': '大学本科',
    'https://archive.local/ontology/archive#maritalStatus': '已婚',
    'https://schema.org/email': 'a@example.com'
  }
}

test('identity tab shows id-card basic fields', () => {
  expect(personCardTitle(record)).toBe('吴永展')
  expect(personListFields(record, 'identity', {
    'https://archive.local/id/org/1': '朝鲜贸易促进委员会会长代表处'
  })).toEqual([
    { key: 'gender', label: '性别', value: '男' },
    { key: 'nationality', label: '国籍', value: '中国' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'address', label: '住址', value: '平壤市中区域' },
    { key: 'jobTitle', label: '职务', value: '会长' },
    { key: 'org', label: '所属组织', value: '朝鲜贸易促进委员会会长代表处' },
    { key: 'highestEducation', label: '最高学历', value: '大学本科' },
    { key: 'maritalStatus', label: '婚姻状况', value: '已婚' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])
})

test('comms and social tabs switch fields without using private values', () => {
  expect(personListFields(record, 'comms', {}).map((field) => field.label)).toEqual(['手机号', '微信账号'])
  expect(personListFields(record, 'social', {}).map((field) => field.label)).toEqual(['邮箱'])
})

test('comms tab reads visible contact values', () => {
  const visible = {
    ...record,
    publicValues: {},
    visibleValues: {
      'https://schema.org/telephone': '13600136004',
      'https://archive.local/ontology/archive#wechatAccount': 'zmy_ecust'
    }
  }
  expect(personListFields(visible, 'comms', {})).toEqual([
    { key: 'telephone', label: '手机号', value: '13600136004' },
    { key: 'wechat', label: '微信账号', value: 'zmy_ecust' }
  ])
})

test('identity tab joins every resolved worksFor organization name', () => {
  const multi = {
    ...record,
    publicValues: {
      ...record.publicValues,
      'https://schema.org/worksFor': [
        'https://archive.local/id/org/1',
        'https://archive.local/id/org/2'
      ]
    }
  }
  expect(personListFields(multi, 'identity', {
    'https://archive.local/id/org/1': '朝鲜贸易促进委员会会长代表处',
    'https://archive.local/id/org/2': '平壤贸易公司'
  })).toEqual([
    { key: 'gender', label: '性别', value: '男' },
    { key: 'nationality', label: '国籍', value: '中国' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'address', label: '住址', value: '平壤市中区域' },
    { key: 'jobTitle', label: '职务', value: '会长' },
    { key: 'org', label: '所属组织', value: '朝鲜贸易促进委员会会长代表处、平壤贸易公司' },
    { key: 'highestEducation', label: '最高学历', value: '大学本科' },
    { key: 'maritalStatus', label: '婚姻状况', value: '已婚' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])
})

test('identity tab falls back to resolved affiliation names and never shows a raw IRI', () => {
  const affiliated = {
    ...record,
    publicValues: {
      ...record.publicValues,
      'https://schema.org/worksFor': 'https://archive.local/id/org/missing',
      'https://schema.org/affiliation': [
        'https://archive.local/id/org/3',
        'https://archive.local/id/org/4'
      ]
    }
  }
  expect(personListFields(affiliated, 'identity', {
    'https://archive.local/id/org/3': '机构丙',
    'https://archive.local/id/org/4': '机构丁'
  })).toEqual([
    { key: 'gender', label: '性别', value: '男' },
    { key: 'nationality', label: '国籍', value: '中国' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'address', label: '住址', value: '平壤市中区域' },
    { key: 'jobTitle', label: '职务', value: '会长' },
    { key: 'org', label: '所属组织', value: '机构丙、机构丁' },
    { key: 'highestEducation', label: '最高学历', value: '大学本科' },
    { key: 'maritalStatus', label: '婚姻状况', value: '已婚' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])

  const unresolved = personListFields(affiliated, 'identity', {})
  expect(unresolved.map((field) => field.label)).toEqual([
    '性别', '国籍', '出生日期', '住址', '职务', '最高学历', '婚姻状况', '身份证号'
  ])
  expect(unresolved.map((field) => field.value).join('')).not.toContain('https://archive.local/')
})

test('identity tab prefers visible values and hides unknown placeholders', () => {
  const visible = {
    ...record,
    publicValues: {
      'https://schema.org/name': '吴永展'
    },
    visibleValues: {
      'https://schema.org/name': '吴永展',
      'https://schema.org/gender': '男',
      'https://schema.org/nationality': '未知',
      'https://schema.org/birthDate': '1958-07-17',
      'https://schema.org/address': '__unknown__',
      'https://schema.org/identifier': '745220551'
    }
  }
  expect(personListFields(visible, 'identity', {})).toEqual([
    { key: 'gender', label: '性别', value: '男' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])
})

test('unknown facet options are omitted from the visible list', () => {
  expect(visibleFacetOptions([
    { value: UNKNOWN_FACET_VALUE, label: '未知', count: 6 },
    { value: '男', label: '男', count: 1 }
  ])).toEqual([{ value: '男', label: '男', count: 1 }])
  expect(visibleFacetOptions([
    { value: UNKNOWN_FACET_VALUE, label: '未知', count: 6 }
  ])).toEqual([])
})
