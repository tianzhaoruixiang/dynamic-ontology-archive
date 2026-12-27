import {
  ORG_IRI,
  buildOrgForest,
  filterTree,
  groupByLetter,
  groupByType,
  keyPeople,
  overlayText,
  pyramidRows
} from './orgStructure'
import type { ArchiveListItem, ArchiveView } from '../api/archive'

const NAME = 'https://schema.org/name'
const PARENT = 'https://schema.org/parentOrganization'
const TYPE = ORG_IRI.organizationType
const CHART = ORG_IRI.orgChartNode

function org(iri: string, name: string, extra: Record<string, unknown> = {}): ArchiveListItem {
  return {
    iri,
    type: 'Organization',
    displayName: name,
    publicValues: { [NAME]: name, ...extra }
  }
}

test('nests organizations under their parent and groups untyped roots under 全部机构', () => {
  const forest = buildOrgForest([
    org('org/party', '劳动党', { [TYPE]: '权力架构' }),
    org('org/state', '国家政权', { [PARENT]: 'org/party', [TYPE]: '权力架构' }),
    org('org/sport', '体育组织'),
    org('org/club', '体育俱乐部', { [PARENT]: 'org/sport' })
  ])
  const groups = groupByType(forest)
  expect(groups.map((group) => group.label)).toEqual(['权力架构', '全部机构'])
  expect(groups[0].nodes.map((node) => node.name)).toEqual(['劳动党'])
  expect(groups[0].nodes[0].children.map((node) => node.name)).toEqual(['国家政权'])
  expect(groups[1].nodes.map((node) => node.name)).toEqual(['体育组织'])
  expect(groups[1].nodes[0].children.map((node) => node.name)).toEqual(['体育俱乐部'])
})

test('letter groups use the first character of the organization name', () => {
  const groups = groupByLetter(buildOrgForest([
    org('org/b', '北斗研究所'),
    org('org/d', '东海研究院'),
    org('org/n', '验收机构')
  ]))
  expect(groups.map((group) => group.label)).toEqual(['北', '东', '验'])
})

test('keyword keeps matching nodes and their ancestors', () => {
  const groups = groupByType(buildOrgForest([
    org('org/party', '劳动党', { [TYPE]: '权力架构' }),
    org('org/state', '国家政权', { [PARENT]: 'org/party', [TYPE]: '权力架构' }),
    org('org/sport', '体育组织')
  ]))
  const filtered = filterTree(groups, '国家')
  expect(filtered).toHaveLength(1)
  expect(filtered[0].nodes[0].name).toBe('劳动党')
  expect(filtered[0].nodes[0].children.map((node) => node.name)).toEqual(['国家政权'])
})

test('pyramid uses chart nodes when present and otherwise falls back to child organizations', () => {
  const archive: ArchiveView = {
    iri: 'org/party',
    type: 'Organization',
    publicValues: {
      [NAME]: '劳动党',
      [CHART]: [
        { name: '金正恩', role: '总书记', level: 1, order: 1, emphasis: true },
        { name: '书记局', role: '金才龙', level: 2, order: 2 },
        { name: '政治局常务委员会', role: '常务委员', level: 2, order: 1 }
      ]
    },
    privateValues: {}
  }
  const rows = pyramidRows(archive, {})
  expect(rows.map((row) => row.nodes.map((node) => node.name))).toEqual([
    ['金正恩'],
    ['政治局常务委员会', '书记局']
  ])
  expect(rows[0].nodes[0].emphasis).toBe(true)

  const fallback = pyramidRows({
    iri: 'org/party',
    type: 'Organization',
    publicValues: { [NAME]: '劳动党', [ORG_IRI.subtitle]: '公开权力结构' },
    privateValues: {}
  }, {
    'org/state': org('org/state', '国家政权', { [PARENT]: 'org/party' }),
    'org/army': org('org/army', '军事权力', { [PARENT]: 'org/party' })
  })
  expect(fallback[0].nodes[0]).toMatchObject({ name: '劳动党', role: '公开权力结构', emphasis: true })
  expect(fallback[1].nodes.map((node) => node.name)).toEqual(['国家政权', '军事权力'])
})

test('private structure text and chart overlay the public layer', () => {
  const archive: ArchiveView = {
    iri: 'org/party',
    type: 'Organization',
    publicValues: {
      [NAME]: '劳动党',
      [ORG_IRI.basis]: '公开依据',
      [CHART]: [{ name: '公开节点', level: 1 }]
    },
    privateValues: {
      [ORG_IRI.basis]: '私有依据',
      [CHART]: [{ name: '私有节点', role: '内部', level: 1, emphasis: true }]
    }
  }
  expect(overlayText(archive, ORG_IRI.basis)).toEqual({ value: '私有依据', isPrivate: true })
  expect(pyramidRows(archive, {})[0].nodes[0].name).toBe('私有节点')
})

test('key people keep photo, name and job title', () => {
  const people = keyPeople([
    {
      iri: 'person/1',
      type: 'Person',
      displayName: '金正恩',
      publicValues: {
        [NAME]: '金正恩',
        'https://schema.org/image': '/api/avatars/1',
        'https://schema.org/jobTitle': '总书记'
      }
    }
  ])
  expect(people).toEqual([{
    iri: 'person/1',
    name: '金正恩',
    image: '/api/avatars/1',
    title: '总书记'
  }])
})
