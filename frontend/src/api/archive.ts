import { apiUrl } from './paths'

export type Layer = 'public' | 'private'

export type RecordField = {
  name: string
  label: string
  valueType: string
  required: boolean
  order: number
}

export type UiProperty = {
  iri: string
  name: string
  label: string
  description?: string
  valueType: string
  multiValued: boolean
  required: boolean
  deprecated: boolean
  group: string
  order: number
  showInDetail: boolean
  showInList: boolean
  searchable: boolean
  recordFields?: RecordField[]
}

export type UiSchema = {
  type: string
  version: string
  properties: UiProperty[]
}

export type ArchiveView = {
  iri: string
  type: string
  publicValues: Record<string, unknown>
  privateValues: Record<string, unknown>
  adminPrivateByUser?: Record<string, Record<string, unknown>>
  ontologyVersion?: string
}

export type ArchiveListItem = {
  iri: string
  type: string
  publicValues: Record<string, unknown>
  visibleValues?: Record<string, unknown>
  displayName?: string
}

export type SchemaOption = {
  value: string
  label: string
}

export type CurrentUser = {
  userId: number
  loginName: string
  trueName: string
  departmentId: number
  roles: string[]
  permissions: string[]
  userGroups?: string[]
}

export type ArchiveTag = {
  id: string
  name: string
  ownerUserId: number
  auto?: boolean
  layer?: 'public' | 'private' | string
  assignmentOwnerUserId?: number | null
}

export type Session = {
  userId: string
  loginName: string
  tgt: string
}

const SESSION_KEY = 'archive.session'

export class ApiError extends Error {
  status: number
  code: number

  constructor(status: number, code: number, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

export function loadSession(): Session | null {
  const raw = localStorage.getItem(SESSION_KEY)
  if (!raw) {
    return null
  }
  try {
    return JSON.parse(raw) as Session
  } catch {
    return null
  }
}

export function saveSession(session: Session): void {
  localStorage.setItem(SESSION_KEY, JSON.stringify(session))
}

export function clearSession(): void {
  localStorage.removeItem(SESSION_KEY)
}

export function encodeArchiveIri(iri: string): string {
  return encodeURIComponent(iri)
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const session = loadSession()
  const headers = new Headers(init.headers)
  if (session) {
    headers.set('userId', session.userId)
    headers.set('loginName', session.loginName)
    headers.set('tgt', session.tgt)
  }
  if (init.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  const response = await fetch(apiUrl(path), { ...init, headers })
  const payload = await response.json().catch(() => null)
  if (response.status === 401 || payload?.code === 401) {
    clearSession()
    throw new ApiError(401, 401, payload?.message || '未登录或登录已失效')
  }
  if (!response.ok || (payload && payload.code !== 0 && payload.code !== undefined)) {
    throw new ApiError(
      response.status,
      payload?.code ?? response.status,
      payload?.message || `请求失败 (${response.status})`
    )
  }
  return (payload?.data ?? payload) as T
}

export function fetchMe(): Promise<CurrentUser> {
  return request<CurrentUser>('/api/me')
}

export function fetchSchema(type: 'Person' | 'Organization'): Promise<UiSchema> {
  return request<UiSchema>(`/api/ontology/schema?type=${encodeURIComponent(type)}`)
}

export function fetchOptions(type: 'Person' | 'Organization'): Promise<Record<string, SchemaOption[]>> {
  return request<Record<string, SchemaOption[]>>(`/api/ontology/options?type=${encodeURIComponent(type)}`)
}

export function fetchArchive(iri: string): Promise<ArchiveView> {
  return request<ArchiveView>(`/api/archives/${encodeArchiveIri(iri)}`)
}

export type PersonAnalysisRelatedPerson = {
  iri: string
  name: string
  type: string
  typeLabel: string
  directionLabel: string
  layer: string
}

export type PersonAnalysisGraphNode = {
  iri: string
  label: string
  center: boolean
}

export type PersonAnalysisGraphEdge = {
  from: string
  to: string
  label: string
  kind: string
  channel?: string
}

export type PersonAnalysisCommunicationItem = {
  id: string
  peerIri: string
  peerName: string
  channel: string
  occurredAt: string
  direction: string
  durationSeconds?: number | null
  size?: number | null
  layer: string
}

export type PersonAnalysisTopPeer = {
  iri: string
  name: string
  count: number
}

export type PersonAnalysisStats = {
  byChannel: Record<string, number>
  callDurationSeconds: number
  byHour: number[]
  byWeekday: number[]
  topPeers: PersonAnalysisTopPeer[]
}

export type PersonAnalysis = {
  relatedPersons: PersonAnalysisRelatedPerson[]
  graph: {
    nodes: PersonAnalysisGraphNode[]
    edges: PersonAnalysisGraphEdge[]
  }
  communications: {
    items: PersonAnalysisCommunicationItem[]
    total: number
    page: number
    size: number
  }
  stats: PersonAnalysisStats | null
  statsError: string | null
}

export function fetchPersonAnalysis(iri: string, page = 1, size = 20): Promise<PersonAnalysis> {
  return request<PersonAnalysis>(
    `/api/person-analysis?iri=${encodeURIComponent(iri)}&page=${page}&size=${size}`
  )
}

export function putPrivate(iri: string, values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}/private`, {
    method: 'PUT',
    body: JSON.stringify(values)
  })
}

export function putPublic(iri: string, values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}`, {
    method: 'PUT',
    body: JSON.stringify(values)
  })
}

export function listPersons(): Promise<ArchiveListItem[]> {
  return request<ArchiveListItem[]>('/api/persons')
}

export function listOrgs(): Promise<ArchiveListItem[]> {
  return request<ArchiveListItem[]>('/api/orgs')
}

export type SearchFacetOption = {
  value: string
  label: string
  count: number
}

export type SearchFacet = {
  key: string
  label: string
  options: SearchFacetOption[]
}

export type SearchPage = {
  items: ArchiveListItem[]
  total: number
  page: number
  size: number
  facets?: SearchFacet[]
  elapsedMs?: number
}

export function searchArchives(params: {
  type: 'Person' | 'Organization'
  q?: string
  tag?: string | string[]
  org?: string
  person?: string
  filters?: Record<string, string>
  facetFilters?: Record<string, string[]>
  page?: number
  size?: number
}): Promise<SearchPage> {
  const query = new URLSearchParams()
  query.set('type', params.type)
  query.set('page', String(params.page ?? 1))
  query.set('size', String(params.size ?? 20))
  if (params.q) query.set('q', params.q)
  for (const tagId of tagIds(params.tag)) {
    query.append('tag', tagId)
  }
  if (params.org) query.set('org', params.org)
  if (params.person) query.set('person', params.person)
  if (params.filters && Object.keys(params.filters).length > 0) {
    query.set('filters', JSON.stringify(params.filters))
  }
  if (params.facetFilters && Object.keys(params.facetFilters).length > 0) {
    query.set('facetFilters', JSON.stringify(params.facetFilters))
  }
  return request<SearchPage>(`/api/search?${query.toString()}`)
}

function tagIds(tag?: string | string[]) {
  if (!tag) {
    return []
  }
  return (Array.isArray(tag) ? tag : tag.split(',')).map((item) => item.trim()).filter(Boolean)
}

export function createPerson(values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/persons', {
    method: 'POST',
    body: JSON.stringify(values)
  })
}

export function createOrg(values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/orgs', {
    method: 'POST',
    body: JSON.stringify(values)
  })
}

export function addOntologyProperty(body: {
  type: string
  iri: string
  label: string
  valueType: string
  multiValued: boolean
}): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/ontology/properties', {
    method: 'POST',
    body: JSON.stringify(body)
  })
}

export function publishOntology(): Promise<{ published: boolean; promoted?: number }> {
  return request<{ published: boolean; promoted?: number }>('/api/ontology/publish', {
    method: 'POST'
  })
}

export type OntologyProposal = {
  iri: string
  subjectType: string
  proposedName: string
  label: string
  valueType: string
  multiValued: boolean
  status: string
  evidence?: string
  rejectReason?: string
}

export type PendingFact = {
  id: string
  subjectIri: string
  propertyIri: string
  value: unknown
  confidence: number
  evidence?: string
  layer: string
  ownerUserId?: number
  sourceBatchId?: string
  status: string
}

export function listOntologyProposals(): Promise<OntologyProposal[]> {
  return request<OntologyProposal[]>('/api/ontology/proposals')
}

export function listPendingFacts(): Promise<PendingFact[]> {
  return request<PendingFact[]>('/api/ontology/pending-facts')
}

export function rejectOntologyProposal(iri: string, reason: string): Promise<OntologyProposal> {
  return request<OntologyProposal>('/api/ontology/proposals/reject', {
    method: 'POST',
    body: JSON.stringify({ iri, reason })
  })
}

export function updateOntologyProposal(iri: string, label: string, valueType: string): Promise<OntologyProposal> {
  return request<OntologyProposal>('/api/ontology/proposals/update', {
    method: 'POST',
    body: JSON.stringify({ iri, label, valueType })
  })
}

export function updateOntologyProperty(body: {
  iri: string
  label?: string
  description?: string
  group?: string
  order?: number
  showInDetail?: boolean
  showInList?: boolean
  searchable?: boolean
  multiValued?: boolean
  required?: boolean
  valueType?: string
}): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/ontology/properties', {
    method: 'PATCH',
    body: JSON.stringify(body)
  })
}

export function deprecateOntologyProperty(iri: string): Promise<{ iri: string; deprecated: boolean }> {
  return request<{ iri: string; deprecated: boolean }>('/api/ontology/properties/deprecate', {
    method: 'POST',
    body: JSON.stringify({ iri })
  })
}

export function listTags(): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>('/api/tags')
}

export function listManageableTags(): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>('/api/tags?scope=manage')
}

export function createTag(name: string): Promise<ArchiveTag> {
  return request<ArchiveTag>('/api/tags', {
    method: 'POST',
    body: JSON.stringify({ name })
  })
}

export function grantTag(
  tagId: string,
  subjectType: string,
  subjectId: string
): Promise<{ tagId: string }> {
  return request<{ tagId: string }>(`/api/tags/${encodeURIComponent(tagId)}/grants`, {
    method: 'POST',
    body: JSON.stringify({ subjectType, subjectId })
  })
}

export function fetchArchiveTags(iri: string): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>(`/api/archives/${encodeArchiveIri(iri)}/tags`)
}

export function tagArchive(iri: string, tagId: string, layer: 'public' | 'private'): Promise<{ tagged: boolean }> {
  return request<{ tagged: boolean }>(`/api/archives/${encodeArchiveIri(iri)}/tags`, {
    method: 'POST',
    body: JSON.stringify({ tagId, layer })
  })
}

export function untagArchive(
  iri: string,
  tagId: string,
  layer: 'public' | 'private',
  assignmentOwnerUserId?: number | null
): Promise<{ untagged: boolean }> {
  return request<{ untagged: boolean }>(`/api/archives/${encodeArchiveIri(iri)}/tags`, {
    method: 'DELETE',
    body: JSON.stringify({ tagId, layer, assignmentOwnerUserId: assignmentOwnerUserId ?? null })
  })
}

export type BatchProgress = {
  batchId: string
  status: string
  total: number
  success: number
  failed: number
  pendingReview: number
  error?: string | null
}

export type BatchTask = BatchProgress & {
  layer?: string
  kind?: string
  filename?: string | null
  createdAt?: string | null
}

export type ExtractReview = {
  id: string
  batchId: string
  type: string
  layer: string
  status: string
  reason: string
  rejectReason?: string
  candidate?: Record<string, unknown>
}

export function submitExtractStructured(
  records: Array<Record<string, unknown>>,
  layer: 'private' | 'public'
): Promise<{ batchId: string }> {
  return request<{ batchId: string }>('/api/extract/structured', {
    method: 'POST',
    body: JSON.stringify({ records, layer })
  })
}

export async function uploadAvatar(
  iri: string,
  file: File,
  layer: 'private' | 'public'
): Promise<{ objectId: string; url: string; layer: string }> {
  const body = new FormData()
  body.append('file', file)
  body.append('layer', layer)
  const response = await fetch(apiUrl(`/api/archives/${encodeArchiveIri(iri)}/avatar`), {
    method: 'POST', headers: sessionHeaders(), body
  })
  const payload = await response.json().catch(() => null)
  if (response.status === 401 || payload?.code === 401) {
    clearSession()
    throw new ApiError(401, 401, payload?.message || '未登录或登录已失效')
  }
  if (!response.ok || (payload && payload.code !== 0 && payload.code !== undefined)) {
    throw new ApiError(
      response.status,
      payload?.code ?? response.status,
      payload?.message || `请求失败 (${response.status})`
    )
  }
  return (payload?.data ?? payload) as { objectId: string; url: string; layer: string }
}

export async function submitExtractTabular(file: File, layer: 'private' | 'public'): Promise<{ batchId: string }> {
  return submitExtractUpload('/api/extract/tabular', file, layer)
}

export async function submitExtractSql(file: File, layer: 'private' | 'public'): Promise<{ batchId: string }> {
  return submitExtractUpload('/api/extract/sql', file, layer)
}

export async function submitExtractFile(file: File, layer: 'private' | 'public'): Promise<{ batchId: string }> {
  return submitExtractUpload('/api/extract/files', file, layer)
}

async function submitExtractUpload(
  url: string,
  file: File,
  layer: 'private' | 'public'
): Promise<{ batchId: string }> {
  const session = loadSession()
  const headers = new Headers()
  if (session) {
    headers.set('userId', session.userId)
    headers.set('loginName', session.loginName)
    headers.set('tgt', session.tgt)
  }
  const body = new FormData()
  body.append('file', file)
  body.append('layer', layer)
  const response = await fetch(apiUrl(url), { method: 'POST', headers, body })
  const payload = await response.json().catch(() => null)
  if (response.status === 401 || payload?.code === 401) {
    clearSession()
    throw new ApiError(401, 401, payload?.message || '未登录或登录已失效')
  }
  if (!response.ok || (payload && payload.code !== 0 && payload.code !== undefined)) {
    throw new ApiError(
      response.status,
      payload?.code ?? response.status,
      payload?.message || `请求失败 (${response.status})`
    )
  }
  return (payload?.data ?? payload) as { batchId: string }
}

export function fetchExtractBatch(batchId: string): Promise<BatchProgress> {
  return request<BatchProgress>(`/api/extract/batches/${encodeURIComponent(batchId)}`)
}

export function listExtractBatches(): Promise<BatchTask[]> {
  return request<BatchTask[]>('/api/extract/batches')
}

export function retryExtractBatch(batchId: string): Promise<{ batchId: string }> {
  return request<{ batchId: string }>(`/api/extract/batches/${encodeURIComponent(batchId)}/retry`, {
    method: 'POST'
  })
}

export function listExtractReviews(): Promise<ExtractReview[]> {
  return request<ExtractReview[]>('/api/extract/reviews')
}

export function approveExtractReview(
  id: string,
  confirmedIris?: Record<string, string>
): Promise<ExtractReview> {
  const init: RequestInit = { method: 'POST' }
  if (confirmedIris && Object.keys(confirmedIris).length > 0) {
    init.body = JSON.stringify(confirmedIris)
  }
  return request<ExtractReview>(`/api/extract/reviews/${encodeURIComponent(id)}/approve`, init)
}

export function rejectExtractReview(id: string, reason: string): Promise<ExtractReview> {
  return request<ExtractReview>(`/api/extract/reviews/${encodeURIComponent(id)}/reject`, {
    method: 'POST',
    body: JSON.stringify({ reason })
  })
}

export type TagReview = {
  id: string
  archiveIri: string
  tagName: string
  layer: string
  confidence: number
  evidence?: string
  status: string
}

export type ReviewAssistSuggestion = {
  reviewId: string
  kind: string
  decision: string
  reason: string
  confidence: number
}

export function listTagReviews(): Promise<TagReview[]> {
  return request<TagReview[]>('/api/agents/tag-reviews')
}

export function approveTagReview(id: string): Promise<TagReview> {
  return request<TagReview>(`/api/agents/tag-reviews/${encodeURIComponent(id)}/approve`, {
    method: 'POST'
  })
}

export function rejectTagReview(id: string): Promise<TagReview> {
  return request<TagReview>(`/api/agents/tag-reviews/${encodeURIComponent(id)}/reject`, {
    method: 'POST'
  })
}

export function requestReviewAssist(
  reviewId: string,
  kind: 'extract' | 'tag'
): Promise<{ approved: boolean; suggestion: ReviewAssistSuggestion }> {
  return request<{ approved: boolean; suggestion: ReviewAssistSuggestion }>('/api/agents/review-assist', {
    method: 'POST',
    body: JSON.stringify({ reviewId, kind })
  })
}

export function runTaggingNow(): Promise<{ processed: number; autoApplied: number; status: string }> {
  return request<{ processed: number; autoApplied: number; status: string }>('/api/agents/tagging/run', {
    method: 'POST'
  })
}

export type OntologySuggestion = {
  action: string
  type: string
  iri: string
  label: string
  valueType: string
  reason: string
}

export function suggestOntology(sourceText: string): Promise<{
  suggestions: OntologySuggestion[]
  published: boolean
}> {
  return request<{ suggestions: OntologySuggestion[]; published: boolean }>('/api/agents/ontology-suggest', {
    method: 'POST',
    body: JSON.stringify({ sourceText })
  })
}

export type ExportJob = {
  jobId: string
  status: string
  total: number
  error?: string
}

export function submitExport(body: {
  type: 'Person' | 'Organization'
  q?: string
  tag?: string | string[]
  org?: string
  person?: string
  filters?: Record<string, string>
  facetFilters?: Record<string, string[]>
}): Promise<ExportJob> {
  const payload = {
    ...body,
    tag: tagIds(body.tag).join(',') || undefined
  }
  return request<ExportJob>('/api/exports', {
    method: 'POST',
    body: JSON.stringify(payload)
  })
}

export function fetchExportJob(jobId: string): Promise<ExportJob> {
  return request<ExportJob>(`/api/exports/${encodeURIComponent(jobId)}`)
}

export async function downloadExportFile(jobId: string): Promise<Blob> {
  const session = loadSession()
  const headers = new Headers()
  if (session) {
    headers.set('userId', session.userId)
    headers.set('loginName', session.loginName)
    headers.set('tgt', session.tgt)
  }
  const response = await fetch(apiUrl(`/api/exports/${encodeURIComponent(jobId)}/file`), { headers })
  if (response.status === 401) {
    clearSession()
    throw new ApiError(401, 401, '未登录或登录已失效')
  }
  if (!response.ok) {
    throw new ApiError(response.status, response.status, `导出下载失败 (${response.status})`)
  }
  return response.blob()
}

function sessionHeaders(): Headers {
  const session = loadSession()
  const headers = new Headers()
  if (session) {
    headers.set('userId', session.userId)
    headers.set('loginName', session.loginName)
    headers.set('tgt', session.tgt)
  }
  return headers
}

export async function uploadAttachment(iri: string, file: File): Promise<{ url: string }> {
  const body = new FormData()
  body.append('file', file)
  const response = await fetch(apiUrl(`/api/archives/${encodeArchiveIri(iri)}/attachments`), {
    method: 'POST', headers: sessionHeaders(), body
  })
  const payload = await response.json().catch(() => null)
  if (response.status === 401 || payload?.code === 401) {
    clearSession()
    throw new ApiError(401, 401, payload?.message || '未登录或登录已失效')
  }
  if (!response.ok || payload?.code !== 0) {
    throw new ApiError(response.status, payload?.code ?? response.status, payload?.message || '附件上传失败')
  }
  return payload.data
}

export async function fetchAttachment(url: string): Promise<Blob> {
  const response = await fetch(apiUrl(url), { headers: sessionHeaders() })
  if (response.status === 401) {
    const payload = await response.json().catch(() => null)
    clearSession()
    throw new ApiError(401, 401, payload?.message || '未登录或登录已失效')
  }
  if (!response.ok) {
    throw new ApiError(response.status, response.status, `附件读取失败 (${response.status})`)
  }
  return response.blob()
}

export function addRelation(
  iri: string,
  body: { peerIri: string; type: string; direction?: string; layer: Layer }
): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}/relations`, {
    method: 'POST',
    body: JSON.stringify(body)
  })
}

export function addCommunication(
  iri: string,
  body: {
    peerIri: string
    channel: string
    occurredAt: string
    direction: string
    durationSeconds?: number
    size?: number
    layer: Layer
  }
): Promise<{ id: string }> {
  return request<{ id: string }>(`/api/archives/${encodeArchiveIri(iri)}/communications`, {
    method: 'POST',
    body: JSON.stringify(body)
  })
}
