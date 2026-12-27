import { mount } from '@vue/test-utils'
import RelationGraph from './RelationGraph.vue'

test('renders center person and one-hop colleague edge', () => {
  const wrapper = mount(RelationGraph, {
    props: {
      nodes: [
        { iri: 'p1', label: '甲', center: true },
        { iri: 'p2', label: '乙', center: false }
      ],
      edges: [{ from: 'p1', to: 'p2', label: '同事', kind: 'relation' }]
    }
  })
  expect(wrapper.text()).toContain('甲')
  expect(wrapper.text()).toContain('乙')
  expect(wrapper.text()).toContain('同事')
})

test('clicking a non-center node emits select with iri', async () => {
  const wrapper = mount(RelationGraph, {
    props: {
      nodes: [
        { iri: 'p1', label: '甲', center: true },
        { iri: 'p2', label: '乙', center: false }
      ],
      edges: [{ from: 'p1', to: 'p2', label: '同事', kind: 'relation' }]
    }
  })
  const peer = wrapper.findAll('[data-iri]').find((node) => node.attributes('data-iri') === 'p2')
  expect(peer).toBeTruthy()
  await peer!.trigger('click')
  expect(wrapper.emitted('select')?.[0]).toEqual(['p2'])
})
