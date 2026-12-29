import type { ArchiveView, UiProperty, UiSchema } from '../api/archive'
import { parseRequest } from '../test-helpers'
import { overlay } from './overlay'
import { deleteRecord, saveRecord } from './recordOps'
import { IRI, resolveSections, sideProperties } from './sections'

const STAIN = 'https://archive.local/ontology/archive#stainRecord'

function prop(iri: string, label: string, extra: Partial<UiProperty> = {}): UiProperty {
  return {
    iri, name: iri, label, valueType: 'string', multiValued: true, required: false, deprecated: false,
    group: '', order: 1, showInDetail: true, showInList: false, searchable: false, ...extra
  }
}

const schema: UiSchema = {
  type: 'Person',
  version: '1',
  properties: [
    prop(IRI.name, '显示名'),
    prop(IRI.identifier, '标识'),
    prop(IRI.jobTitle, '职务'),
    prop(STAIN, '污点劣迹', { valueType: 'record' }),
    prop('https://schema.org/email', '邮箱'),
    prop('https://archive.local/ontology/archive#riskLevel', '风险等级')
  ]
}

function view(partial: Partial<ArchiveView>): ArchiveView {
  return { iri: 'p1', type: 'Person', publicValues: {}, privateValues: {}, ...partial }
}

test('sections follow prototype order and relabel shared properties', () => {
  const sections = resolveSections(schema)
  expect(sections.map((item) => item.title)).toEqual([
    '基本信息', '码址信息', '履历信息', '关系图谱', '通联行为', '活动轨迹', '快递物流', '事件动态', '社交言论',
    '污点劣迹', '调研报告', '经济状况', '兴趣爱好', '高光时刻', '健康状况', '生物特征', '手写笔迹', '其他信息'
  ])
  expect(sections[0].fields.map((item) => item.label)).toEqual(['中文名'])
  expect(sections[1].fields.map((item) => item.label)).toEqual(['身份证号', '邮箱'])
})

test('properties follow their ontology group', () => {
  const A = 'https://archive.local/ontology/archive#'
  const sections = resolveSections(withProperties(
    prop(`${A}passport`, '护照号码', { group: '码址信息' }),
    prop(`${A}birthplace`, '出生地点', { group: '基本信息' }),
    prop(`${A}height`, '身高', { group: '生物特征' }),
    prop('https://schema.org/alumniOf', '毕业院校', { group: '任职与教育', valueType: 'object' }),
    prop(`${A}politicalExperience`, '政治履历', { group: '履历信息', valueType: 'record' }),
    prop(`${A}extraResume`, '其他履历', { group: '履历信息', valueType: 'record' })
  ))
  const section = (key: string) => sections.find((item) => item.key === key)!
  expect(section('codes').fields.map((item) => item.label)).toEqual(['护照号码'])
  expect(section('basic').fields.map((item) => item.label)).toEqual(['出生地点'])
  expect(section('biometrics').fields.map((item) => item.label)).toEqual(['身高'])
  expect(section('resume').fields.map((item) => item.label)).toEqual(['毕业院校'])
  expect(section('resume').records.map((item) => item.label)).toEqual(['政治履历', '其他履历'])
  expect(section('other').fields).toEqual([])
})

test('unmapped properties go to the last section and side-only ones do not', () => {
  const other = resolveSections(schema).slice(-1)[0]
  expect(other.fields.map((item) => item.label)).toEqual(['风险等级'])
  expect(sideProperties(schema).map((item) => item.iri)).toContain(IRI.jobTitle)
})

function withProperties(...properties: UiProperty[]): UiSchema {
  return { type: 'Person', version: '1', properties }
}

test('mapped fields hidden from detail are not shown in any section', () => {
  const sections = resolveSections(withProperties(
    prop(IRI.name, '显示名', { deprecated: true }),
    prop(IRI.identifier, '标识', { showInDetail: false })
  ))
  expect(sections.flatMap((item) => item.fields).map((item) => item.iri)).toEqual([IRI.name])
})

test('mapped records hidden from detail are not shown in any section', () => {
  const sections = resolveSections(withProperties(
    prop(STAIN, '污点劣迹', { valueType: 'record', showInDetail: false })
  ))
  expect(sections.flatMap((item) => [...item.fields, ...item.records])).toEqual([])
})

test('side properties hidden from detail are not shown', () => {
  const side = sideProperties(withProperties(
    prop(IRI.jobTitle, '职务', { deprecated: true }),
    prop(IRI.address, '地址', { showInDetail: false })
  ))
  expect(side.map((item) => item.iri)).toEqual([IRI.jobTitle])
})

test('unmapped record properties go to the records of the last section', () => {
  const custom = 'https://archive.local/ontology/archive#customRecord'
  const other = resolveSections(withProperties(prop(custom, '自定义记录', { valueType: 'record' }))).slice(-1)[0]
  expect(other.records.map((item) => item.iri)).toEqual([custom])
  expect(other.fields).toEqual([])
})

test('mapped record properties of another type are shown as fields of the last section', () => {
  const sections = resolveSections(withProperties(prop(STAIN, '污点劣迹')))
  expect(sections.flatMap((item) => item.records)).toEqual([])
  expect(sections.filter((item) => item.fields.length).map((item) => [item.key, item.fields.map((field) => field.iri)]))
    .toEqual([['other', [STAIN]]])
})

test('private value replaces public value', () => {
  const archive = view({ publicValues: { a: '公开', b: '仅公开' }, privateValues: { a: ['私有'], b: [] } })
  expect(overlay(archive, 'a')).toEqual({ items: ['私有'], isPrivate: true })
  expect(overlay(archive, 'b')).toEqual({ items: ['仅公开'], isPrivate: false })
})

function stubArchive(archive: ArchiveView) {
  const writes: { url: string; method?: string; body: unknown }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (init?.method === 'POST' && (url.endsWith('/update') || url.endsWith('/private'))) {
      writes.push({ url, method: init.method, body: parseRequest(init).jsonArg })
    }
    return new Response(JSON.stringify({ code: 0, data: archive }), { status: 200 })
  }))
  return writes
}

test('saveRecord appends to the latest records of the chosen layer', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: { summary: '旧' } } }))
  await saveRecord('p1', STAIN, 'public', { summary: '新' })
  await saveRecord('p1', STAIN, 'private', { summary: '私' })
  expect(writes[0].method).toBe('POST')
  expect(writes[0].url).toMatch(/\/api\/archives\/p1\/update$/)
  expect(writes[0].body).toEqual({ [STAIN]: [{ summary: '旧' }, { summary: '新' }] })
  expect(writes[1].url).toContain('/private')
  expect(writes[1].body).toEqual({ [STAIN]: [{ summary: '私' }] })
})

test('editing and deleting target one record and detect stale data', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: [{ summary: 'a' }, { summary: 'b' }] } }))
  await saveRecord('p1', STAIN, 'public', { summary: 'c' }, { summary: 'a' })
  await deleteRecord('p1', STAIN, 'public', { summary: 'b' })
  expect(writes[0].body).toEqual({ [STAIN]: [{ summary: 'c' }, { summary: 'b' }] })
  expect(writes[1].body).toEqual({ [STAIN]: [{ summary: 'a' }] })
  await expect(deleteRecord('p1', STAIN, 'public', { summary: 'gone' })).rejects.toThrow('记录已变化')
})

test('deleting the only record submits an empty array', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: { summary: 'a' } } }))
  await deleteRecord('p1', STAIN, 'public', { summary: 'a' })
  expect(writes.map((item) => item.body)).toEqual([{ [STAIN]: [] }])
})

test('records match regardless of field order', async () => {
  const writes = stubArchive(view({ publicValues: { [STAIN]: [{ date: '2020', summary: 'a' }, { summary: 'b' }] } }))
  await saveRecord('p1', STAIN, 'public', { summary: 'c' }, { summary: 'a', date: '2020' })
  expect(writes[0].body).toEqual({ [STAIN]: [{ summary: 'c' }, { summary: 'b' }] })
})
