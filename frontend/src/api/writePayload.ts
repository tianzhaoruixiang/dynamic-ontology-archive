import type { UiSchema } from './archive'

export function writableValues(
  schema: UiSchema,
  values: Record<string, unknown>
): Record<string, unknown> {
  const allowed = new Set(
    schema.properties.filter((prop) => !prop.deprecated).map((prop) => prop.iri)
  )
  const payload: Record<string, unknown> = {}
  for (const [iri, value] of Object.entries(values)) {
    if (allowed.has(iri)) {
      payload[iri] = Array.isArray(value) ? value : (value === undefined || value === null || value === '' ? [] : [value])
    }
  }
  return payload
}
