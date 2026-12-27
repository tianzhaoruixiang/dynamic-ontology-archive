import type { ArchiveListItem, ArchiveView } from '../api/archive'

export const ORG_IRI = {
  name: 'https://schema.org/name',
  parent: 'https://schema.org/parentOrganization',
  sub: 'https://schema.org/subOrganization',
  department: 'https://schema.org/department',
  employee: 'https://schema.org/employee',
  member: 'https://schema.org/member',
  description: 'https://schema.org/description',
  image: 'https://schema.org/image',
  jobTitle: 'https://schema.org/jobTitle',
  organizationType: 'https://archive.local/ontology/archive#organizationType',
  subtitle: 'https://archive.local/ontology/archive#structureSubtitle',
  basis: 'https://archive.local/ontology/archive#structureBasis',
  orgChartNode: 'https://archive.local/ontology/archive#orgChartNode'
} as const

export type OrgNode = {
  iri: string
  name: string
  parentIri: string
  type: string
  children: OrgNode[]
}

export type TreeGroup = {
  id: string
  label: string
  nodes: OrgNode[]
}

export type PyramidNode = {
  name: string
  role: string
  emphasis: boolean
}

export type PyramidRow = {
  level: number
  nodes: PyramidNode[]
}

export type KeyPerson = {
  iri: string
  name: string
  image: string
  title: string
}

export function firstText(value: unknown): string {
  if (Array.isArray(value)) {
    const first = value.find((item) => item !== undefined && item !== null && String(item).trim() !== '')
    return first == null ? '' : String(first).trim()
  }
  return value == null ? '' : String(value).trim()
}

export function asTexts(value: unknown): string[] {
  const items = Array.isArray(value) ? value : [value]
  return items.map((item) => firstText(item)).filter(Boolean)
}

export function asRecords(value: unknown): Record<string, unknown>[] {
  if (value == null || value === '') {
    return []
  }
  const items = Array.isArray(value) ? value : [value]
  return items.filter((item): item is Record<string, unknown> => Boolean(item) && typeof item === 'object' && !Array.isArray(item))
}

export function overlayItems(archive: ArchiveView | null | undefined, iri: string): { items: unknown[]; isPrivate: boolean } {
  const own = asUnknownList(archive?.privateValues?.[iri])
  if (own.length) {
    return { items: own, isPrivate: true }
  }
  return { items: asUnknownList(archive?.publicValues?.[iri]), isPrivate: false }
}

export function overlayText(archive: ArchiveView | null | undefined, iri: string): { value: string; isPrivate: boolean } {
  const overlay = overlayItems(archive, iri)
  return { value: overlay.items.map((item) => firstText(item)).filter(Boolean).join('；'), isPrivate: overlay.isPrivate }
}

export function orgDisplayName(item: Pick<ArchiveListItem, 'displayName' | 'publicValues'>): string {
  return firstText(item.publicValues?.[ORG_IRI.name]) || item.displayName || '未命名机构'
}

export function buildOrgForest(items: ArchiveListItem[]): OrgNode[] {
  const nodes = new Map<string, OrgNode>()
  for (const item of items) {
    nodes.set(item.iri, {
      iri: item.iri,
      name: orgDisplayName(item),
      parentIri: firstText(item.publicValues?.[ORG_IRI.parent]),
      type: firstText(item.publicValues?.[ORG_IRI.organizationType]),
      children: []
    })
  }
  const roots: OrgNode[] = []
  for (const node of nodes.values()) {
    const parent = node.parentIri ? nodes.get(node.parentIri) : undefined
    if (parent && parent.iri !== node.iri) {
      parent.children.push(node)
    } else {
      roots.push(node)
    }
  }
  sortNodes(roots)
  return roots
}

export function groupByType(forest: OrgNode[]): TreeGroup[] {
  const typed = new Map<string, OrgNode[]>()
  const untyped: OrgNode[] = []
  for (const node of forest) {
    if (node.type) {
      const bucket = typed.get(node.type) ?? []
      bucket.push(node)
      typed.set(node.type, bucket)
    } else {
      untyped.push(node)
    }
  }
  const groups: TreeGroup[] = [...typed.entries()]
    .sort(([left], [right]) => left.localeCompare(right, 'zh-CN'))
    .map(([label, nodes]) => ({ id: `type:${label}`, label, nodes }))
  if (untyped.length) {
    groups.push({ id: 'type:all', label: '全部机构', nodes: untyped })
  }
  return groups
}

export function groupByLetter(forest: OrgNode[]): TreeGroup[] {
  const buckets = new Map<string, OrgNode[]>()
  for (const node of flatten(forest)) {
    const label = letterOf(node.name)
    const bucket = buckets.get(label) ?? []
    bucket.push({ ...node, children: [] })
    buckets.set(label, bucket)
  }
  return [...buckets.entries()]
    .sort(([left], [right]) => left.localeCompare(right, 'zh-CN'))
    .map(([label, nodes]) => ({
      id: `letter:${label}`,
      label,
      nodes: nodes.sort((left, right) => left.name.localeCompare(right.name, 'zh-CN'))
    }))
}

export function filterTree(groups: TreeGroup[], keyword: string): TreeGroup[] {
  const needle = keyword.trim().toLowerCase()
  if (!needle) {
    return groups
  }
  return groups
    .map((group) => ({ ...group, nodes: filterNodes(group.nodes, needle) }))
    .filter((group) => group.nodes.length > 0)
}

export function pyramidRows(
  archive: ArchiveView | null | undefined,
  orgsByIri: Record<string, ArchiveListItem>
): PyramidRow[] {
  const chart = overlayItems(archive, ORG_IRI.orgChartNode).items.flatMap((item) => asRecords(item))
  if (chart.length) {
    return rowsFromChart(chart)
  }
  return fallbackRows(archive, orgsByIri)
}

export function keyPeople(items: ArchiveListItem[]): KeyPerson[] {
  return items
    .filter((item) => item.type === 'Person')
    .map((item) => ({
      iri: item.iri,
      name: firstText(item.publicValues?.[ORG_IRI.name]) || item.displayName || '未命名人物',
      image: firstText(item.publicValues?.[ORG_IRI.image]),
      title: asTexts(item.publicValues?.[ORG_IRI.jobTitle]).join('、')
    }))
}

export function relatedPersonIris(archive: ArchiveView | null | undefined): string[] {
  const values = [
    ...overlayItems(archive, ORG_IRI.employee).items,
    ...overlayItems(archive, ORG_IRI.member).items
  ]
  return [...new Set(values.map((item) => firstText(item)).filter((iri) => iri.includes('/id/person/')))]
}

function asUnknownList(value: unknown): unknown[] {
  if (value === undefined || value === null || value === '') {
    return []
  }
  return (Array.isArray(value) ? value : [value]).filter((item) => item !== undefined && item !== null && item !== '')
}

function sortNodes(nodes: OrgNode[]) {
  nodes.sort((left, right) => left.name.localeCompare(right.name, 'zh-CN'))
  for (const node of nodes) {
    sortNodes(node.children)
  }
}

function flatten(nodes: OrgNode[]): OrgNode[] {
  return nodes.flatMap((node) => [node, ...flatten(node.children)])
}

function letterOf(name: string) {
  const first = name.trim().charAt(0)
  if (!first) {
    return '#'
  }
  return /[A-Za-z]/.test(first) ? first.toUpperCase() : first
}

function filterNodes(nodes: OrgNode[], needle: string): OrgNode[] {
  const kept: OrgNode[] = []
  for (const node of nodes) {
    const children = filterNodes(node.children, needle)
    if (node.name.toLowerCase().includes(needle) || children.length) {
      kept.push({ ...node, children })
    }
  }
  return kept
}

function rowsFromChart(chart: Record<string, unknown>[]): PyramidRow[] {
  const buckets = new Map<number, { order: number; node: PyramidNode }[]>()
  chart.forEach((record, index) => {
    const level = Number(record.level)
    const row = Number.isFinite(level) && level > 0 ? level : 1
    const order = Number(record.order)
    const bucket = buckets.get(row) ?? []
    bucket.push({
      order: Number.isFinite(order) ? order : index + 1,
      node: {
        name: firstText(record.name) || '未命名节点',
        role: firstText(record.role),
        emphasis: record.emphasis === true || record.emphasis === 'true'
      }
    })
    buckets.set(row, bucket)
  })
  return [...buckets.entries()]
    .sort(([left], [right]) => left - right)
    .map(([level, nodes]) => ({
      level,
      nodes: nodes.sort((left, right) => left.order - right.order).map((item) => item.node)
    }))
}

function fallbackRows(
  archive: ArchiveView | null | undefined,
  orgsByIri: Record<string, ArchiveListItem>
): PyramidRow[] {
  if (!archive) {
    return []
  }
  const name = overlayText(archive, ORG_IRI.name).value || '未命名机构'
  const role = overlayText(archive, ORG_IRI.subtitle).value || overlayText(archive, ORG_IRI.description).value
  const childIris = new Set<string>([
    ...asTexts(archive.publicValues?.[ORG_IRI.sub]),
    ...asTexts(archive.privateValues?.[ORG_IRI.sub]),
    ...asTexts(archive.publicValues?.[ORG_IRI.department]),
    ...asTexts(archive.privateValues?.[ORG_IRI.department])
  ])
  for (const item of Object.values(orgsByIri)) {
    if (firstText(item.publicValues?.[ORG_IRI.parent]) === archive.iri) {
      childIris.add(item.iri)
    }
  }
  const children = [...childIris]
    .map((iri) => orgsByIri[iri])
    .filter((item): item is ArchiveListItem => Boolean(item))
    .sort((left, right) => orgDisplayName(left).localeCompare(orgDisplayName(right), 'zh-CN'))
  const rows: PyramidRow[] = [{
    level: 1,
    nodes: [{ name, role, emphasis: true }]
  }]
  if (children.length) {
    rows.push({
      level: 2,
      nodes: children.map((item) => ({
        name: orgDisplayName(item),
        role: firstText(item.publicValues?.[ORG_IRI.subtitle]) || firstText(item.publicValues?.[ORG_IRI.description]),
        emphasis: false
      }))
    })
  }
  return rows
}
