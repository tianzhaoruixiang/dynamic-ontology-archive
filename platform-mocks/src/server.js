'use strict'

const fs = require('fs')
const path = require('path')
const express = require('express')
const cors = require('cors')

const PORT = Number(process.env.PORT || 11010)
const DATA_FILE = path.join(__dirname, '..', 'data', 'users.json')

const store = JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'))

function ok(data, message = 'success') {
  return { code: 0, data, message, msg: message }
}

function fail(message = 'error', code = 1) {
  return { code, data: null, message, msg: message }
}

function readBody(req) {
  return req.body && typeof req.body === 'object' ? req.body : {}
}

function readJsonArg(req) {
  const body = readBody(req)
  let arg = body.jsonArg && typeof body.jsonArg === 'object' ? body.jsonArg : body
  // createInstance 拦截器可能再次把整包塞进 jsonArg
  if (arg && typeof arg === 'object' && arg.jsonArg && typeof arg.jsonArg === 'object') {
    arg = arg.jsonArg
  }
  return arg
}

function readGeneralArgument(req) {
  const body = readBody(req)
  if (body.generalArgument && typeof body.generalArgument === 'object') {
    return body.generalArgument
  }
  if (body.jsonArg && typeof body.jsonArg === 'object' && body.jsonArg.generalArgument) {
    return body.jsonArg.generalArgument
  }
  return {}
}

function resolveUser(req) {
  const headerUserId = req.headers.userid || req.headers['x-user-id']
  const headerLogin =
    req.headers.loginname || req.headers['x-user-name'] || req.headers.username
  const ga = readGeneralArgument(req)

  const rawId = String(ga.userId || headerUserId || '1')
  const rawLogin = decodeMaybe(String(ga.loginName || headerLogin || 'admin'))

  let user =
    store.users.find((u) => String(u.userId) === rawId) ||
    store.users.find((u) => u.loginName === rawLogin) ||
    store.users.find((u) => String(u.userId) === '1') ||
    store.users[0]

  return user
}

function decodeMaybe(value) {
  try {
    return decodeURIComponent(value)
  } catch {
    return value
  }
}

function authProfile(user) {
  return {
    trueName: user.trueName,
    loginName: user.loginName,
    userId: user.userId,
    title: user.title,
    departmentId: user.departmentId,
    departmentName: user.departmentInfo?.departmentName || '',
    email: user.email,
    roles: user.roles || [],
    userGroups: (user.userGroupIds || []).map((id) => String(id)),
    userGroupIds: user.userGroupIds || [],
    userGroupInfos: user.userGroupInfos || [],
    enabled: user.userState === 1,
  }
}

const PERM_QIANXUN_ACCESS = '100000:function:qianxun'

function userPermissions(user) {
  const roleCodes = (user.roles || []).map((r) => r.roleCode)
  const perms = new Set([PERM_QIANXUN_ACCESS])
  for (const role of store.roles) {
    if (roleCodes.includes(role.roleCode)) {
      for (const p of role.permissions || []) perms.add(p)
    }
  }
  return [...perms]
}

const app = express()
app.use(cors({ origin: true, credentials: true, exposedHeaders: ['x-real-ip'] }))
app.use(express.json({ limit: '2mb' }))
app.use(express.urlencoded({ extended: true }))

app.use((req, res, next) => {
  res.setHeader('x-real-ip', req.headers['x-forwarded-for'] || req.socket.remoteAddress || '127.0.0.1')
  console.log(`[mock] ${req.method} ${req.path}`)
  next()
})

app.get('/health', (_req, res) => {
  res.json(ok({ status: 'up', service: 'platform-mocks' }))
})

/** 网关 4s-gateway:11010 同源写入；登录页在 qianxun 应用内（/qianxun/login） */
function mountUserManage(routerBase) {
  const r = express.Router()

  r.post('/loginVerify', (req, res) => {
    const arg = readJsonArg(req)
    const tgt = String(arg.tgt || req.headers.tgt || '').trim()
    // 测试专用：tgt=expired 或 expired-* 模拟票据失效，其余 mock tgt 均视为有效
    if (!tgt || /^expired(?:$|[-_])/i.test(tgt)) {
      console.log(`[mock] loginVerify tgt=${tgt || '(empty)'} -> expired`)
      return res.json(fail('tgt expired', 401))
    }
    console.log(`[mock] loginVerify tgt=${tgt} -> valid`)
    const user = resolveUser(req)
    res.setHeader('x-real-ip', '127.0.0.1')
    return res.json(ok(authProfile(user)))
  })

  r.post('/getUsers', (_req, res) => {
    res.json(ok(store.users))
  })

  r.post('/getDepartments', (_req, res) => {
    res.json(ok(store.departments))
  })

  r.post('/getUsersByDepartmentId', (req, res) => {
    const arg = readJsonArg(req)
    const departmentId = Number(arg.departmentId)
    const users = store.users.filter((u) => u.departmentId === departmentId)
    res.json(ok(users))
  })

  r.post('/getAllDepartmentsAndUsers', (_req, res) => {
    res.json(ok({ departments: store.departments, users: store.users }))
  })

  r.post('/getUserById', (req, res) => {
    const arg = readJsonArg(req)
    const user = store.users.find((u) => String(u.userId) === String(arg.userId))
    if (!user) return res.json(fail('user not found', 404))
    res.json(ok(user))
  })

  r.post('/getCurrentUser', (req, res) => {
    res.json(ok(authProfile(resolveUser(req))))
  })

  app.use(routerBase, r)
}

mountUserManage('/CloudUserManagement/rest/UserManageRestService')
mountUserManage('/ArchiveManageService/rest/UserManageRestService')
// 兼容部分前端相对路径
mountUserManage('/UserManageRestService')

/** 授权服务脚手架 */
const authRouter = express.Router()

authRouter.post('/getUserRoles', (req, res) => {
  const user = resolveUser(req)
  res.json(ok(user.roles || []))
})

authRouter.post('/getUserPermissions', (req, res) => {
  const user = resolveUser(req)
  res.json(
    ok({
      userId: user.userId,
      loginName: user.loginName,
      permissions: userPermissions(user),
      roles: user.roles || [],
    }),
  )
})

function requestedPermissions(arg) {
  return Array.isArray(arg.permissions) ? arg.permissions.map(String) : []
}

function grantedPermissions(user, requested) {
  const perms = userPermissions(user)
  if (perms.includes('*')) return requested.slice()
  return requested.filter((code) => perms.includes(code))
}

authRouter.post('/checkPermissions', (req, res) => {
  const user = resolveUser(req)
  res.json(ok(grantedPermissions(user, requestedPermissions(readJsonArg(req)))))
})

authRouter.post('/checkPermission', (req, res) => {
  const user = resolveUser(req)
  const arg = readJsonArg(req)
  const permission = arg.permission || arg.code || ''
  const perms = userPermissions(user)
  const allowed = perms.includes('*') || perms.includes(permission)
  res.json(ok({ allowed, permission, userId: user.userId }))
})

authRouter.post('/getMenus', (req, res) => {
  const user = resolveUser(req)
  const perms = userPermissions(user)
  const menus =
    perms.includes('*')
      ? store.menus
      : store.menus.filter((m) => perms.includes(m.permission))
  res.json(ok(menus))
})

authRouter.post('/getFunctions', (req, res) => {
  // 与菜单同构的功能点脚手架，便于后续替换真实授权服务
  const user = resolveUser(req)
  const perms = userPermissions(user)
  const functions = (perms.includes('*') ? ['*'] : perms).map((code, idx) => ({
    functionId: idx + 1,
    functionCode: code,
    functionName: code,
  }))
  res.json(ok(functions))
})

app.use('/CloudAuthorization/rest/CloudAuthorizationRestService', authRouter)
app.use('/CloudAuthorizationService/rest/CloudAuthorizationRestService', authRouter)
app.use('/CloudAuthorationService/rest/CloudAuthorizationRestService', authRouter)

/** 机构中心 mock：getOrganizationDataStatistics（口径见 数据定义/es库/机构中心数据接口.txt）。
 *  机构枚举为业务中性合成条目；orgId 与 es-cluster 里 valueable_resource_* 种子数据的 ORG_ID 对齐。
 *  count = emailCount + voiceCount + docCount + personCount + deviceCount（算料管道按五类资源展示）。 */
const ORG_STATISTICS = [
  { orgId: 570377, orgName: '环宇航运（新加坡）', count: 28, emailCount: 8, voiceCount: 10, docCount: 2, smsCount: 0, imageCount: 0, personCount: 5, deviceCount: 3, isApproved: true, focus: true, dedicated: true },
  { orgId: 90506, orgName: '蓝海贸易（香港）', count: 25, emailCount: 12, voiceCount: 4, docCount: 1, smsCount: 0, imageCount: 0, personCount: 6, deviceCount: 2, isApproved: true, focus: false, dedicated: true },
  { orgId: 570491, orgName: '恒信物流（青岛）', count: 15, emailCount: 2, voiceCount: 8, docCount: 1, smsCount: 0, imageCount: 0, personCount: 3, deviceCount: 1, isApproved: true, focus: false, dedicated: false },
  { orgId: 570502, orgName: '南洋矿业（雅加达）', count: 11, emailCount: 5, voiceCount: 2, docCount: 1, smsCount: 0, imageCount: 0, personCount: 2, deviceCount: 1, isApproved: false, focus: false, dedicated: false },
  { orgId: 570513, orgName: '北极星能源（阿布扎比）', count: 8, emailCount: 3, voiceCount: 2, docCount: 1, smsCount: 0, imageCount: 0, personCount: 2, deviceCount: 0, isApproved: false, focus: true, dedicated: false },
  { orgId: 570524, orgName: '长风电子（首尔）', count: 4, emailCount: 2, voiceCount: 0, docCount: 1, smsCount: 0, imageCount: 0, personCount: 1, deviceCount: 0, isApproved: false, focus: false, dedicated: false },
]

app.post(
  '/OrgCenterService/rest/OrganizationCenterService/getOrganizationDataStatistics',
  (req, res) => {
    res.json({ code: 0, data: { statistics: ORG_STATISTICS }, message: null })
  },
)

/** 主题中心 mock：getAgentLists（口径见 数据定义/doris库/专题中心数据接口.txt）。
 *  categoryId 与本地 Doris resourcedb 的 RELATED_THEME 值域（1..6）对齐。 */
const TOPIC_AGENT_INFO = [
  { categoryId: 1, category: '大宗商品贸易', allCount: 60, voiceCount: 18, emailAllCount: 30, isApproved: 1, taskStatus: 2, topicType: 'multi', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-03-20 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
  { categoryId: 2, category: '国际物流航运', allCount: 55, voiceCount: 15, emailAllCount: 28, isApproved: 1, taskStatus: 2, topicType: 'multi', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-03-20 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
  { categoryId: 3, category: '半导体供应链', allCount: 52, voiceCount: 12, emailAllCount: 26, isApproved: 1, taskStatus: 2, topicType: 'multi', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-03-20 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
  { categoryId: 4, category: '跨境结算合规', allCount: 40, voiceCount: 10, emailAllCount: 20, isApproved: 0, taskStatus: 2, topicType: 'multi', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-04-01 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
  { categoryId: 5, category: '新能源出口', allCount: 35, voiceCount: 8, emailAllCount: 18, isApproved: 0, taskStatus: 2, topicType: 'multi', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-04-01 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
  { categoryId: 6, category: '航空货运', allCount: 25, voiceCount: 6, emailAllCount: 12, isApproved: 0, taskStatus: 2, topicType: 'voice', agentUrl: '/qianxun/?agent=gx-aimus-agent&leftSide=hidden', taskInsertTime: '2026-05-01 00:00:00', taskFinishTime: '2026-07-24 01:00:00', description: '' },
]

app.post('/TopicCenterService/rest/TopicCenterService/getAgentLists', (req, res) => {
  res.json({ code: 0, message: '', data: TOPIC_AGENT_INFO })
})

/** TGT 巡检（生产 App.vue 会轮询） */
app.post('/utility/checkTgt', (req, res) => {  const tgt = req.headers.tgt || readJsonArg(req).tgt || req.cookies?.tgt
  // 本地 mock：只要带了 cookie/header，或直接放行
  if (tgt === 'invalid') {
    return res.json(fail('tgt invalid', 401))
  }
  res.json(ok({ valid: true }))
})

app.all('/utility/*', (_req, res) => {
  res.json(ok({ stub: true }))
})

/** 兜底：未知平台路径返回可识别的 stub，避免前端直接 404 中断 */
app.all(
  [
    '/CloudUserManagement/*',
    '/CloudAuthorization/*',
    '/CloudAuthorizationService/*',
    '/CloudAuthorationService/*',
    '/ArchiveManageService/*',
  ],
  (req, res) => {
  res.status(200).json(
    ok({
      stub: true,
      method: req.method,
      path: req.path,
      hint: 'platform-mocks scaffold endpoint; extend src/server.js as needed',
    }),
  )
})

app.listen(PORT, '0.0.0.0', () => {
  console.log(`[platform-mocks] listening on http://0.0.0.0:${PORT}`)
})
