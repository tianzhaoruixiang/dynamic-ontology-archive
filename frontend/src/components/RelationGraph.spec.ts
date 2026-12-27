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

// jsdom 不排版，按 12px 字号估算文字占位：每字宽 12，基线以上 11、以下 3
function box(text: { attributes: (name: string) => string | undefined; text: () => string }) {
  const x = Number(text.attributes('x'))
  const y = Number(text.attributes('y'))
  const half = (text.text().length * 12) / 2
  return { left: x - half, right: x + half, top: y - 11, bottom: y + 3 }
}

test.each([1, 2, 3, 4, 5, 6, 7, 8])('names stay below circles and clear of edge labels with %i peers', (count) => {
  const peers = Array.from({ length: count }, (_, index) => ({ iri: `p${index}`, label: '欧阳测试人物名字', center: false }))
  const wrapper = mount(RelationGraph, {
    props: {
      nodes: [{ iri: 'me', label: '中心人物测试名字', center: true }, ...peers],
      edges: peers.map((peer) => ({ from: 'me', to: peer.iri, label: '上下级', kind: 'relation' }))
    }
  })
  const names = wrapper.findAll('.relation-node').map((node) => {
    const circle = node.find('circle')
    const name = box(node.find('text'))
    expect(name.top).toBeGreaterThanOrEqual(Number(circle.attributes('cy')) + Number(circle.attributes('r')))
    return name
  })
  const labels = wrapper.findAll('.relation-edge-label').map(box)
  expect(labels).toHaveLength(count)
  for (const label of labels) {
    const covered = names.filter((name) =>
      label.left < name.right && name.left < label.right && label.top < name.bottom && name.top < label.bottom)
    expect(covered).toEqual([])
  }
})
