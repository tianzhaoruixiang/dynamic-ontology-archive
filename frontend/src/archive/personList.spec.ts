import { personCardTitle, personListFields } from './personList'

const record = {
  iri: 'https://archive.local/id/person/1',
  type: 'Person',
  displayName: '吴永展',
  publicValues: {
    'https://schema.org/name': '吴永展',
    'https://schema.org/worksFor': 'https://archive.local/id/org/1',
    'https://schema.org/birthDate': '1958-07-17',
    'https://schema.org/identifier': '745220551',
    'https://schema.org/telephone': '13800000001',
    'https://archive.local/ontology/archive#wechatAccount': 'wx-1',
    'https://schema.org/email': 'a@example.com'
  }
}

test('identity tab shows organization name, birth date and identifier', () => {
  expect(personCardTitle(record)).toBe('吴永展')
  expect(personListFields(record, 'identity', {
    'https://archive.local/id/org/1': '朝鲜贸易促进委员会会长代表处'
  })).toEqual([
    { key: 'org', label: '所属组织', value: '朝鲜贸易促进委员会会长代表处' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])
})

test('comms and social tabs switch fields without using private values', () => {
  expect(personListFields(record, 'comms', {}).map((field) => field.label)).toEqual(['手机号', '微信账号'])
  expect(personListFields(record, 'social', {}).map((field) => field.label)).toEqual(['邮箱'])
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
    { key: 'org', label: '所属组织', value: '朝鲜贸易促进委员会会长代表处、平壤贸易公司' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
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
    { key: 'org', label: '所属组织', value: '机构丙、机构丁' },
    { key: 'birthDate', label: '出生日期', value: '1958-07-17' },
    { key: 'identifier', label: '身份证号', value: '745220551' }
  ])

  const unresolved = personListFields(affiliated, 'identity', {})
  expect(unresolved.map((field) => field.label)).toEqual(['出生日期', '身份证号'])
  expect(unresolved.map((field) => field.value).join('')).not.toContain('https://archive.local/')
})
