import { flushPromises, mount, type DOMWrapper } from '@vue/test-utils'
import { Popconfirm, Select } from 'ant-design-vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import SchemaForm from '../components/SchemaForm.vue'
import TagPanel from '../components/TagPanel.vue'
import RecordList from '../components/dossier/RecordList.vue'
import { base64Of, parseRequest, requestJsonArg, settleFileRead } from '../test-helpers'
import ArchiveDetailPage from './ArchiveDetailPage.vue'

export const PERSON = 'https://archive.local/id/person/1'
const A = 'https://archive.local/ontology/archive#'
const base = {
  multiValued: true, required: false, deprecated: false, group: '', order: 1,
  showInDetail: true, showInList: false, searchable: false
}
const properties = [
  { ...base, iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string' },
  { ...base, iri: 'https://schema.org/telephone', name: 'telephone', label: '电话', valueType: 'string' },
  { ...base, iri: 'https://schema.org/jobTitle', name: 'jobTitle', label: '职务', valueType: 'string' },
  {
    ...base, iri: `${A}stainRecord`, name: 'stainRecord', label: '污点劣迹', valueType: 'record',
    recordFields: [
      { name: 'summary', label: '污点描述', valueType: 'string', required: true, order: 1 },
      { name: 'negative', label: '负面记录', valueType: 'boolean', required: false, order: 2 }
    ]
  }
]

const mounted: (() => void)[] = []
afterEach(() => {
  while (mounted.length) mounted.pop()!()
})

export async function mountPerson(
  archive: Record<string, unknown>, roles = ['ADMIN'], schemaProperties: unknown[] = properties,
  reply: (url: string, init?: RequestInit) => unknown = () => undefined
) {
  localStorage.setItem('archive.session', JSON.stringify({ userId: '1', loginName: 'admin', tgt: 't' }))
  const fetchMock = vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    const custom = await reply(url, init)
    if (custom instanceof Response) return custom
    let data: unknown = { iri: PERSON, type: 'Person', publicValues: {}, privateValues: {}, ...archive }
    if (url.includes('/api/ontology/schema')) data = { type: 'Person', version: '1', properties: schemaProperties }
    else if (url.includes('/api/ontology/options')) data = {}
    else if (url.includes('/api/me')) {
      data = { userId: 1, loginName: 'admin', trueName: '', departmentId: 1, roles, permissions: [] }
    } else if (url.includes('/tags')) data = []
    else if (url.includes('/api/search')) data = { items: [], total: 0, page: 1, size: 20 }
    else if (url.includes('/api/person-analysis')) {
      data = {
        relatedPersons: [], graph: { nodes: [], edges: [] },
        communications: { items: [], total: 0, page: 1, size: 20 }, stats: null, statsError: null
      }
    }
    return new Response(JSON.stringify({ code: 0, data: custom ?? data }), { status: 200 })
  })
  vi.stubGlobal('fetch', fetchMock)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: { template: '<div />' } }]
  })
  const wrapper = mount(ArchiveDetailPage, {
    props: { iri: encodeURIComponent(PERSON) },
    global: { plugins: [router] }
  })
  mounted.push(() => wrapper.unmount())
  await flushPromises()
  return { wrapper, fetchMock }
}

test('person page shows prototype sections without portrait analysis', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  expect(wrapper.findAll('.dossier-section')).toHaveLength(18)
  expect(wrapper.text()).toContain('染色身份')
  expect(wrapper.text()).toContain('暂无数据')
  expect(wrapper.text()).not.toContain('帮我分析')
  expect(wrapper.text()).not.toContain('人物画像')
})

test('private value hides the public value and is marked', async () => {
  const { wrapper } = await mountPerson({
    publicValues: { 'https://schema.org/name': '甲', 'https://schema.org/telephone': '公开号码' },
    privateValues: { 'https://schema.org/telephone': '私有号码' }
  })
  const codes = wrapper.find('#dossier-codes')
  expect(codes.text()).toContain('私有号码')
  expect(codes.find('.private-mark').text()).toBe('私有')
  expect(codes.text()).not.toContain('公开号码')
})

test('switching off empty panels keeps only sections with values', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  await wrapper.find('.dossier-nav .ant-switch').trigger('click')
  expect(wrapper.findAll('.dossier-section').map((item) => item.attributes('id'))).toEqual(['dossier-basic'])
})

test('stain records can be filtered by tag and keyword', async () => {
  const { wrapper } = await mountPerson({
    publicValues: { [`${A}stainRecord`]: [{ summary: '记录一' }, { summary: '记录二', negative: false }] }
  })
  const stains = wrapper.find('#dossier-stains')
  await stains.find('[data-test="negative-only"]').trigger('click')
  expect(stains.text()).toContain('记录一')
  expect(stains.text()).not.toContain('记录二')
  await stains.find('[data-test="all-stains"]').trigger('click')
  await stains.find('input').setValue('二')
  expect(stains.text()).not.toContain('记录一')
  expect(stains.text()).toContain('记录二')
})

test('other users private records are shown apart from own overlay', async () => {
  const { wrapper } = await mountPerson({
    adminPrivateByUser: { 7: { [`${A}stainRecord`]: { summary: '他人记录' } } }
  })
  expect(wrapper.find('#dossier-stains').text()).not.toContain('他人记录')
  expect(wrapper.find('.dossier-others').text()).toContain('他人记录')
})

test('properties hidden from detail appear neither in the side bar nor in other users values', async () => {
  const hidden = (iri: string, label: string, extra = {}) =>
    ({ ...base, iri, name: label, label, valueType: 'string', showInDetail: false, ...extra })
  const values = {
    'https://schema.org/jobTitle': '可见职务',
    'https://schema.org/worksFor': '隐藏机构',
    'https://schema.org/address': '隐藏地址',
    'https://schema.org/alternateName': '隐藏外文名',
    [`${A}healthRecord`]: { summary: '隐藏健康记录' }
  }
  const { wrapper } = await mountPerson({ publicValues: values, adminPrivateByUser: { 7: values } }, ['ADMIN'], [
    ...properties,
    hidden('https://schema.org/worksFor', '服务机构'),
    hidden('https://schema.org/address', '地址'),
    hidden('https://schema.org/alternateName', '别名'),
    hidden(`${A}healthRecord`, '健康状况', {
      valueType: 'record',
      recordFields: [{ name: 'summary', label: '描述', valueType: 'string', required: true, order: 1 }]
    })
  ])
  const facts = wrapper.find('.dossier-facts')
  expect(facts.text()).toContain('机构与职务')
  expect(facts.text()).toContain('可见职务')
  expect(facts.text()).not.toContain('家庭地址')
  expect(facts.text()).not.toContain('证件号码')
  expect(wrapper.find('.dossier-side').text()).not.toContain('隐藏')
  expect(wrapper.find('.dossier-others').text()).toContain('可见职务')
  expect(wrapper.find('.dossier-others').text()).not.toContain('隐藏')
})

test('boolean values are shown in Chinese', async () => {
  const flag = `${A}verified`
  const { wrapper } = await mountPerson({ publicValues: { [flag]: 'true' } }, ['ADMIN'], [
    ...properties,
    { ...base, iri: flag, name: 'verified', label: '已核实', valueType: 'boolean' }
  ])
  expect(wrapper.find('#dossier-other').text()).toContain('已核实')
  expect(wrapper.find('#dossier-other').text()).toContain('是')
})

function analysisWith(item: Record<string, unknown>, total = 1) {
  const peer = 'https://archive.local/id/person/2'
  return {
    relatedPersons: [{ iri: peer, name: '乙', type: 'colleague', typeLabel: '同事', directionLabel: '', layer: 'public' }],
    graph: { nodes: [], edges: [] },
    communications: {
      items: [{ id: 'c1', peerIri: peer, peerName: '乙', channel: 'call', direction: 'outbound', layer: 'public', ...item }],
      total, page: 1, size: 20
    },
    stats: null, statsError: null
  }
}

function failed(message: string) {
  return new Response(JSON.stringify({ code: 500, data: null, message }), { status: 500 })
}

test('switching to another person does not carry over the stain filter', async () => {
  const other = encodeURIComponent('https://archive.local/id/person/2')
  const { wrapper } = await mountPerson(
    { publicValues: { [`${A}stainRecord`]: [{ summary: '甲记录' }] } }, ['ADMIN'], properties,
    (url) => url.endsWith(`/api/archives/${other}`)
      ? {
          iri: decodeURIComponent(other), type: 'Person', privateValues: {},
          publicValues: { [`${A}stainRecord`]: [{ summary: '乙记录一' }, { summary: '乙记录二', negative: false }] }
        }
      : undefined
  )
  await wrapper.find('#dossier-stains [data-test="negative-only"]').trigger('click')
  await wrapper.find('#dossier-stains input').setValue('甲')
  await wrapper.setProps({ iri: other })
  await flushPromises()
  const stains = wrapper.find('#dossier-stains').text()
  expect(stains).toContain('乙记录一')
  expect(stains).toContain('乙记录二')
  expect(stains).not.toContain('甲记录')
})

test('avatar is uploaded to the archive on screen', async () => {
  const shown = 'https://archive.local/id/person/shown'
  const { wrapper, fetchMock } = await mountPerson({ iri: shown })
  const input = wrapper.find('.avatar-upload input')
  Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'a.png', { type: 'image/png' })] })
  await input.trigger('change')
  await settleFileRead()
  await flushPromises()
  const upload = fetchMock.mock.calls.find((call) => String(call[0]).endsWith('/avatar'))
  expect(String(upload?.[0])).toContain(encodeURIComponent(shown))
  expect(upload?.[1]?.method).toBe('POST')
  expect(requestJsonArg(upload?.[1])).toEqual({
    fileName: 'a.png',
    contentType: 'image/png',
    contentBase64: base64Of('x'),
    layer: 'public'
  })
  expect(parseRequest(upload?.[1]).generalArgument).toEqual({
    userId: 1,
    loginName: 'admin',
    userIp: '127.0.0.1'
  })
})

test('page failure is reported only in the communication section', async () => {
  const { wrapper } = await mountPerson({}, ['ADMIN'], properties, (url, init) => {
    if (!url.includes('/api/person-analysis')) return undefined
    return requestJsonArg(init).page === 2 ? failed('page failed') : analysisWith({ occurredAt: '2026-12-01T10:00:00Z' }, 21)
  })
  await wrapper.find('.ant-pagination-next').trigger('click')
  await flushPromises()
  expect(wrapper.find('#dossier-communications').text()).toContain('page failed')
  expect(wrapper.find('#dossier-relations').text()).not.toContain('page failed')
  expect(wrapper.find('#dossier-relations').text()).toContain('同事')
})

test('first analysis failure is reported in both sections', async () => {
  const { wrapper } = await mountPerson({}, ['ADMIN'], properties, (url) =>
    url.includes('/api/person-analysis') ? failed('analysis failed') : undefined)
  expect(wrapper.find('#dossier-communications').text()).toContain('analysis failed')
  expect(wrapper.find('#dossier-relations').text()).toContain('analysis failed')
})

test('invalid times are shown as entered', async () => {
  const track = `${A}activityTrack`
  const { wrapper } = await mountPerson(
    { publicValues: { [track]: { time: '约T时' } } }, ['ADMIN'],
    [...properties, {
      ...base, iri: track, name: 'activityTrack', label: '活动轨迹', valueType: 'record',
      recordFields: [{ name: 'time', label: '时间', valueType: 'datetime', required: true, order: 1 }]
    }],
    (url) => url.includes('/api/person-analysis') ? analysisWith({ occurredAt: '时间不详' }) : undefined
  )
  expect(wrapper.find('#dossier-communications').text()).toContain('时间不详')
  expect(wrapper.find('#dossier-tracks').text()).toContain('约T时')
  expect(wrapper.text()).not.toContain('Invalid Date')
})

test('stain filter without matches says so', async () => {
  const { wrapper } = await mountPerson({ publicValues: { [`${A}stainRecord`]: { summary: '记录一' } } })
  const stains = wrapper.find('#dossier-stains')
  expect(stains.text()).not.toContain('没有符合条件的记录')
  await stains.find('input').setValue('不存在')
  expect(stains.text()).toContain('没有符合条件的记录')
})

test('avatar falls back to other users private image only when own layers have none', async () => {
  const image = 'https://schema.org/image'
  const others = { adminPrivateByUser: { 7: { [image]: 'https://example.com/others.png' } } }
  const fallback = await mountPerson(others)
  expect(fallback.wrapper.find('.dossier-side img').attributes('src')).toBe('https://example.com/others.png')
  const own = await mountPerson({ ...others, publicValues: { [image]: 'https://example.com/own.png' } })
  expect(own.wrapper.find('.dossier-side img').attributes('src')).toBe('https://example.com/own.png')
})

const IMAGE = 'https://schema.org/image'
const REMOVE_PRIVATE = '[data-test="remove-private-avatar"]'
const REMOVE_PUBLIC = '[data-test="remove-public-avatar"]'

// 确认框挂在 body 上，点开后要等它渲染出来
async function confirmPopup() {
  const button = await vi.waitFor(() => {
    const buttons = document.querySelectorAll<HTMLElement>('.ant-popover:not(.ant-popover-hidden) .ant-btn-primary')
    expect(buttons).toHaveLength(1)
    return buttons[0]
  })
  button.click()
}

test('removing the private avatar shows the public one again', async () => {
  const values = { [IMAGE]: 'https://example.com/public.png' }
  let privateValues: Record<string, unknown> = { [IMAGE]: 'https://example.com/private.png' }
  const { wrapper, fetchMock } = await mountPerson({}, MEMBER, properties, (url) => {
    if (url.endsWith('/private')) privateValues = {}
    return url.endsWith(`/api/archives/${encodeURIComponent(PERSON)}`)
      ? { iri: PERSON, type: 'Person', publicValues: values, privateValues }
      : undefined
  })
  const avatar = () => wrapper.find('.dossier-side img').attributes('src')
  expect(avatar()).toBe('https://example.com/private.png')
  expect(wrapper.find(REMOVE_PRIVATE).text()).toBe('移除私有头像')
  expect(wrapper.find(REMOVE_PUBLIC).exists()).toBe(false)
  await wrapper.find(REMOVE_PRIVATE).trigger('click')
  expect(puts(fetchMock)).toEqual([])
  await confirmPopup()
  await flushPromises()
  expect(puts(fetchMock)).toEqual([
    { url: expect.stringMatching(/\/private$/), method: 'POST', body: { [IMAGE]: [] } }
  ])
  expect(avatar()).toBe('https://example.com/public.png')
  expect(wrapper.find(REMOVE_PRIVATE).exists()).toBe(false)
  wrapper.unmount()
})

test('public avatar can be removed only with public permission', async () => {
  const archive = { publicValues: { [IMAGE]: 'https://example.com/public.png' } }
  expect((await mountPerson(archive, MEMBER)).wrapper.find(REMOVE_PUBLIC).exists()).toBe(false)
  expect((await mountPerson({})).wrapper.find(REMOVE_PUBLIC).exists()).toBe(false)

  const { wrapper, fetchMock } = await mountPerson(archive)
  expect(wrapper.find(REMOVE_PUBLIC).text()).toBe('移除公开头像')
  expect(wrapper.find(REMOVE_PRIVATE).exists()).toBe(false)
  await wrapper.find(REMOVE_PUBLIC).trigger('click')
  await confirmPopup()
  await flushPromises()
  const [write] = puts(fetchMock)
  expect(write.url).not.toContain('/private')
  expect(write.body).toEqual({ [IMAGE]: [] })
  wrapper.unmount()
})

test('removing an avatar sends one request, blocks other writes and shows the reason on failure', async () => {
  let finish: (response: Response) => void = () => undefined
  const { wrapper, fetchMock } = await mountPerson(
    { publicValues: { [IMAGE]: 'https://example.com/public.png' } }, ['ADMIN'], properties,
    (url) => isArchiveWrite(url) ? new Promise<Response>((resolve) => { finish = resolve }) : undefined
  )
  const disabled = (selector: string) => wrapper.find(selector).attributes('disabled') !== undefined
  const confirm = wrapper.findAllComponents(Popconfirm).find((item) => item.props('title') === '确定移除公开头像？所有人都将看不到它。')!
  confirm.vm.$emit('confirm')
  confirm.vm.$emit('confirm')
  await flushPromises()
  expect(puts(fetchMock)).toHaveLength(1)
  expect([disabled(REMOVE_PUBLIC), disabled('.avatar-upload input')]).toEqual([true, true])

  finish(failed('移除被拒绝'))
  await flushPromises()
  expect(wrapper.find('.ant-alert').text()).toContain('移除被拒绝')
  expect([disabled(REMOVE_PUBLIC), disabled('.avatar-upload input')]).toEqual([false, false])
  wrapper.unmount()
})

test('adding a public record warns when own private records hide it', async () => {
  const hint = '已有私有记录，页面仍只显示私有记录。'
  const { wrapper } = await mountPerson({ privateValues: { [STAIN]: { summary: '私有记录' } } })
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '新增')?.trigger('click')
  const editor = wrapper.find('.dossier-editor')
  expect(editor.text()).toContain(hint)
  await editor.find('input[type="radio"][value="private"]').setValue(true)
  expect(editor.text()).not.toContain(hint)
})

const STAIN = `${A}stainRecord`
const MEMBER = ['USER']

function isArchiveWrite(url: string): boolean {
  return /\/(update|private)$/.test(url)
}

function puts(fetchMock: { mock: { calls: [RequestInfo, RequestInit?][] } }) {
  return fetchMock.mock.calls
    .filter(([url, init]) => init?.method === 'POST' && isArchiveWrite(String(url)))
    .map(([url, init]) => ({ url: String(url), method: init?.method, body: requestJsonArg(init) }))
}

function archiveLoads(fetchMock: { mock: { calls: [RequestInfo, RequestInit?][] } }) {
  return fetchMock.mock.calls.filter(([url, init]) =>
    init?.method === 'POST' && String(url).endsWith(`/api/archives/${encodeURIComponent(PERSON)}`)).length
}

function buttonIn(area: DOMWrapper<Element>, text: string) {
  return area.findAll('button').find((item) => item.text().replace(/\s/g, '') === text)
}

test('adding a record closes the editor and reloads the page', async () => {
  const { wrapper, fetchMock } = await mountPerson({ publicValues: { [STAIN]: { summary: '旧记录' } } })
  await buttonIn(wrapper.find('#dossier-stains'), '新增')?.trigger('click')
  await wrapper.find('[data-field="summary"]').setValue('新记录')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(puts(fetchMock).map((item) => item.method)).toEqual(['POST'])
  expect(puts(fetchMock)[0].url).toMatch(/\/api\/archives\/.*\/update$/)
  expect(puts(fetchMock).map((item) => item.body)).toEqual([
    { [STAIN]: [{ summary: '旧记录' }, { summary: '新记录', negative: true }] }
  ])
  expect(wrapper.find('.dossier-editor').exists()).toBe(false)
  // 首次加载、保存前取最新值、保存后重新加载
  expect(archiveLoads(fetchMock)).toBe(3)
})

test('identity fields opened from the side bar are edited in a dialog', async () => {
  const { wrapper, fetchMock } = await mountPerson({ publicValues: { 'https://schema.org/jobTitle': '旧职务' } })
  const side = wrapper.find('.dossier-side')
  await buttonIn(side, '编辑身份信息')?.trigger('click')
  expect(wrapper.find('.dossier-editor .ant-modal-title').text()).toBe('编辑身份信息')
  wrapper.findComponent(SchemaForm).vm.$emit('update:values', { 'https://schema.org/jobTitle': ['新职务'] })
  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  expect(puts(fetchMock).map((item) => item.body)).toEqual([{ 'https://schema.org/jobTitle': ['新职务'] }])
  expect(wrapper.find('.dossier-editor').exists()).toBe(false)
})

test('repeated deletes send one request and disable the record actions', async () => {
  const records = [{ summary: '记录一' }, { summary: '记录二' }]
  const { wrapper, fetchMock } = await mountPerson({ publicValues: { [STAIN]: records } })
  const list = wrapper.findComponent(RecordList)
  const actions = () => wrapper.findAll('#dossier-stains .record-actions button')
  expect(actions().map((item) => item.attributes('disabled'))).toEqual([undefined, undefined, undefined, undefined])
  list.vm.$emit('remove', records[0])
  list.vm.$emit('remove', records[1])
  await wrapper.vm.$nextTick()
  expect(actions().every((item) => item.attributes('disabled') !== undefined)).toBe(true)
  await flushPromises()
  expect(puts(fetchMock).map((item) => item.body)).toEqual([{ [STAIN]: [{ summary: '记录二' }] }])
  expect(archiveLoads(fetchMock)).toBe(3)
  expect(actions().every((item) => item.attributes('disabled') === undefined)).toBe(true)
})

test('failed delete shows the reason and allows another try', async () => {
  const { wrapper, fetchMock } = await mountPerson({ publicValues: { [STAIN]: { summary: '记录一' } } })
  const list = wrapper.findComponent(RecordList)
  list.vm.$emit('remove', { summary: '已被他人修改' })
  await flushPromises()
  expect(wrapper.find('.ant-alert').text()).toContain('记录已变化')
  list.vm.$emit('remove', { summary: '记录一' })
  await flushPromises()
  expect(puts(fetchMock).map((item) => item.body)).toEqual([{ [STAIN]: [] }])
})

test('users without public permission cannot change public records but can add private ones', async () => {
  const { wrapper } = await mountPerson({ publicValues: { [STAIN]: { summary: '公开记录' } } }, MEMBER)
  const stains = wrapper.find('#dossier-stains')
  expect(stains.find('.record-actions').exists()).toBe(false)
  await buttonIn(stains, '新增')?.trigger('click')
  expect(wrapper.find('.dossier-editor input[value="public"]').attributes('disabled')).toBeDefined()
  expect((wrapper.find('.dossier-editor input[value="private"]').element as HTMLInputElement).checked).toBe(true)
})

test('own private records are edited in the private layer', async () => {
  const { wrapper, fetchMock } = await mountPerson({ privateValues: { [STAIN]: { summary: '私有记录' } } }, MEMBER)
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '编辑')?.trigger('click')
  await wrapper.find('.dossier-editor [data-field="summary"]').setValue('改后')
  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  const [write] = puts(fetchMock)
  expect(write.url).toContain('/private')
  expect(write.body).toEqual({ [STAIN]: [{ summary: '改后', negative: true }] })
})

test('deprecated properties keep their values but offer no editing', async () => {
  const { wrapper } = await mountPerson(
    { publicValues: { [STAIN]: { summary: '旧记录' }, 'https://schema.org/telephone': '旧号码' } }, ['ADMIN'],
    properties.map((item) => ({ ...item, deprecated: item.name !== 'name' }))
  )
  const stains = wrapper.find('#dossier-stains')
  expect(stains.text()).toContain('旧记录')
  expect(buttonIn(stains, '新增')).toBeUndefined()
  expect(stains.find('.record-actions').exists()).toBe(false)
  expect(wrapper.find('#dossier-codes').text()).toContain('旧号码')
  expect(buttonIn(wrapper.find('#dossier-codes'), '编辑')).toBeUndefined()
  expect(buttonIn(wrapper.find('.dossier-side'), '编辑身份信息')).toBeUndefined()
  expect(buttonIn(wrapper.find('#dossier-basic'), '编辑')).toBeDefined()
})

test('attachment sections offer upload instead of add', async () => {
  const { wrapper } = await mountPerson({}, ['ADMIN'], [...properties, {
    ...base, iri: `${A}researchReport`, name: 'researchReport', label: '调研报告', valueType: 'record',
    recordFields: [{ name: 'fileUrl', label: '附件', valueType: 'file', required: false, order: 1 }]
  }])
  const reports = wrapper.find('#dossier-reports')
  expect(buttonIn(reports, '新增')).toBeUndefined()
  await buttonIn(reports, '上传')?.trigger('click')
  expect(wrapper.find('.dossier-editor input[type="file"]').exists()).toBe(true)
})

test('reloading clears the previous analysis error', async () => {
  let finish: (response: Response) => void = () => undefined
  let analysisCalls = 0
  const { wrapper } = await mountPerson(
    { publicValues: { [STAIN]: { summary: '记录一' } } }, ['ADMIN'], properties, (url) => {
      if (!url.includes('/api/person-analysis')) return undefined
      analysisCalls += 1
      return analysisCalls === 1 ? failed('analysis failed') : new Promise<Response>((resolve) => { finish = resolve })
    }
  )
  expect(wrapper.find('#dossier-relations').text()).toContain('analysis failed')
  wrapper.findComponent(RecordList).vm.$emit('remove', { summary: '记录一' })
  await flushPromises()
  expect(analysisCalls).toBe(2)
  expect(wrapper.text()).not.toContain('analysis failed')
  finish(new Response(JSON.stringify({ code: 0, data: analysisWith({ occurredAt: '2026-12-01T10:00:00Z' }) })))
  await flushPromises()
  expect(wrapper.find('#dossier-relations').text()).toContain('同事')
})

// 第一次 PUT 挂起，由测试决定何时返回
async function mountWithPendingPut() {
  let finish: (response?: Response) => void = () => undefined
  const response = new Promise<Response | undefined>((resolve) => { finish = resolve })
  let putCalls = 0
  const mounted = await mountPerson(
    { publicValues: { [STAIN]: [{ summary: '记录一' }, { summary: '记录二' }] } }, ['ADMIN'], properties,
    (url) => {
      if (!isArchiveWrite(url)) return undefined
      putCalls += 1
      return putCalls === 1 ? response : undefined
    }
  )
  // 侧栏编辑、区块编辑和新增（含关系和通联）、记录的编辑和删除、两个头像上传
  const entriesDisabled = () => [
    buttonIn(mounted.wrapper.find('.dossier-side'), '编辑身份信息')!,
    ...mounted.wrapper.findAll('.dossier-section-actions button, .record-actions button, .avatar-upload input')
  ].map((item) => item.attributes('disabled') !== undefined)
  return { ...mounted, entriesDisabled, finish: (value?: Response) => finish(value) }
}

test('saving blocks every other write and keeps the editor', async () => {
  const { wrapper, fetchMock, entriesDisabled, finish } = await mountWithPendingPut()
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '新增')?.trigger('click')
  await wrapper.find('.dossier-editor [data-field="summary"]').setValue('新记录')
  expect(entriesDisabled()).toHaveLength(12)
  expect(entriesDisabled()).not.toContain(true)

  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  expect(entriesDisabled()).not.toContain(false)
  await buttonIn(wrapper.find('.dossier-side'), '编辑身份信息')?.trigger('click')
  wrapper.findComponent(RecordList).vm.$emit('remove', { summary: '记录一' })
  await flushPromises()
  expect(puts(fetchMock)).toHaveLength(1)

  finish(failed('保存被拒绝'))
  await flushPromises()
  expect(wrapper.find('.dossier-editor').text()).toContain('保存被拒绝')
  expect((wrapper.find('.dossier-editor [data-field="summary"]').element as HTMLTextAreaElement).value).toBe('新记录')
  expect(entriesDisabled()).not.toContain(true)
})

test('entries are available again after a successful save and reload', async () => {
  const { wrapper, fetchMock, entriesDisabled, finish } = await mountWithPendingPut()
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '新增')?.trigger('click')
  await wrapper.find('.dossier-editor [data-field="summary"]').setValue('新记录')
  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  expect(entriesDisabled()).not.toContain(false)

  finish()
  await flushPromises()
  expect(archiveLoads(fetchMock)).toBe(3)
  expect(wrapper.find('.dossier-editor').exists()).toBe(false)
  expect(entriesDisabled()).toHaveLength(12)
  expect(entriesDisabled()).not.toContain(true)
})

test('entries are available again when the editor is unmounted while saving', async () => {
  const { wrapper, fetchMock, entriesDisabled } = await mountWithPendingPut()
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '新增')?.trigger('click')
  await wrapper.find('.dossier-editor [data-field="summary"]').setValue('新记录')
  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  expect(entriesDisabled()).not.toContain(false)

  // 连续两次重新加载：第一次失败会卸载整个页面内容，第二次成功后重新显示
  const tags = wrapper.findComponent(TagPanel)
  fetchMock.mockImplementationOnce(async () => failed('加载被拒绝'))
  tags.vm.$emit('changed')
  tags.vm.$emit('changed')
  await flushPromises()
  expect(entriesDisabled()).toHaveLength(12)
  expect(entriesDisabled()).not.toContain(true)
})

test('adding a relation closes the editor and requests the analysis again', async () => {
  const peer = 'https://archive.local/id/person/2'
  let added = false
  const { wrapper, fetchMock } = await mountPerson({}, ['ADMIN'], properties, (url, init) => {
    if (init?.method === 'POST' && url.endsWith('/relations')) {
      added = true
      return { iri: 'relation-1' }
    }
    if (url.includes('/api/search')) return { items: [{ iri: peer, displayName: '乙' }], total: 1, page: 1, size: 20 }
    return added && url.includes('/api/person-analysis') ? analysisWith({}) : undefined
  })
  const analysisLoads = () => fetchMock.mock.calls.filter(([url]) => String(url).includes('/api/person-analysis')).length
  const relations = wrapper.find('#dossier-relations')
  expect(analysisLoads()).toBe(1)
  await buttonIn(relations, '新增')?.trigger('click')
  await flushPromises()
  wrapper.find('.dossier-editor [data-item="peer"]').findComponent(Select).vm.$emit('update:value', peer)
  await wrapper.find('.dossier-editor [data-test="save"]').trigger('click')
  await flushPromises()
  const post = fetchMock.mock.calls.find(([url]) => String(url).endsWith('/relations'))
  expect(post?.[1]?.method).toBe('POST')
  expect(String(post?.[0])).toContain(`/api/archives/${encodeURIComponent(PERSON)}/relations`)
  expect(requestJsonArg(post?.[1])).toEqual({ peerIri: peer, type: 'colleague', layer: 'public' })
  expect(analysisLoads()).toBe(2)
  expect(wrapper.find('.dossier-editor').exists()).toBe(false)
  expect(relations.text()).toContain('同事')
})

test('communications are added from their own section', async () => {
  const { wrapper } = await mountPerson({}, MEMBER)
  const communications = wrapper.find('#dossier-communications')
  await buttonIn(communications, '新增')?.trigger('click')
  expect(wrapper.find('.dossier-editor').text()).toContain('新增通联')
  expect(wrapper.find('.dossier-editor input[value="public"]').attributes('disabled')).toBeDefined()
  await wrapper.find('[data-test="cancel"]')?.trigger('click')
  expect(wrapper.find('.dossier-editor').exists()).toBe(false)
})

test('communication directions follow the channel wording', async () => {
  const occurredAt = '2026-12-01T10:00:00Z'
  const text = async (item: Record<string, unknown>) => {
    const { wrapper } = await mountPerson({}, ['ADMIN'], properties, (url) =>
      url.includes('/api/person-analysis') ? analysisWith({ occurredAt, ...item }) : undefined)
    return wrapper.find('#dossier-communications').text()
  }
  expect(await text({ channel: 'call' })).toContain('呼出')
  expect(await text({ channel: 'sms' })).toContain('发出')
  expect(await text({ channel: 'email', direction: 'inbound' })).toContain('收到')
})

test('an open editor cannot save while a record is being deleted', async () => {
  const { wrapper, fetchMock, entriesDisabled, finish } = await mountWithPendingPut()
  const stains = wrapper.find('#dossier-stains')
  await buttonIn(stains, '新增')?.trigger('click')
  await wrapper.find('.dossier-editor [data-field="summary"]').setValue('新记录')
  wrapper.findComponent(RecordList).vm.$emit('remove', { summary: '记录一' })
  await flushPromises()
  expect(entriesDisabled()).not.toContain(false)
  expect(wrapper.find('.dossier-editor [data-test="save"]').attributes('disabled')).toBeDefined()
  await wrapper.find('.dossier-editor form').trigger('submit')
  await flushPromises()
  expect(puts(fetchMock)).toHaveLength(1)

  finish()
  await flushPromises()
  expect(wrapper.find('.dossier-editor [data-test="save"]').attributes('disabled')).toBeUndefined()
  expect((wrapper.find('.dossier-editor [data-field="summary"]').element as HTMLTextAreaElement).value).toBe('新记录')
})

test('field editor cannot save while a record is being deleted', async () => {
  const { wrapper, finish } = await mountWithPendingPut()
  await buttonIn(wrapper.find('#dossier-codes'), '编辑')?.trigger('click')
  wrapper.findComponent(RecordList).vm.$emit('remove', { summary: '记录一' })
  await flushPromises()
  expect(wrapper.find('[data-test="save"]').attributes('disabled')).toBeDefined()
  finish()
  await flushPromises()
  expect(wrapper.find('[data-test="save"]').attributes('disabled')).toBeUndefined()
})

test('hiding empty panels keeps the section being edited', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  const shown = () => wrapper.findAll('.dossier-section').map((item) => item.attributes('id'))
  await buttonIn(wrapper.find('#dossier-stains'), '新增')?.trigger('click')
  await wrapper.find('[data-field="summary"]').setValue('新记录')
  await wrapper.find('.dossier-nav .ant-switch').trigger('click')
  expect(shown()).toEqual(['dossier-basic', 'dossier-stains'])
  expect((wrapper.find('[data-field="summary"]').element as HTMLTextAreaElement).value).toBe('新记录')
  await wrapper.find('[data-test="cancel"]')?.trigger('click')
  expect(shown()).toEqual(['dossier-basic'])
})

test('person dossier hides empty side facts and empty tags', async () => {
  const { wrapper } = await mountPerson({ publicValues: { 'https://schema.org/name': '甲' } })
  expect(wrapper.find('.person-dossier').exists()).toBe(true)
  expect(wrapper.find('.dossier-facts').text()).not.toContain('证件号码')
  expect(wrapper.find('.dossier-facts').text()).not.toContain('-')
  expect(wrapper.find('.dossier-side').text()).not.toContain('当前没有可见标签')
  expect(wrapper.text()).toContain('管理标签')
  expect(wrapper.findAll('.dossier-section')).toHaveLength(18)
})

test('back to list sits in the page toolbar', async () => {
  const { wrapper } = await mountPerson({})
  expect(wrapper.find('.dossier-side').text()).not.toContain('返回列表')
  await wrapper.find('.dossier-toolbar [data-test="back-to-list"]').trigger('click')
  await flushPromises()
  expect(wrapper.vm.$router.currentRoute.value.path).toBe('/persons')
})
