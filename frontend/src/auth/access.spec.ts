import { canManageOntology, canReviewExtract, canReviewTags, canRunAgents, resolveOntologyNavigation } from './access'

test('only ADMIN, *, or ontology:manage can open ontology admin', () => {
  expect(canManageOntology({
    userId: 1,
    loginName: 'admin',
    trueName: '管理员',
    departmentId: 1,
    roles: ['ADMIN'],
    permissions: ['*']
  })).toBe(true)

  expect(canManageOntology({
    userId: 2,
    loginName: 'zhangsan',
    trueName: '张三',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['archive:read']
  })).toBe(false)

  expect(canManageOntology({
    userId: 4,
    loginName: 'mgr',
    trueName: '本体员',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['ontology:manage']
  })).toBe(true)
})

test('direct ontology URL access by others leaves the page', () => {
  const denied = resolveOntologyNavigation(
    { name: 'ontology', fullPath: '/ontology' },
    {
      userId: 2,
      loginName: 'zhangsan',
      trueName: '张三',
      departmentId: 2,
      roles: ['DEV'],
      permissions: ['archive:read']
    }
  )
  expect(denied).toEqual({ name: 'persons' })

  const allowed = resolveOntologyNavigation(
    { name: 'ontology', fullPath: '/ontology' },
    {
      userId: 1,
      loginName: 'admin',
      trueName: '管理员',
      departmentId: 1,
      roles: ['ADMIN'],
      permissions: ['*']
    }
  )
  expect(allowed).toBe(true)
})

test('extract and tag review permissions stay independent', () => {
  const extractOnly = {
    userId: 8,
    loginName: 'extract-reviewer',
    trueName: '抽取审核',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['extract:review']
  }
  const tagOnly = {
    userId: 9,
    loginName: 'tag-reviewer',
    trueName: '打标审核',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['tag:review']
  }
  expect(canReviewExtract(extractOnly)).toBe(true)
  expect(canReviewTags(extractOnly)).toBe(false)
  expect(canReviewExtract(tagOnly)).toBe(false)
  expect(canReviewTags(tagOnly)).toBe(true)
})

test('only ADMIN, *, or agent:run can trigger tagging or assist agents', () => {
  expect(canRunAgents({
    userId: 1,
    loginName: 'admin',
    trueName: '管理员',
    departmentId: 1,
    roles: ['ADMIN'],
    permissions: ['*']
  })).toBe(true)
  expect(canRunAgents({
    userId: 9,
    loginName: 'tag-reviewer',
    trueName: '打标审核',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['tag:review']
  })).toBe(false)
  expect(canRunAgents({
    userId: 4,
    loginName: 'agent',
    trueName: '智能体操作员',
    departmentId: 2,
    roles: ['DEV'],
    permissions: ['agent:run']
  })).toBe(true)
})
