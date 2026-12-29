import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { DatePicker } from 'ant-design-vue'
import type { UiProperty } from '../../api/archive'
import { base64Of, parseRequest, settleFileRead } from '../../test-helpers'
import SchemaForm from '../SchemaForm.vue'
import FieldEditor from './FieldEditor.vue'
import RecordEditor from './RecordEditor.vue'

enableAutoUnmount(afterEach)

const base = {
  multiValued: true, required: false, deprecated: false, group: '', order: 1,
  showInDetail: true, showInList: false, searchable: false
}
const interest: UiProperty = {
  ...base, iri: 'interest', name: 'interest', label: '兴趣爱好', valueType: 'record',
  recordFields: [
    { name: 'name', label: '名称', valueType: 'string', required: true, order: 1 },
    { name: 'description', label: '说明', valueType: 'string', required: false, order: 2 }
  ]
}
const report: UiProperty = {
  ...base, iri: 'report', name: 'report', label: '调研报告', valueType: 'record',
  recordFields: [
    { name: 'title', label: '标题', valueType: 'string', required: true, order: 1 },
    { name: 'occurredAt', label: '时间', valueType: 'datetime', required: false, order: 2 },
    { name: 'fileUrl', label: '附件', valueType: 'file', required: false, order: 3 }
  ]
}
const properties: UiProperty[] = [
  { ...base, iri: 'phone', name: 'phone', label: '手机号', valueType: 'string' },
  { ...base, iri: 'remark', name: 'remark', label: '备注', valueType: 'string' }
]
const archive = { iri: 'p1', type: 'Person', publicValues: { phone: '1' }, privateValues: {} }

function isArchiveWrite(url: string): boolean {
  return /\/api\/archives\/[^/]+\/(update|private)$/.test(url)
}

function isAttachmentUpload(url: string): boolean {
  return /\/api\/archives\/[^/]+\/attachments$/.test(url)
}

function stubWrites(
  data: unknown = archive,
  reply: (init?: RequestInit, url?: string) => Response | Promise<Response> | undefined = () => undefined
) {
  const writes: { url: string; method?: string; body: unknown }[] = []
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo, init?: RequestInit) => {
    const url = String(input)
    if (init?.method === 'POST' && isArchiveWrite(url)) {
      writes.push({ url, method: init.method, body: parseRequest(init).jsonArg })
    }
    return (await reply(init, url)) ?? new Response(JSON.stringify({ code: 0, data }), { status: 200 })
  }))
  return writes
}

function failed(message: string) {
  return new Response(JSON.stringify({ code: 500, data: null, message }), { status: 500 })
}

test('record editor requires mandatory fields and writes the chosen layer', async () => {
  const writes = stubWrites()
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: true } })
  await wrapper.find('[data-test="save"]').trigger('click')
  expect(wrapper.text()).toContain('名称不能为空')
  expect(writes).toHaveLength(0)

  await wrapper.find('input[type="radio"][value="private"]').setValue(true)
  expect(wrapper.text()).toContain('只显示私有记录')
  await wrapper.find('[data-field="name"]').setValue('围棋')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].method).toBe('POST')
  expect(writes[0].url).toMatch(/\/api\/archives\/p1\/private$/)
  expect(writes[0].body).toEqual({ interest: [{ name: '围棋' }] })
  expect(wrapper.emitted('saved')).toHaveLength(1)
})

test('users without public permission can only write private', () => {
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: false } })
  expect(wrapper.find('input[value="public"]').attributes('disabled')).toBeDefined()
  expect((wrapper.find('input[value="private"]').element as HTMLInputElement).checked).toBe(true)
})

test('record editor warns about hidden public records only when private ones exist', () => {
  const text = (hasPrivate: boolean) =>
    mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: true, hasPrivate } }).text()
  expect(text(true)).toContain('已有私有记录，页面仍只显示私有记录。')
  expect(text(false)).not.toContain('私有记录')
})

test('editing a record keeps its layer and replaces only that record', async () => {
  const records = [{ name: '围棋' }, { name: '书法' }]
  const writes = stubWrites({ ...archive, privateValues: { interest: records } })
  const wrapper = mount(RecordEditor, {
    props: { iri: 'p1', property: interest, canWritePublic: true, record: records[0], recordLayer: 'private' }
  })
  expect(wrapper.findAll('input[type="radio"]').every((item) => item.attributes('disabled') !== undefined)).toBe(true)
  await wrapper.find('[data-field="name"]').setValue('象棋')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].url).toContain('/private')
  expect(writes[0].body).toEqual({ interest: [{ name: '象棋' }, { name: '书法' }] })
})

test('failed record save keeps the editor and the entered values', async () => {
  stubWrites(archive, (_init, url) => (url && isArchiveWrite(url) ? failed('保存被拒绝') : undefined))
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: true } })
  await wrapper.find('[data-field="name"]').setValue('围棋')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('保存被拒绝')
  expect((wrapper.find('[data-field="name"]').element as HTMLInputElement).value).toBe('围棋')
  expect(wrapper.emitted('saved')).toBeUndefined()
  expect(wrapper.emitted('close')).toBeUndefined()
})

test('uploaded attachment address is written into the record', async () => {
  let uploadBody: Record<string, unknown> | undefined
  const writes = stubWrites(archive, (init, url) => {
    if (url && isAttachmentUpload(url)) {
      uploadBody = parseRequest(init).jsonArg
      return new Response(JSON.stringify({ code: 0, data: { url: '/api/files/1' } }))
    }
    return undefined
  })
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: report, canWritePublic: true } })
  const input = wrapper.find('[data-item="fileUrl"] input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'a.pdf', { type: 'application/pdf' })] })
  await input.trigger('change')
  await settleFileRead()
  await flushPromises()
  expect(uploadBody).toEqual({
    fileName: 'a.pdf',
    contentType: 'application/pdf',
    contentBase64: base64Of('x')
  })
  expect(wrapper.text()).toContain('附件已上传')
  await wrapper.find('[data-field="title"]').setValue('报告')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].url).toMatch(/\/api\/archives\/p1\/update$/)
  expect(writes[0].body).toEqual({ report: [{ title: '报告', fileUrl: '/api/files/1' }] })
})

test('times left untouched are written back as they were', async () => {
  const records = [{ title: '甲', occurredAt: '2026-12-01' }, { title: '乙', occurredAt: '约T时' }]
  const writes = stubWrites({ ...archive, publicValues: { report: records } })
  for (const record of records) {
    const wrapper = mount(RecordEditor, {
      props: { iri: 'p1', property: report, canWritePublic: true, record, recordLayer: 'public' }
    })
    await wrapper.find('[data-field="title"]').setValue('新标题')
    await wrapper.find('[data-test="save"]').trigger('click')
    await flushPromises()
  }
  expect(writes.map((item) => item.body)).toEqual([
    { report: [{ title: '新标题', occurredAt: '2026-12-01' }, records[1]] },
    { report: [records[0], { title: '新标题', occurredAt: '约T时' }] }
  ])
})

test('changed times are written as ISO time', async () => {
  const writes = stubWrites()
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: report, canWritePublic: true } })
  await wrapper.find('[data-field="title"]').setValue('报告')
  wrapper.findComponent(DatePicker).vm.$emit('update:value', '2026-12-01T08:00')
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].body).toEqual({
    report: [{ title: '报告', occurredAt: new Date('2026-12-01T08:00').toISOString() }]
  })
})

test('field editor submits only changed properties', async () => {
  const writes = stubWrites()
  const wrapper = mount(FieldEditor, { props: { title: '编辑', properties, archive, options: {}, canWritePublic: true } })
  wrapper.findComponent(SchemaForm).vm.$emit('update:values', { phone: ['1'], remark: ['新备注'] })
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].body).toEqual({ remark: ['新备注'] })
})

test('field editor does not offer deprecated properties', () => {
  const wrapper = mount(FieldEditor, {
    props: {
      title: '编辑', properties: [properties[0], { ...properties[1], deprecated: true }],
      archive: { ...archive, publicValues: { phone: '1', remark: '旧备注' } }, options: {}, canWritePublic: true
    }
  })
  expect(wrapper.text()).toContain('手机号')
  expect(wrapper.text()).not.toContain('备注')
})

test('field editor keeps entered values when saving fails or the archive is reloaded', async () => {
  const writes = stubWrites(archive, () => failed('保存被拒绝'))
  const wrapper = mount(FieldEditor, { props: { title: '编辑', properties, archive, options: {}, canWritePublic: true } })
  const form = wrapper.findComponent(SchemaForm)
  form.vm.model.remark = ['新备注']
  await flushPromises()
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('保存被拒绝')
  expect(wrapper.emitted('saved')).toBeUndefined()

  await wrapper.setProps({ archive: { ...archive, publicValues: { phone: '1' } } })
  expect(form.vm.model.remark).toEqual(['新备注'])
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[1].body).toEqual({ remark: ['新备注'] })
})

test('switching the layer loads and writes the values of that layer', async () => {
  const writes = stubWrites()
  const wrapper = mount(FieldEditor, {
    props: {
      title: '编辑', properties, archive: { ...archive, privateValues: { phone: '2' } }, options: {}, canWritePublic: true
    }
  })
  expect(wrapper.text()).toContain('仍优先显示私有值')
  await wrapper.find('input[type="radio"][value="private"]').setValue(true)
  const form = wrapper.findComponent(SchemaForm)
  expect(form.props('values')).toEqual({ phone: ['2'], remark: [] })
  form.vm.$emit('update:values', { phone: ['3'], remark: [] })
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes[0].url).toContain('/private')
  expect(writes[0].body).toEqual({ phone: ['3'] })
})

test('values typed in one layer are not written to the other', async () => {
  const writes = stubWrites()
  const wrapper = mount(FieldEditor, {
    props: {
      title: '编辑', properties, archive: { ...archive, privateValues: { phone: '2' } }, options: {}, canWritePublic: true
    }
  })
  wrapper.findComponent(SchemaForm).vm.model.phone = ['公开新号码']
  await flushPromises()
  await wrapper.find('input[type="radio"][value="private"]').setValue(true)
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes).toEqual([])

  wrapper.findComponent(SchemaForm).vm.model.remark = ['私有备注']
  await flushPromises()
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes).toHaveLength(1)
  expect(writes[0].url).toContain('/private')
  expect(writes[0].body).toEqual({ remark: ['私有备注'] })
})

function pending() {
  let finish: (response: Response) => void = () => undefined
  const response = new Promise<Response>((resolve) => { finish = resolve })
  return { response, finish: (value: Response) => finish(value) }
}

test('record editor is locked and reports busy while saving', async () => {
  const save = pending()
  stubWrites(archive, (_init, url) => (url && isArchiveWrite(url) ? save.response : undefined))
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: interest, canWritePublic: true } })
  const controls = () => [
    ...wrapper.findAll('input, textarea'),
    wrapper.find('[data-test="cancel"]')
  ].map((item) => item.attributes('disabled') !== undefined)
  await wrapper.find('[data-field="name"]').setValue('围棋')
  expect(controls()).toEqual([false, false, false, false, false])
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(controls()).toEqual([true, true, true, true, true])
  expect(wrapper.emitted('busy')).toEqual([[true]])
  save.finish(failed('保存被拒绝'))
  await flushPromises()
  expect(controls()).toEqual([false, false, false, false, false])
  expect(wrapper.emitted('busy')).toEqual([[true], [false]])
})

test('field editor is locked and reports busy while saving', async () => {
  const save = pending()
  stubWrites(archive, () => save.response)
  const wrapper = mount(FieldEditor, { props: { title: '编辑', properties, archive, options: {}, canWritePublic: true } })
  const locked = () => ({
    layers: wrapper.findAll('input[type="radio"]').map((item) => item.attributes('disabled') !== undefined),
    fields: wrapper.findAll('.ant-select').map((item) => item.classes('ant-select-disabled')),
    cancel: wrapper.find('[data-test="cancel"]').attributes('disabled') !== undefined
  })
  wrapper.findComponent(SchemaForm).vm.model.remark = ['新备注']
  await flushPromises()
  expect(locked()).toEqual({ layers: [false, false], fields: [false, false], cancel: false })
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(locked()).toEqual({ layers: [true, true], fields: [true, true], cancel: true })
  expect(wrapper.emitted('busy')).toEqual([[true]])
  save.finish(failed('保存被拒绝'))
  await flushPromises()
  expect(locked()).toEqual({ layers: [false, false], fields: [false, false], cancel: false })
  expect(wrapper.emitted('busy')).toEqual([[true], [false]])
})

test('unmounting either editor while saving ends the busy state', async () => {
  stubWrites(archive, (_init, url) => (url && isArchiveWrite(url) ? pending().response : undefined))
  // 卸载后 wrapper.emitted() 会被清空，所以用回调记录
  const recordBusy: boolean[] = []
  const fieldsBusy: boolean[] = []
  const record = mount(RecordEditor, {
    props: { iri: 'p1', property: interest, canWritePublic: true, onBusy: (value: boolean) => recordBusy.push(value) }
  })
  await record.find('[data-field="name"]').setValue('围棋')
  const fields = mount(FieldEditor, {
    props: {
      title: '编辑', properties, archive, options: {}, canWritePublic: true,
      onBusy: (value: boolean) => fieldsBusy.push(value)
    }
  })
  fields.findComponent(SchemaForm).vm.$emit('update:values', { phone: ['1'], remark: ['新备注'] })
  await record.find('[data-test="save"]').trigger('click')
  await fields.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect([recordBusy, fieldsBusy]).toEqual([[true], [true]])
  record.unmount()
  fields.unmount()
  expect([recordBusy, fieldsBusy]).toEqual([[true, false], [true, false]])
})

test('uploading an attachment also reports busy', async () => {
  const uploading = pending()
  stubWrites(archive, (_init, url) => (url && isAttachmentUpload(url) ? uploading.response : undefined))
  const wrapper = mount(RecordEditor, { props: { iri: 'p1', property: report, canWritePublic: true } })
  const input = wrapper.find('[data-item="fileUrl"] input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'a.pdf', { type: 'application/pdf' })] })
  await input.trigger('change')
  expect(wrapper.emitted('busy')).toEqual([[true]])
  await settleFileRead()
  uploading.finish(failed('上传失败'))
  await flushPromises()
  expect(wrapper.emitted('busy')).toEqual([[true], [false]])
  expect(wrapper.text()).toContain('上传失败')
})

test('an existing attachment can be removed and takes effect on save', async () => {
  const record = { title: '报告', fileUrl: '/api/files/1' }
  const writes = stubWrites({ ...archive, publicValues: { report: record } })
  const wrapper = mount(RecordEditor, {
    props: { iri: 'p1', property: report, canWritePublic: true, record, recordLayer: 'public' }
  })
  expect(wrapper.text()).toContain('附件已上传')
  await wrapper.find('[data-test="remove-attachment"]').trigger('click')
  expect(wrapper.text()).not.toContain('附件已上传')
  expect(wrapper.find('[data-test="remove-attachment"]').exists()).toBe(false)
  expect(writes).toEqual([])
  await wrapper.find('[data-test="save"]').trigger('click')
  await flushPromises()
  expect(writes.map((item) => item.body)).toEqual([{ report: [{ title: '报告' }] }])
})
