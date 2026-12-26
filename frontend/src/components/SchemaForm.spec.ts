import { mount } from '@vue/test-utils'
import SchemaForm from './SchemaForm.vue'

test('renders labels from schema instead of hard-coded fields', () => {
  const wrapper = mount(SchemaForm, {
    props: {
      schema: {
        type: 'Person',
        version: '1',
        properties: [
          { iri: 'https://schema.org/name', name: 'name', label: '显示名', valueType: 'string', multiValued: false, required: true, deprecated: false, group: '基本信息', order: 1, showInDetail: true, showInList: true, searchable: true },
          { iri: 'https://archive.local/ontology/archive#riskLevel', name: 'riskLevel', label: '风险等级', valueType: 'string', multiValued: false, required: false, deprecated: false, group: '扩展', order: 2, showInDetail: true, showInList: false, searchable: true }
        ]
      },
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
