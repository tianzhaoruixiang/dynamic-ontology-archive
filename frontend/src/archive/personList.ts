import type { ArchiveListItem } from '../api/archive'

export const UNKNOWN_FACET_VALUE = '__unknown__'

export const PERSON_FACETS = [
  { key: 'https://archive.local/ontology/archive#highestEducation', label: '最高学历' },
  { key: 'https://archive.local/ontology/archive#maritalStatus', label: '婚姻状况' },
  { key: 'https://schema.org/nationality', label: '国籍' },
  { key: 'https://archive.local/ontology/archive#religion', label: '宗教信仰' },
  { key: 'birthYear', label: '出生年份' },
  { key: 'https://schema.org/gender', label: '性别' }
] as const

export type PersonListTab = 'identity' | 'comms' | 'social'

export type PersonListField = {
  key: string
  label: string
  value: string
}

const NAME = 'https://schema.org/name'
const IMAGE = 'https://schema.org/image'
const WORKS_FOR = 'https://schema.org/worksFor'
const AFFILIATION = 'https://schema.org/affiliation'
const BIRTH_DATE = 'https://schema.org/birthDate'
const IDENTIFIER = 'https://schema.org/identifier'
const TELEPHONE = 'https://schema.org/telephone'
const WECHAT = 'https://archive.local/ontology/archive#wechatAccount'
const EMAIL = 'https://schema.org/email'
const URL = 'https://schema.org/url'
const SAME_AS = 'https://schema.org/sameAs'

export function personCardTitle(record: ArchiveListItem) {
  return firstText(record.publicValues?.[NAME]) || record.displayName || '未命名人物'
}

export function personCardAvatar(record: ArchiveListItem) {
  return firstText(record.publicValues?.[IMAGE])
}

export function personListFields(
  record: ArchiveListItem,
  tab: PersonListTab,
  orgNames: Record<string, string>
): PersonListField[] {
  if (tab === 'comms') {
    return present([
      field('telephone', '手机号', record.publicValues?.[TELEPHONE]),
      field('wechat', '微信账号', record.publicValues?.[WECHAT])
    ])
  }
  if (tab === 'social') {
    return present([
      field('email', '邮箱', record.publicValues?.[EMAIL]),
      field('url', '主页', record.publicValues?.[URL]),
      field('sameAs', '外部链接', record.publicValues?.[SAME_AS])
    ])
  }
  const org = organizationName(record, orgNames)
  return present([
    org ? { key: 'org', label: '所属组织', value: org } : null,
    field('birthDate', '出生日期', record.publicValues?.[BIRTH_DATE]),
    field('identifier', '身份证号', record.publicValues?.[IDENTIFIER])
  ])
}

function organizationName(record: ArchiveListItem, orgNames: Record<string, string>) {
  const worksFor = resolvedOrgNames(record.publicValues?.[WORKS_FOR], orgNames)
  if (worksFor) {
    return worksFor
  }
  return resolvedOrgNames(record.publicValues?.[AFFILIATION], orgNames)
}

function resolvedOrgNames(value: unknown, orgNames: Record<string, string>) {
  const names: string[] = []
  for (const item of textsOf(value)) {
    const resolved = orgNames[item]?.trim()
    if (resolved && !looksLikeIri(resolved)) {
      names.push(resolved)
      continue
    }
    if (!looksLikeIri(item)) {
      names.push(item)
    }
  }
  return names.join('、')
}

function textsOf(value: unknown) {
  if (Array.isArray(value)) {
    return value.map((item) => String(item ?? '').trim()).filter(Boolean)
  }
  const text = value == null ? '' : String(value).trim()
  return text ? [text] : []
}

function looksLikeIri(value: string) {
  return /^https?:\/\//i.test(value)
}

function field(key: string, label: string, value: unknown): PersonListField | null {
  const text = joinText(value)
  return text ? { key, label, value: text } : null
}

function present(fields: Array<PersonListField | null>) {
  return fields.filter((item): item is PersonListField => item !== null)
}

function firstText(value: unknown) {
  if (Array.isArray(value)) {
    return value.length ? String(value[0] ?? '').trim() : ''
  }
  return value == null ? '' : String(value).trim()
}

function joinText(value: unknown) {
  if (Array.isArray(value)) {
    return value.map((item) => String(item ?? '').trim()).filter(Boolean).join('、')
  }
  return value == null ? '' : String(value).trim()
}
