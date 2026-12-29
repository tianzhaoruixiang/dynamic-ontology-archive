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

export type GeneralArgument = {
  userId: number | string
  loginName: string
  userIp: string
}

export type FilePayload = {
  fileName: string
  contentType: string
  contentBase64: string
}

function generalArgument(): GeneralArgument {
  const session = loadSession()
  const numericId = session ? Number(session.userId) : 0
  return {
    userId: Number.isFinite(numericId) ? numericId : (session?.userId ?? ''),
    loginName: session?.loginName ?? '',
    userIp: '127.0.0.1'
  }
}

async function request<T>(path: string, jsonArg: unknown = {}): Promise<T> {
  const session = loadSession()
  const headers = new Headers({ 'Content-Type': 'application/json' })
  if (session) {
    headers.set('tgt', session.tgt)
  }
  const body = JSON.stringify({
    jsonArg: jsonArg ?? {},
    generalArgument: generalArgument()
  })
  const response = await fetch(apiUrl(path), { method: 'POST', headers, body })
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

function readFileBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => {
      const result = String(reader.result || '')
      const comma = result.indexOf(',')
      resolve(comma >= 0 ? result.slice(comma + 1) : result)
    }
    reader.onerror = () => reject(reader.error || new Error('文件读取失败'))
    reader.readAsDataURL(file)
  })
}

async function filePayload(file: File): Promise<FilePayload> {
  return {
    fileName: file.name,
    contentType: file.type || '',
    contentBase64: await readFileBase64(file)
  }
}

function blobFromPayload(payload: FilePayload): Blob {
  const binary = atob(payload.contentBase64 || '')
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i)
  }
  return new Blob([bytes], { type: payload.contentType || 'application/octet-stream' })
}

export async function fetchBlob(path: string): Promise<Blob> {
  return blobFromPayload(await request<FilePayload>(path, {}))
}

export function fetchMe(): Promise<CurrentUser> {
  return request<CurrentUser>('/api/me', {})
}

export function fetchSchema(type: 'Person' | 'Organization'): Promise<UiSchema> {
  return request<UiSchema>('/api/ontology/schema', { type })
}

export function fetchOptions(type: 'Person' | 'Organization'): Promise<Record<string, SchemaOption[]>> {
  return request<Record<string, SchemaOption[]>>('/api/ontology/options', { type })
}

export function fetchArchive(iri: string): Promise<ArchiveView> {
  return request<ArchiveView>(`/api/archives/${encodeArchiveIri(iri)}`, {})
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
  return request<PersonAnalysis>('/api/person-analysis', { iri, page, size })
}

export function putPrivate(iri: string, values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}/private`, values)
}

export function putPublic(iri: string, values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>(`/api/archives/${encodeArchiveIri(iri)}/update`, values)
}

export function listPersons(): Promise<ArchiveListItem[]> {
  return request<ArchiveListItem[]>('/api/persons', {})
}

export function listOrgs(): Promise<ArchiveListItem[]> {
  return request<ArchiveListItem[]>('/api/orgs', {})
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
  return request<SearchPage>('/api/search', {
    type: params.type,
    page: params.page ?? 1,
    size: params.size ?? 20,
    q: params.q,
    tag: tagIds(params.tag),
    org: params.org,
    person: params.person,
    filters: params.filters,
    facetFilters: params.facetFilters
  })
}

function tagIds(tag?: string | string[]) {
  if (!tag) {
    return []
  }
  return (Array.isArray(tag) ? tag : tag.split(',')).map((item) => item.trim()).filter(Boolean)
}

export function createPerson(values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/persons/create', values)
}

export function createOrg(values: Record<string, unknown>): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/orgs/create', values)
}

export function addOntologyProperty(body: {
  type: string
  iri: string
  label: string
  valueType: string
  multiValued: boolean
}): Promise<{ iri: string }> {
  return request<{ iri: string }>('/api/ontology/properties', body)
}

export function publishOntology(): Promise<{ published: boolean; promoted?: number }> {
  return request<{ published: boolean; promoted?: number }>('/api/ontology/publish', {})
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
  return request<OntologyProposal[]>('/api/ontology/proposals', {})
}

export function listPendingFacts(): Promise<PendingFact[]> {
  return request<PendingFact[]>('/api/ontology/pending-facts', {})
}

export function rejectOntologyProposal(iri: string, reason: string): Promise<OntologyProposal> {
  return request<OntologyProposal>('/api/ontology/proposals/reject', { iri, reason })
}

export function updateOntologyProposal(iri: string, label: string, valueType: string): Promise<OntologyProposal> {
  return request<OntologyProposal>('/api/ontology/proposals/update', { iri, label, valueType })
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
  return request<{ iri: string }>('/api/ontology/properties/update', body)
}

export function deprecateOntologyProperty(iri: string): Promise<{ iri: string; deprecated: boolean }> {
  return request<{ iri: string; deprecated: boolean }>('/api/ontology/properties/deprecate', { iri })
}

export function listTags(): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>('/api/tags', {})
}

export function listManageableTags(): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>('/api/tags', { scope: 'manage' })
}

export function createTag(name: string): Promise<ArchiveTag> {
  return request<ArchiveTag>('/api/tags/create', { name })
}

export function grantTag(
  tagId: string,
  subjectType: string,
  subjectId: string
): Promise<{ tagId: string }> {
  return request<{ tagId: string }>(
    `/api/tags/${encodeURIComponent(tagId)}/grants/create`,
    { subjectType, subjectId }
  )
}

export function fetchArchiveTags(iri: string): Promise<ArchiveTag[]> {
  return request<ArchiveTag[]>(`/api/archives/${encodeArchiveIri(iri)}/tags`, {})
}

export function tagArchive(iri: string, tagId: string, layer: 'public' | 'private'): Promise<{ tagged: boolean }> {
  return request<{ tagged: boolean }>(
    `/api/archives/${encodeArchiveIri(iri)}/tags/add`,
    { tagId, layer }
  )
}

export function untagArchive(
  iri: string,
  tagId: string,
  layer: 'public' | 'private',
  assignmentOwnerUserId?: number | null
): Promise<{ untagged: boolean }> {
  return request<{ untagged: boolean }>(
    `/api/archives/${encodeArchiveIri(iri)}/tags/remove`,
    { tagId, layer, assignmentOwnerUserId: assignmentOwnerUserId ?? null }
  )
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
  return request<{ batchId: string }>('/api/extract/structured', { records, layer })
}

export async function uploadAvatar(
  iri: string,
  file: File,
  layer: 'private' | 'public'
): Promise<{ objectId: string; url: string; layer: string }> {
  return request<{ objectId: string; url: string; layer: string }>(
    `/api/archives/${encodeArchiveIri(iri)}/avatar`,
    { ...(await filePayload(file)), layer }
  )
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
  return request<{ batchId: string }>(url, { ...(await filePayload(file)), layer })
}

export function fetchExtractBatch(batchId: string): Promise<BatchProgress> {
  return request<BatchProgress>(
    `/api/extract/batches/${encodeURIComponent(batchId)}`, {}
  )
}

export function listExtractBatches(): Promise<BatchTask[]> {
  return request<BatchTask[]>('/api/extract/batches', {})
}

export function retryExtractBatch(batchId: string): Promise<{ batchId: string }> {
  return request<{ batchId: string }>(
    `/api/extract/batches/${encodeURIComponent(batchId)}/retry`, {}
  )
}

export function listExtractReviews(): Promise<ExtractReview[]> {
  return request<ExtractReview[]>('/api/extract/reviews', {})
}

export function approveExtractReview(
  id: string,
  confirmedIris?: Record<string, string>
): Promise<ExtractReview> {
  return request<ExtractReview>(
    `/api/extract/reviews/${encodeURIComponent(id)}/approve`,
    confirmedIris && Object.keys(confirmedIris).length > 0 ? confirmedIris : {}
  )
}

export function rejectExtractReview(id: string, reason: string): Promise<ExtractReview> {
  return request<ExtractReview>(
    `/api/extract/reviews/${encodeURIComponent(id)}/reject`,
    { reason }
  )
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
  return request<TagReview[]>('/api/agents/tag-reviews', {})
}

export function approveTagReview(id: string): Promise<TagReview> {
  return request<TagReview>(
    `/api/agents/tag-reviews/${encodeURIComponent(id)}/approve`, {}
  )
}

export function rejectTagReview(id: string): Promise<TagReview> {
  return request<TagReview>(
    `/api/agents/tag-reviews/${encodeURIComponent(id)}/reject`, {}
  )
}

export function requestReviewAssist(
  reviewId: string,
  kind: 'extract' | 'tag'
): Promise<{ approved: boolean; suggestion: ReviewAssistSuggestion }> {
  return request<{ approved: boolean; suggestion: ReviewAssistSuggestion }>(
    '/api/agents/review-assist', { reviewId, kind }
  )
}

export function runTaggingNow(): Promise<{ processed: number; autoApplied: number; status: string }> {
  return request<{ processed: number; autoApplied: number; status: string }>(
    '/api/agents/tagging/run', {}
  )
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
  return request<{ suggestions: OntologySuggestion[]; published: boolean }>(
    '/api/agents/ontology-suggest', { sourceText }
  )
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
  return request<ExportJob>('/api/exports', payload)
}

export function fetchExportJob(jobId: string): Promise<ExportJob> {
  return request<ExportJob>(`/api/exports/${encodeURIComponent(jobId)}`, {})
}

export async function downloadExportFile(jobId: string): Promise<Blob> {
  return fetchBlob(`/api/exports/${encodeURIComponent(jobId)}/file`)
}

export async function uploadAttachment(iri: string, file: File): Promise<{ url: string }> {
  return request<{ url: string }>(
    `/api/archives/${encodeArchiveIri(iri)}/attachments`,
    await filePayload(file)
  )
}

export async function fetchAttachment(url: string): Promise<Blob> {
  return fetchBlob(url)
}

export function addRelation(
  iri: string,
  body: { peerIri: string; type: string; direction?: string; layer: Layer }
): Promise<{ iri: string }> {
  return request<{ iri: string }>(
    `/api/archives/${encodeArchiveIri(iri)}/relations`, body
  )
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
  return request<{ id: string }>(
    `/api/archives/${encodeArchiveIri(iri)}/communications`, body
  )
}
