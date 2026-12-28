import type { ArchiveListItem } from '../api/archive'

export const UNKNOWN_FACET_VALUE = '__unknown__'

export function visibleFacetOptions<T extends { value: string; label: string }>(options: T[]): T[] {
  return options.filter((option) => option.value !== UNKNOWN_FACET_VALUE && option.label !== '未知')
}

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
const GENDER = 'https://schema.org/gender'
const NATIONALITY = 'https://schema.org/nationality'
const BIRTH_DATE = 'https://schema.org/birthDate'
const ADDRESS = 'https://schema.org/address'
const JOB_TITLE = 'https://schema.org/jobTitle'
const IDENTIFIER = 'https://schema.org/identifier'
const TELEPHONE = 'https://schema.org/telephone'
const WECHAT = 'https://archive.local/ontology/archive#wechatAccount'
const EMAIL = 'https://schema.org/email'
const URL = 'https://schema.org/url'
const SAME_AS = 'https://schema.org/sameAs'
const HIGHEST_EDUCATION = 'https://archive.local/ontology/archive#highestEducation'
const MARITAL_STATUS = 'https://archive.local/ontology/archive#maritalStatus'

export function personCardTitle(record: ArchiveListItem) {
  return firstText(cardValues(record)[NAME]) || record.displayName || '未命名人物'
}

export function personCardAvatar(record: ArchiveListItem) {
  return firstText(cardValues(record)[IMAGE])
}

export function personListFields(
  record: ArchiveListItem,
  tab: PersonListTab,
  orgNames: Record<string, string>
): PersonListField[] {
  const values = cardValues(record)
  if (tab === 'comms') {
    return present([
      field('telephone', '手机号', values[TELEPHONE]),
      field('wechat', '微信账号', values[WECHAT])
    ])
  }
  if (tab === 'social') {
    return present([
      field('email', '邮箱', values[EMAIL]),
      field('url', '主页', values[URL]),
      field('sameAs', '外部链接', values[SAME_AS])
    ])
  }
  const org = organizationName(record, orgNames)
  return present([
    field('gender', '性别', values[GENDER]),
    field('nationality', '国籍', values[NATIONALITY]),
    field('birthDate', '出生日期', values[BIRTH_DATE]),
    field('address', '住址', values[ADDRESS]),
    field('jobTitle', '职务', values[JOB_TITLE]),
    org ? { key: 'org', label: '所属组织', value: org } : null,
    field('highestEducation', '最高学历', values[HIGHEST_EDUCATION]),
    field('maritalStatus', '婚姻状况', values[MARITAL_STATUS]),
    field('identifier', '身份证号', values[IDENTIFIER])
  ])
}

function cardValues(record: ArchiveListItem) {
  return record.visibleValues ?? record.publicValues ?? {}
}

function organizationName(record: ArchiveListItem, orgNames: Record<string, string>) {
  const values = cardValues(record)
  const worksFor = resolvedOrgNames(values[WORKS_FOR], orgNames)
  if (worksFor) {
    return worksFor
  }
  return resolvedOrgNames(values[AFFILIATION], orgNames)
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
  return isDisplayable(text) ? { key, label, value: text } : null
}

function present(fields: Array<PersonListField | null>) {
  return fields.filter((item): item is PersonListField => item !== null)
}

function isDisplayable(value: string) {
  const text = value.trim()
  return Boolean(text) && text !== '未知' && text !== '__unknown__'
}

function firstText(value: unknown) {
  if (Array.isArray(value)) {
    return value.length ? String(value[0] ?? '').trim() : ''
  }
  return value == null ? '' : String(value).trim()
}

function joinText(value: unknown) {
  if (Array.isArray(value)) {
    return [...new Set(value.map((item) => String(item ?? '').trim()).filter(isDisplayable))].join('、')
  }
  return value == null ? '' : String(value).trim()
}
