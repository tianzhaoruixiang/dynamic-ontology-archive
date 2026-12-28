import { mount } from '@vue/test-utils'
import SchemaForm from './SchemaForm.vue'

const briefSchema = {
  type: 'Person',
  version: '1',
  properties: [
    { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
    { iri: 'https://archive.local/ontology/archive#riskLevel', name: 'riskLevel', label: '风险等级', valueType: 'string', multiValued: false, required: false, deprecated: false, group: '扩展', order: 2, showInDetail: true, showInList: false, searchable: true }
  ]
}

test('renders labels from schema instead of hard-coded fields', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: briefSchema,
      values: {
        'https://schema.org/name': '赵六',
        'https://archive.local/ontology/archive#riskLevel': '高'
      },
      readonly: true
    }
  })
  expect(wrapper.text()).toContain('显示名')
  expect(wrapper.text()).toContain('风险等级')
  expect(wrapper.text()).toContain('赵六')
  expect(wrapper.text()).toContain('高')
})

test('hides properties with showInDetail false', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: {
        type: 'Person',
        version: '1',
        properties: [
          { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
          { iri: 'https://schema.org/email', name: 'email', label: '内部邮箱', valueType: 'string', multiValued: false, required: false, deprecated: false, group: '基本信息', order: 2, showInDetail: false, showInList: false, searchable: false }
        ]
      },
      values: {
        'https://schema.org/name': '赵六',
        'https://schema.org/email': 'hidden@example.com'
      },
      readonly: true
    }
  })
  expect(wrapper.text()).toContain('显示名')
  expect(wrapper.text()).not.toContain('内部邮箱')
  expect(wrapper.text()).not.toContain('hidden@example.com')
})

test('shows deprecated properties only when valued and keeps them readonly', () => {
  const schema = {
    type: 'Person',
    version: '1',
    properties: [
      { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
      { iri: 'https://schema.org/award', name: 'award', label: '旧奖项', valueType: 'string', multiValued: false, required: false, deprecated: true, group: '其他', order: 2, showInDetail: true, showInList: false, searchable: false }
    ]
  }
  const empty = mount(SchemaForm, {
    props: { schema, values: { 'https://schema.org/name': '赵六' }, readonly: false }
  })
  expect(empty.text()).not.toContain('旧奖项')

  const valued = mount(SchemaForm, {
    props: {
      schema,
      values: { 'https://schema.org/name': '赵六', 'https://schema.org/award': '旧奖' },
      readonly: false
    }
  })
  expect(valued.text()).toContain('旧奖项')
  expect(valued.text()).toContain('旧奖')
  expect(valued.findAll('input').some((input) => (input.element as HTMLInputElement).value === '旧奖')).toBe(false)
})

test('renders properties grouped by schema group', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: briefSchema,
      values: {
        'https://schema.org/name': '赵六',
        'https://archive.local/ontology/archive#riskLevel': '高'
      },
      readonly: true
    }
  })
  const text = wrapper.text()
  expect(text).toContain('基本信息')
  expect(text).toContain('扩展')
  expect(text.indexOf('基本信息')).toBeLessThan(text.indexOf('显示名'))
  expect(text.indexOf('扩展')).toBeLessThan(text.indexOf('风险等级'))
})

test('shows object values as option names and edits them with Select', () => {
  const schema = {
    type: 'Person',
    version: '1',
    properties: [
      { iri: 'https://schema.org/worksFor', name: 'worksFor', label: '任职机构', valueType: 'object', multiValued: false, required: false, deprecated: false, group: '任职与教育', order: 1, showInDetail: true, showInList: true, searchable: true }
    ]
  }
  const options = {
    'https://schema.org/worksFor': [
      { value: 'https://archive.local/id/org/1', label: '某研究所' }
    ]
  }
  const readonly = mount(SchemaForm, {
    props: {
      schema,
      values: { 'https://schema.org/worksFor': 'https://archive.local/id/org/1' },
      readonly: true,
      options
    }
  })
  expect(readonly.text()).toContain('任职机构')
  expect(readonly.text()).toContain('某研究所')
  expect(readonly.text()).not.toContain('https://archive.local/id/org/1')
  const related = readonly.find('a')
  expect(related.exists()).toBe(true)
  expect(related.attributes('href')).toContain('/archives/')
  expect(related.attributes('href')).toContain(encodeURIComponent('https://archive.local/id/org/1'))

  const editable = mount(SchemaForm, {
    props: {
      schema,
      values: { 'https://schema.org/worksFor': 'https://archive.local/id/org/1' },
      readonly: false,
      options
    }
  })
  expect(editable.find('.ant-select').exists()).toBe(true)
})

test('editable scalar fields accept multiple values by default', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: briefSchema,
      values: {
        'https://schema.org/name': ['赵六'],
        'https://archive.local/ontology/archive#riskLevel': ['高']
      },
      readonly: false
    }
  })
  expect(wrapper.findAll('.ant-select').length).toBeGreaterThanOrEqual(2)
})

test('hides unknown object options from editable selects', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: {
        type: 'Person',
        version: '1',
        properties: [
          { iri: 'https://schema.org/worksFor', name: 'worksFor', label: '任职机构', valueType: 'object', multiValued: false, required: false, deprecated: false, group: '任职与教育', order: 1, showInDetail: true, showInList: true, searchable: true }
        ]
      },
      values: {},
      readonly: false,
      options: {
        'https://schema.org/worksFor': [
          { value: 'https://archive.local/id/org/1', label: '某研究所' },
          { value: '__unknown__', label: '未知' }
        ]
      }
    }
  })
  const select = wrapper.findComponent({ name: 'ASelect' })
  expect(select.exists()).toBe(true)
  expect(select.props('options')).toEqual([
    { value: 'https://archive.local/id/org/1', label: '某研究所' }
  ])
  expect(wrapper.text()).not.toContain('未知')
})

test('record properties are not rendered in the generic form', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      readonly: false,
      values: {},
      schema: {
        type: 'Person',
        version: '1',
        properties: [{
          iri: 'r', name: 'r', label: '教育经历', valueType: 'record', multiValued: true, required: false,
          deprecated: false, group: '履历信息', order: 1, showInDetail: true, showInList: false, searchable: false
        }]
      }
    }
  })
  expect(wrapper.text()).not.toContain('教育经历')
})
