import type { ArchiveView, Layer } from '../api/archive'

export type Overlay = { items: unknown[]; isPrivate: boolean }

export function asItems(value: unknown): unknown[] {
  const items = Array.isArray(value) ? value : [value]
  return items.filter((item) => item !== undefined && item !== null && String(item).trim() !== '')
}

export function layerItems(archive: ArchiveView | null | undefined, iri: string, layer: Layer): unknown[] {
  return asItems((layer === 'private' ? archive?.privateValues : archive?.publicValues)?.[iri])
}

export function overlay(archive: ArchiveView | null | undefined, iri: string): Overlay {
  const own = layerItems(archive, iri, 'private')
  return own.length
    ? { items: own, isPrivate: true }
    : { items: layerItems(archive, iri, 'public'), isPrivate: false }
}
