import type { ArchiveListItem } from '../api/archive'
import { asTexts, firstText, ORG_IRI } from './orgStructure'
import type { PersonListField, PersonListTab } from './personList'

const S = 'https://schema.org/'
export const ORG_LOGO = `${S}logo`

export const ORG_FACETS = [
  { key: ORG_IRI.organizationType, label: '机构类型' },
  { key: `${S}location`, label: '所在地' },
  { key: 'foundingYear', label: '成立年份' },
  { key: ORG_IRI.parent, label: '上级机构' }
] as const

function valuesOf(record: ArchiveListItem) {
  return record.visibleValues ?? record.publicValues ?? {}
}

export function orgCardTitle(record: ArchiveListItem) {
  return firstText(valuesOf(record)[ORG_IRI.name]) || record.displayName || '未命名机构'
}

export function orgCardAvatar(record: ArchiveListItem) {
  return firstText(valuesOf(record)[ORG_LOGO])
}

export function orgListFields(
  record: ArchiveListItem,
  tab: PersonListTab,
  orgNames: Record<string, string>
): PersonListField[] {
  const values = valuesOf(record)
  const rows: [string, string, string][] = tab === 'comms'
    ? [
        [`${S}telephone`, 'telephone', '电话'],
        [`${S}email`, 'email', '邮箱'],
        [`${S}address`, 'address', '地址'],
        [`${S}url`, 'url', '主页']
      ]
    : tab === 'social'
      ? [
          [ORG_IRI.description, 'description', '简介'],
          [ORG_IRI.subtitle, 'subtitle', '结构说明'],
          [`${S}knowsAbout`, 'knowsAbout', '业务领域']
        ]
      : [
          [ORG_IRI.organizationType, 'type', '机构类型'],
          [`${S}legalName`, 'legalName', '法定名称'],
          [ORG_IRI.parent, 'parent', '上级机构'],
          [`${S}location`, 'location', '所在地'],
          [`${S}foundingDate`, 'foundingDate', '成立日期'],
          [`${S}identifier`, 'identifier', '标识']
        ]
  return rows.flatMap(([iri, key, label]) => {
    const items = asTexts(values[iri])
      .map((item) => (iri === ORG_IRI.parent ? orgNames[item] ?? (/^https?:\/\//i.test(item) ? '' : item) : item))
      .filter((item) => item && item !== '未知' && item !== '__unknown__')
    return items.length ? [{ key, label, value: [...new Set(items)].join('、') }] : []
  })
}
