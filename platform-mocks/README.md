# 平台用户 / 授权 Mock 脚手架

本地缺少 `CloudUserManagement`、`CloudAuthorization` 源码时，用本目录模拟：

- 用户认证（`loginVerify` / `checkTgt`）
- 组织与用户管理信息（部门树、用户列表）
- 授权信息（角色、权限、菜单、功能点）

默认端口：`11010`（与前端 Vite 原网关端口一致）。

## 推荐启动（纯 Java，零依赖）

本机已验证可用（JDK 8+）：

```powershell
cd platform-mocks
javac -encoding UTF-8 -d out src\mock\PlatformMockServer.java
java -cp out mock.PlatformMockServer 11010 data\users.json
```

健康检查：

```powershell
Invoke-RestMethod http://127.0.0.1:11010/health
```

登录页（应用内，同源写入身份 Cookie）：

- 入口网关：http://127.0.0.1:11010/qianxun/login
- Vite 开发：http://localhost:5173/qianxun/login

`localhost` 与 `127.0.0.1` 的 Cookie 不共享，登录和进应用要用同一个 host。

本机联调已迁到 Kubernetes：`kubectl apply -k k8s/local`（`platform-mocks`、Fuseki、后端、前端、MinIO 的 Deployment/StatefulSet；PostgreSQL 复用 `6s-postgres` 命名空间的 `postgres-0`）。宿主机通过 Docker Desktop LoadBalancer 走 `http://127.0.0.1:11010`。本地网关已把 `/ArchiveManageService` 路由到本 Mock，前端生产调用点 `/qianxun/ArchiveManageService/rest/UserManageRestService/loginVerify` 可直接命中。

## 前端代理

`qianxun/vite.config.ts` 已默认把用户/授权相关代理指向：

`http://127.0.0.1:11010`

可用环境变量覆盖回原网关：

```powershell
$env:VITE_PLATFORM_PROXY="http://95.101.20.202:11010"
```

## 已覆盖接口

### CloudUserManagement / ArchiveManageService

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/CloudUserManagement/rest/UserManageRestService/loginVerify` | 认证校验，返回用户画像 |
| POST | `/CloudUserManagement/rest/UserManageRestService/getUsers` | 用户列表 |
| POST | `/CloudUserManagement/rest/UserManageRestService/getDepartments` | 部门列表 |
| POST | `/CloudUserManagement/rest/UserManageRestService/getUsersByDepartmentId` | 按部门查用户 |
| POST | `/CloudUserManagement/rest/UserManageRestService/getAllDepartmentsAndUsers` | 部门+用户 |
| POST | `/CloudUserManagement/rest/UserManageRestService/getCurrentUser` | 当前用户 |
| POST | `/ArchiveManageService/rest/UserManageRestService/loginVerify` | 同上（拦截器路径） |

**模拟 tgt 失效**：把浏览器 cookie `tgt` 设为 `expired` 或 `expired-*`，`loginVerify` 返回 `code=401, data=null`；其它 `mock-tgt-*` 值视为有效。前端收到失效后应提示「登录超时」并回退到站点根路径 `/`。

### CloudAuthorization

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/getUserRoles` | 角色 |
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/getUserPermissions` | 权限集合 |
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/checkPermission` | 单权限校验 |
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/checkPermissions` | 批量权限校验；返回当前用户实际拥有的子集。本地用户默认都有 `100000:function:qianxun`。千寻管理员码 `100000:function:agentAdmin` 仅 ADMIN（`*`）与 QIANXUN_ADMIN 拥有，lisi/zhangsan 默认没有 |
| POST | `/CloudAuthorationService/rest/CloudAuthorizationRestService/checkPermissions` | 同上（别名路径） |
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/getMenus` | 菜单 |
| POST | `/CloudAuthorization/rest/CloudAuthorizationRestService/getFunctions` | 功能点 |

### utility

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/utility/checkTgt` | TGT 巡检（始终成功） |

## 改 Mock 数据

编辑 `data/users.json` 后重启 Java 进程即可。

预设用户与 `QianXunService` 默认回退用户对齐：

| userId | loginName | 角色 |
|--------|-----------|------|
| 1 | admin | ADMIN（`*`） |
| 2 | zhangsan | DEV |
| 3 | lisi | PM |

## 响应约定

```json
{ "code": 0, "data": {}, "message": "success", "msg": "success" }
```

认证相关响应会附带 `x-real-ip` 头。
