import { fetchArchive, putPrivate, putPublic, type Layer } from '../api/archive'
import { layerItems } from './overlay'

export type RecordValue = Record<string, unknown>

// 接口按属性整体替换，所以每次都先取最新值，再改其中一条。
async function rewrite(
  iri: string, propertyIri: string, layer: Layer, change: (items: unknown[]) => unknown[]
): Promise<void> {
  const current = layerItems(await fetchArchive(iri), propertyIri, layer)
  const write = layer === 'private' ? putPrivate : putPublic
  await write(iri, { [propertyIri]: change(current) })
}

function indexOf(items: unknown[], record: RecordValue): number {
  const canonical = (value: unknown) =>
    JSON.stringify(Object.entries(value as RecordValue).sort(([a], [b]) => a.localeCompare(b)))
  const index = items.findIndex((item) => canonical(item) === canonical(record))
  if (index < 0) {
    throw new Error('记录已变化，请刷新后重试')
  }
  return index
}

export function saveRecord(
  iri: string, propertyIri: string, layer: Layer, next: RecordValue, previous?: RecordValue
): Promise<void> {
  return rewrite(iri, propertyIri, layer, (items) => {
    if (!previous) {
      return [...items, next]
    }
    const index = indexOf(items, previous)
    return items.map((item, i) => (i === index ? next : item))
  })
}

export function deleteRecord(
  iri: string, propertyIri: string, layer: Layer, record: RecordValue
): Promise<void> {
  return rewrite(iri, propertyIri, layer, (items) => {
    const index = indexOf(items, record)
    return items.filter((_, i) => i !== index)
  })
}
