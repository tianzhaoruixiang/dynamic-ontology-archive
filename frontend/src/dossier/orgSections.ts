import type { UiProperty, UiSchema } from '../api/archive'
import { ORG_IRI } from '../archive/orgStructure'

const S = 'https://schema.org/'

export type OrgSectionKind = 'values' | 'structure' | 'people'
export type OrgSection = {
  key: string
  title: string
  kind: OrgSectionKind
  fields: UiProperty[]
  records: UiProperty[]
}

const SECTIONS: { key: string; title: string; kind?: OrgSectionKind; groups: string[] }[] = [
  { key: 'basic', title: '基本信息', groups: ['基本信息'] },
  { key: 'structure', title: '权力金字塔', kind: 'structure', groups: ['组织结构'] },
  { key: 'people', title: '关键人物', kind: 'people', groups: [] },
  { key: 'links', title: '组织关系', groups: ['组织关系'] },
  { key: 'contact', title: '联系方式', groups: ['联系方式'] },
  { key: 'other', title: '其他信息', groups: [] }
]

const SIDE_FIELDS = [
  ORG_IRI.name, ORG_IRI.organizationType, ORG_IRI.parent, `${S}location`, `${S}foundingDate`, `${S}identifier`, `${S}logo`
]

export function orgSideProperties(schema: UiSchema): UiProperty[] {
  return SIDE_FIELDS.flatMap((iri) =>
    schema.properties.filter((item) => item.iri === iri && item.showInDetail).map((item) => ({ ...item, group: '' })))
}

export function resolveOrgSections(schema: UiSchema): OrgSection[] {
  const properties = schema.properties.filter((item) => item.showInDetail).sort((a, b) => a.order - b.order)
  const keyOf = (item: UiProperty) => {
    if (item.iri === ORG_IRI.orgChartNode || item.iri === ORG_IRI.subtitle || item.iri === ORG_IRI.basis) return 'structure'
    return SECTIONS.find((section) => section.groups.includes(item.group))?.key ?? 'other'
  }
  return SECTIONS.map((section) => {
    const own = properties.filter((item) => keyOf(item) === section.key)
    return {
      key: section.key,
      title: section.title,
      kind: section.kind ?? 'values',
      fields: own.filter((item) => item.valueType !== 'record').map((item) => ({ ...item, group: '' })),
      records: own.filter((item) => item.valueType === 'record')
    }
  })
}
