import type { ArchiveListItem, SchemaOption, UiProperty, UiSchema } from '../api/archive'

export const PERSON_GENDER_IRI = 'https://schema.org/gender'
export const PERSON_BIRTH_DATE_IRI = 'https://schema.org/birthDate'
export const PERSON_NATIONALITY_IRI = 'https://schema.org/nationality'
export const PERSON_IDENTIFIER_IRI = 'https://schema.org/identifier'
export const SCHEMA_NAME_IRI = 'https://schema.org/name'
export const SCHEMA_IMAGE_IRI = 'https://schema.org/image'

const PERSON_BASIC_IRIS = [
  PERSON_GENDER_IRI,
  PERSON_BIRTH_DATE_IRI,
  PERSON_NATIONALITY_IRI,
  PERSON_IDENTIFIER_IRI
]

export type CardField = {
  key: string
  label: string
  value: string
}

export function personCardFields(
  record: ArchiveListItem,
  schema: UiSchema | null,
  options: Record<string, SchemaOption[]>,
  today = new Date()
): CardField[] {
  const fields: CardField[] = []
  const gender = formatRecordValue(record, PERSON_GENDER_IRI, schema, options)
  if (isDisplayable(gender)) {
    fields.push({ key: PERSON_GENDER_IRI, label: '性别', value: gender })
  }
  const age = ageFromBirthDate(record.publicValues?.[PERSON_BIRTH_DATE_IRI], today)
  if (isDisplayable(age)) {
    fields.push({ key: 'age', label: '年龄', value: age })
  }
  const nationality = formatRecordValue(record, PERSON_NATIONALITY_IRI, schema, options)
  if (isDisplayable(nationality)) {
    fields.push({ key: PERSON_NATIONALITY_IRI, label: '国籍', value: nationality })
  }
  const identifier = formatRecordValue(record, PERSON_IDENTIFIER_IRI, schema, options)
  if (isDisplayable(identifier)) {
    fields.push({ key: PERSON_IDENTIFIER_IRI, label: '证件号码', value: identifier })
  }

  const extras = [...(schema?.properties ?? [])]
    .filter((prop) => prop.showInList && !prop.deprecated)
    .filter((prop) => prop.iri !== SCHEMA_NAME_IRI && prop.iri !== SCHEMA_IMAGE_IRI)
    .filter((prop) => !PERSON_BASIC_IRIS.includes(prop.iri))
    .sort((a, b) => a.order - b.order)

  for (const prop of extras) {
    const value = formatRecordValue(record, prop.iri, schema, options)
    if (isDisplayable(value)) {
      fields.push({ key: prop.iri, label: prop.label, value })
    }
  }
  return fields
}

export function schemaCardFields(
  record: ArchiveListItem,
  schema: UiSchema | null,
  options: Record<string, SchemaOption[]>
): CardField[] {
  const listed = [...(schema?.properties ?? [])]
    .filter((prop) => prop.showInList && !prop.deprecated && prop.iri !== SCHEMA_NAME_IRI && prop.iri !== SCHEMA_IMAGE_IRI)
    .sort((a, b) => a.order - b.order)
    .map((prop) => toField(record, prop, schema, options))
    .filter((field): field is CardField => field !== null)
  if (listed.length) {
    return listed
  }
  return [...(schema?.properties ?? [])]
    .filter((prop) => prop.iri !== SCHEMA_NAME_IRI && prop.iri !== SCHEMA_IMAGE_IRI && !prop.deprecated)
    .sort((a, b) => a.order - b.order)
    .map((prop) => toField(record, prop, schema, options))
    .filter((field): field is CardField => field !== null)
    .slice(0, 3)
}

export function ageFromBirthDate(value: unknown, today = new Date()): string {
  const raw = firstText(value)
  if (!raw) {
    return ''
  }
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(raw)
  if (!match) {
    return ''
  }
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  if (!year || month < 1 || month > 12 || day < 1 || day > 31) {
    return ''
  }
  let age = today.getFullYear() - year
  const currentMonth = today.getMonth() + 1
  const currentDay = today.getDate()
  if (currentMonth < month || (currentMonth === month && currentDay < day)) {
    age -= 1
  }
  return age >= 0 && age < 150 ? String(age) : ''
}

function toField(
  record: ArchiveListItem,
  prop: UiProperty,
  schema: UiSchema | null,
  options: Record<string, SchemaOption[]>
): CardField | null {
  const value = formatRecordValue(record, prop.iri, schema, options)
  return isDisplayable(value) ? { key: prop.iri, label: prop.label, value } : null
}

function isDisplayable(value: string) {
  const text = value.trim()
  return Boolean(text) && text !== '未知' && text !== '__unknown__'
}

function formatRecordValue(
  record: ArchiveListItem,
  iri: string,
  schema: UiSchema | null,
  options: Record<string, SchemaOption[]>
): string {
  const value = record.publicValues?.[iri]
  const prop = schema?.properties.find((item) => item.iri === iri)
  if (prop?.valueType === 'object') {
    return formatObject(iri, value, options)
  }
  return formatUnknown(value)
}

function formatObject(iri: string, value: unknown, options: Record<string, SchemaOption[]>) {
  const lookup = (item: unknown) => options[iri]?.find((option) => option.value === item)?.label ?? String(item ?? '')
  if (Array.isArray(value)) {
    return value.map(lookup).filter(Boolean).join('、')
  }
  if (value === undefined || value === null || value === '') {
    return ''
  }
  return lookup(value)
}

function formatUnknown(value: unknown) {
  if (value === undefined || value === null) return ''
  if (Array.isArray(value)) return value.map((item) => String(item)).filter(Boolean).join('、')
  if (typeof value === 'boolean') return value ? '是' : '否'
  return String(value)
}

function firstText(value: unknown): string {
  if (Array.isArray(value)) {
    return value.length ? String(value[0] ?? '') : ''
  }
  return value == null ? '' : String(value)
}
