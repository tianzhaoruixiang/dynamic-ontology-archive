import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import PeerEditor from './PeerEditor.vue'

const people = [{ iri: 'p1', displayName: '自己' }, { iri: 'p2', displayName: '乙' }]

type Person = { iri: string; displayName: string; publicValues?: Record<string, unknown> }

function found(items: Person[], total = items.length) {
  return new Response(JSON.stringify({ code: 0, data: { items, total, page: 1, size: 20 } }), { status: 200 })
}

function failed(message: string) {
  return new Response(JSON.stringify({ code: 500, data: null, message }), { status: 500 })
}

function stub(reply: (url: string, init?: RequestInit) => Response | Promise<Response> | undefined = () => undefined) {
  const posts: { url: string; body: Record<string, unknown> }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    if (init?.method === 'POST') posts.push({ url: String(input), body: JSON.parse(String(init.body)) })
    return (await reply(String(input), init)) ?? found(people)
  }))
  return posts
}

function pending() {
  let finish: (response: Response) => void = () => undefined
  const response = new Promise<Response>((resolve) => { finish = resolve })
  return { response, finish: (value: Response) => finish(value) }
}

function options(wrapper: VueWrapper, field: string) {
  return wrapper.findAll(`[data-field="${field}"] option`).map((item) => item.text())
}

async function searchFor(wrapper: VueWrapper, keyword: string) {
  await wrapper.find('[data-field="keyword"]').setValue(keyword)
  await wrapper.find('[data-field="keyword"]').trigger('keydown', { key: 'Enter' })
}

test('relation editor excludes self and posts direction only for superior', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  expect(options(wrapper, 'peer')).toEqual(['请选择', '乙'])
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('请选择对端人物')

  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-field="type"]').setValue('superior')
  await wrapper.find('[data-field="relation-direction"]').setValue('subordinate')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[0].url).toContain('/relations')
  expect(posts[0].body).toEqual({ peerIri: 'p2', type: 'superior', direction: 'subordinate', layer: 'public' })
  expect(wrapper.emitted('saved')).toHaveLength(1)

  await wrapper.find('[data-field="type"]').setValue('family')
  expect(wrapper.find('[data-field="relation-direction"]').exists()).toBe(false)
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[1].body).toEqual({ peerIri: 'p2', type: 'family', layer: 'public' })
})

test('communication editor requires time and posts ISO time', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'communications', canWritePublic: false } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('请填写发生时间')
  await wrapper.find('[data-field="occurredAt"]').setValue('2026-12-01T08:00')
  await wrapper.find('[data-field="amount"]').setValue('60')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[0].url).toContain('/communications')
  expect(posts[0].body).toEqual({
    peerIri: 'p2', channel: 'call', direction: 'outbound', durationSeconds: 60, layer: 'private',
    occurredAt: new Date('2026-12-01T08:00').toISOString()
  })
})

test('messages use their own direction wording and are measured by size', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'communications', canWritePublic: true } })
  await flushPromises()
  expect(options(wrapper, 'direction')).toEqual(['呼出', '呼入', '未知'])
  await wrapper.find('[data-field="channel"]').setValue('sms')
  expect(options(wrapper, 'direction')).toEqual(['发出', '收到', '未知'])
  await wrapper.find('[data-field="direction"]').setValue('inbound')
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-field="occurredAt"]').setValue('2026-12-01T08:00')
  await wrapper.find('[data-field="amount"]').setValue('12')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(posts[0].body).toEqual({
    peerIri: 'p2', channel: 'sms', direction: 'inbound', size: 12, layer: 'public',
    occurredAt: new Date('2026-12-01T08:00').toISOString()
  })
})

test('only the latest search is used when responses arrive out of order', async () => {
  const early = pending()
  const failing = pending()
  const latest = pending()
  stub((url) => {
    const keyword = new URL(url, 'http://localhost').searchParams.get('q')
    return keyword === '早' ? early.response : keyword === '错' ? failing.response : keyword === '晚' ? latest.response : undefined
  })
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  await searchFor(wrapper, '早')
  await searchFor(wrapper, '错')
  await searchFor(wrapper, '晚')
  latest.finish(found([{ iri: 'p4', displayName: '晚到' }]))
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p4')
  early.finish(found([{ iri: 'p3', displayName: '早到' }]))
  failing.finish(failed('查找失败'))
  await flushPromises()
  expect(options(wrapper, 'peer')).toEqual(['请选择', '晚到'])
  expect((wrapper.find('[data-field="peer"]').element as HTMLSelectElement).value).toBe('p4')
  expect(wrapper.text()).not.toContain('查找失败')
})

test('a search without matches says so and clears the selected person', async () => {
  const posts = stub((url) => (url.includes('q=') ? found([people[0]]) : undefined))
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  expect(wrapper.text()).not.toContain('没有找到人物')
  await flushPromises()
  expect(wrapper.text()).not.toContain('没有找到人物')
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await searchFor(wrapper, '自己')
  await flushPromises()
  expect(wrapper.text()).toContain('没有找到人物')
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('请选择对端人物')
  expect(posts).toEqual([])
  await searchFor(wrapper, '')
  await flushPromises()
  expect(wrapper.text()).not.toContain('没有找到人物')
})

test('people are told apart by birth date and job title, then by address', async () => {
  const person = (id: string, displayName: string, birthDate?: unknown, jobTitle?: unknown): Person => ({
    iri: `https://archive.local/id/person/${id}`, displayName,
    publicValues: { 'https://schema.org/birthDate': birthDate, 'https://schema.org/jobTitle': jobTitle }
  })
  stub(() => found([
    person('00000000-1', '张伟', '1990-01-01', ['工程师', '讲师']),
    person('00000000-2', '张伟', ['1985-05-05']),
    person('00000000-3', '李娜', '', '教师'),
    person('aaaaaaaa-4', '张伟', '1970-07-07', '司机'),
    person('bbbbbbbb-5', '张伟', ['1970-07-07'], ['司机']),
    person('cccccccc-6', '王芳'),
    person('dddddddd-7', '王芳', [], null),
    person('00000000-8', '乙')
  ]))
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  expect(options(wrapper, 'peer')).toEqual([
    '请选择',
    '张伟（1990-01-01，工程师、讲师）',
    '张伟（1985-05-05）',
    '李娜（教师）',
    '张伟（1970-07-07，司机） · aaaaaaaa',
    '张伟（1970-07-07，司机） · bbbbbbbb',
    '王芳 · cccccccc',
    '王芳 · dddddddd',
    '乙'
  ])
})

test('duration and size must be whole numbers that are not negative', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'communications', canWritePublic: true } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-field="occurredAt"]').setValue('2026-12-01T08:00')
  const amount = wrapper.find('[data-field="amount"]')
  const save = async () => {
    await wrapper.find('[data-test="save"]').trigger('click')
    await flushPromises()
  }
  for (const value of ['-1', '1.5']) {
    await amount.setValue(value)
    await save()
    expect(wrapper.find('.record-error').text()).toBe('时长须为非负整数')
  }
  await wrapper.find('[data-field="channel"]').setValue('email')
  await save()
  expect(wrapper.find('.record-error').text()).toBe('篇幅须为非负整数')

  // 内容无效时浏览器给出空字符串，只能从 validity 看出来
  await amount.setValue('')
  Object.defineProperty(amount.element, 'validity', { value: { badInput: true }, configurable: true })
  await save()
  expect(wrapper.find('.record-error').text()).toBe('篇幅须为非负整数')
  expect(posts).toEqual([])

  Object.defineProperty(amount.element, 'validity', { value: { badInput: false }, configurable: true })
  await save()
  await amount.setValue('0')
  await save()
  expect(posts.map((item) => item.body.size)).toEqual([undefined, 0])
})

test('confirming an input method candidate with enter does not search', async () => {
  stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  const keyword = wrapper.find('[data-field="keyword"]')
  expect(fetch).toHaveBeenCalledTimes(1)
  await keyword.trigger('keydown', { key: 'Enter', isComposing: true })
  await keyword.trigger('keydown', { key: 'Enter', keyCode: 229 })
  expect(fetch).toHaveBeenCalledTimes(1)
  await keyword.trigger('keydown', { key: 'Enter' })
  expect(fetch).toHaveBeenCalledTimes(2)
})

test.each([
  ['result', () => found([{ iri: 'p3', displayName: '丙' }], 30)],
  ['failure', () => failed('查找失败')]
])('a search %s arriving after saving started leaves the form alone', async (_name, reply) => {
  const late = pending()
  const save = pending()
  stub((url, init) => (init?.method === 'POST' ? save.response : url.includes('q=') ? late.response : undefined))
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await searchFor(wrapper, '丙')
  await wrapper.find('[data-test="save"]').trigger('click')
  save.finish(failed('保存被拒绝'))
  await flushPromises()
  late.finish(reply())
  await flushPromises()
  expect(options(wrapper, 'peer')).toEqual(['请选择', '乙'])
  expect((wrapper.find('[data-field="peer"]').element as HTMLSelectElement).value).toBe('p2')
  expect(wrapper.find('.record-error').text()).toBe('保存被拒绝')
  expect(wrapper.text()).not.toContain('结果较多')
})

test('says so when there are more matches than shown', async () => {
  const hint = '结果较多，请输入更完整的姓名'
  stub((url) => (url.includes('q=') ? found(people) : found(people, 3)))
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true } })
  await flushPromises()
  expect(wrapper.text()).toContain(hint)
  // 当前人物不列出，但不能因此误报结果较多
  await searchFor(wrapper, '乙')
  await flushPromises()
  expect(options(wrapper, 'peer')).toEqual(['请选择', '乙'])
  expect(wrapper.text()).not.toContain(hint)
})

test.each(['relations', 'communications'] as const)('%s editor is locked and reports busy while saving', async (kind) => {
  const save = pending()
  stub((_url, init) => (init?.method === 'POST' ? save.response : undefined))
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind, canWritePublic: true } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  if (kind === 'relations') await wrapper.find('[data-field="type"]').setValue('superior')
  else await wrapper.find('[data-field="occurredAt"]').setValue('2026-12-01T08:00')
  const controls = () => [
    ...wrapper.findAll('input, select'),
    ...wrapper.findAll('button').filter((item) => item.attributes('data-test') !== 'save')
  ].map((item) => item.attributes('disabled') !== undefined)
  expect(controls()).toHaveLength(kind === 'relations' ? 7 : 9)
  expect(controls()).not.toContain(true)
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(controls()).not.toContain(false)
  expect(wrapper.emitted('busy')).toEqual([[true]])

  save.finish(failed('保存被拒绝'))
  await flushPromises()
  expect(controls()).not.toContain(true)
  expect(wrapper.emitted('busy')).toEqual([[true], [false]])
  expect(wrapper.text()).toContain('保存被拒绝')
  expect((wrapper.find('[data-field="peer"]').element as HTMLSelectElement).value).toBe('p2')
  expect(wrapper.emitted('saved')).toBeUndefined()
})

test('nothing is saved while the page is writing something else', async () => {
  const posts = stub()
  const wrapper = mount(PeerEditor, { props: { iri: 'p1', kind: 'relations', canWritePublic: true, disabled: true } })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  expect(wrapper.find('[data-test="save"]').attributes('disabled')).toBeDefined()
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(posts).toEqual([])
})

test('unmounting while saving ends the busy state', async () => {
  stub((_url, init) => (init?.method === 'POST' ? pending().response : undefined))
  // 卸载后 wrapper.emitted() 会被清空，所以用回调记录
  const busy: boolean[] = []
  const wrapper = mount(PeerEditor, {
    props: { iri: 'p1', kind: 'relations', canWritePublic: true, onBusy: (value: boolean) => busy.push(value) }
  })
  await flushPromises()
  await wrapper.find('[data-field="peer"]').setValue('p2')
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(busy).toEqual([true])
  wrapper.unmount()
  expect(busy).toEqual([true, false])
})
