import type { UiProperty, UiSchema } from '../api/archive'

const S = 'https://schema.org/'
const A = 'https://archive.local/ontology/archive#'

export const IRI = {
  name: `${S}name`,
  alternateName: `${S}alternateName`,
  image: `${S}image`,
  worksFor: `${S}worksFor`,
  jobTitle: `${S}jobTitle`,
  birthDate: `${S}birthDate`,
  identifier: `${S}identifier`,
  address: `${S}address`,
  stain: `${A}stainRecord`,
  provenance: `${A}importProvenance`
}

export type SectionKind = 'values' | 'relations' | 'communications'

type SectionDef = {
  key: string
  title: string
  kind?: SectionKind
  fields?: [iri: string, label: string][]
  records?: string[]
}

export type ResolvedSection = {
  key: string
  title: string
  kind: SectionKind
  fields: UiProperty[]
  records: UiProperty[]
}

const SECTIONS: SectionDef[] = [
  {
    key: 'basic', title: '基本信息', fields: [
      [IRI.alternateName, '外文名'], [IRI.name, '中文名'], [`${S}additionalName`, '英文名'],
      [`${S}gender`, '性别'], [IRI.birthDate, '出生日期'], [`${S}affiliation`, '所属组织'],
      [IRI.worksFor, '服务机构'], [`${A}otherWorkLeverage`, '其他工作抓手'],
      [`${S}description`, '个人简介'], [`${A}remark`, '备注']
    ]
  },
  {
    key: 'codes', title: '码址信息', fields: [
      [IRI.identifier, '身份证号'], [`${A}wechatAccount`, '微信账号'], [`${S}telephone`, '手机号'],
      [`${S}email`, '邮箱'], [`${S}url`, '主页']
    ]
  },
  {
    key: 'resume', title: '履历信息',
    records: [`${A}educationExperience`, `${A}workExperience`, `${A}politicalExperience`]
  },
  { key: 'relations', title: '关系图谱', kind: 'relations' },
  { key: 'communications', title: '通联行为', kind: 'communications' },
  { key: 'tracks', title: '活动轨迹', records: [`${A}activityTrack`] },
  { key: 'logistics', title: '快递物流', records: [`${A}logisticsRecord`] },
  { key: 'events', title: '事件动态', records: [`${A}eventRecord`] },
  { key: 'speech', title: '社交言论', records: [`${A}socialSpeech`] },
  { key: 'stains', title: '污点劣迹', records: [IRI.stain] },
  { key: 'reports', title: '调研报告', records: [`${A}researchReport`] },
  { key: 'economy', title: '经济状况', records: [`${A}economicRecord`] },
  { key: 'interests', title: '兴趣爱好', records: [`${A}interestRecord`] },
  { key: 'highlights', title: '高光时刻', records: [`${A}highlightRecord`] },
  { key: 'health', title: '健康状况', records: [`${A}healthRecord`] },
  { key: 'biometrics', title: '生物特征', records: [`${A}biometricRecord`] },
  { key: 'handwriting', title: '手写笔迹', records: [`${A}handwritingRecord`] },
  { key: 'other', title: '其他信息', records: [`${A}otherRecord`] }
]

const SIDE_FIELDS: [string, string][] = [
  [IRI.worksFor, '服务机构'], [IRI.jobTitle, '职务'], [IRI.birthDate, '出生日期'],
  [IRI.identifier, '证件号码'], [IRI.address, '家庭地址']
]
const SIDE_ONLY = [IRI.jobTitle, IRI.address, IRI.image]

function pick(schema: UiSchema, fields: [string, string][]): UiProperty[] {
  return fields.flatMap(([iri, label]) => {
    const property = schema.properties.find((item) => item.iri === iri)
    return property?.showInDetail ? [{ ...property, label, group: '' }] : []
  })
}

export function sideProperties(schema: UiSchema): UiProperty[] {
  return pick(schema, SIDE_FIELDS)
}

export function resolveSections(schema: UiSchema): ResolvedSection[] {
  const mappedFields = new Set([...SIDE_ONLY, ...SECTIONS.flatMap((section) => (section.fields ?? []).map(([iri]) => iri))])
  const mappedRecords = new Set(SECTIONS.flatMap((section) => section.records ?? []))
  // 个别环境可能已有同名的普通属性，不能按记录显示，改放到「其他信息」
  const isMapped = (item: UiProperty) =>
    mappedFields.has(item.iri) || (item.valueType === 'record' && mappedRecords.has(item.iri))
  const unmapped = schema.properties
    .filter((item) => item.showInDetail && !isMapped(item))
    .sort((a, b) => a.order - b.order)
  return SECTIONS.map((section) => {
    const grouped = unmapped.filter((item) => sectionOf(item) === section.key)
    const records = (section.records ?? []).flatMap((iri) =>
      schema.properties.filter((item) => item.iri === iri && item.showInDetail && item.valueType === 'record'))
    return {
      key: section.key,
      title: section.title,
      kind: section.kind ?? 'values',
      fields: [
        ...pick(schema, section.fields ?? []),
        ...grouped.filter((item) => item.valueType !== 'record').map((item) => ({ ...item, group: '' }))
      ],
      records: [...records, ...grouped.filter((item) => item.valueType === 'record')]
    }
  })
}

const mappedRecordIris = new Set(SECTIONS.flatMap((section) => section.records ?? []))
const GROUP_SECTIONS = new Map<string, string>([
  ...SECTIONS.filter((section) => !section.kind).map((section): [string, string] => [section.title, section.key]),
  ['任职与教育', 'resume']
])

function sectionOf(item: UiProperty): string {
  if (mappedRecordIris.has(item.iri)) {
    return 'other'
  }
  return GROUP_SECTIONS.get(item.group) ?? 'other'
}
