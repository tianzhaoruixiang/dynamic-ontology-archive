# 标签授权对象选择器设计

日期：2026-12-28  
状态：待评审  
范围：标签授权改为按名称选择用户、部门、角色、用户组，不再手填对象 ID  
前置规格：

- `docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`

## 1. 目标

标签授权页和档案详情中的授权入口，都能按名称选择授权对象。用户不必记住或填写用户 ID、部门 ID、角色编码或用户组 ID。

授权提交仍使用现有 `subjectType` + `subjectId`。标签可见性判定保持现状。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 选择方式 | 先选类型，再按类型给出对应选择器 |
| 用户 | 可切换用户树和用户列表 |
| 部门 | 部门树 |
| 角色、用户组 | 按名称下拉 |
| 入口 | 标签授权页和档案详情授权入口一起改 |
| 目录来源 | 档案服务代理平台组织接口，前端不直连平台 |
| 提交接口 | 继续 `POST /api/tags/{id}/grants` |

## 3. 范围

包含：

- 后端组织目录接口 `GET /api/directory`
- 平台客户端读取 `getAllDepartmentsAndUsers`
- 共用授权对象选择器
- 标签授权页、档案详情 `TagPanel` 去掉「对象 ID」输入
- 自动化测试

不包含：

- 一次授权多个对象
- 展示或撤销已有授权
- 前端直接调用平台用户管理接口
- 修改授权判定规则

## 4. 交互

两处入口都使用同一套选择器：

1. 选择类型：用户、部门、角色、用户组。默认用户。
2. 按类型选择对象。
3. 点击授权。

按类型的选择器：

- **用户**：提供「用户树」和「用户列表」切换，默认用户列表。
  - 用户树：部门为节点，人员为叶子。部门节点只用于展开，不能作为授权对象。只能选人。
  - 用户列表：可按姓名、登录名、部门名称搜索。
  - 人员展示为「姓名（登录名）」；姓名为空时展示登录名。
- **部门**：部门树，按 `parentDepartmentId` 展开。根部门的父级为平台约定的负值或缺失父节点时，作为树根。展示部门名称。
- **角色**：下拉展示角色名称，值为角色编码。
- **用户组**：下拉展示用户组名称，值为用户组 ID。

未选中对象时，「授权」按钮不可用。切换类型时清空已选对象。授权成功后清空当前选择。

页面上不再出现占位为「对象 ID」的输入框。

## 5. 架构

```
前端 GrantSubjectPicker
  -> GET /api/directory
档案服务 DirectoryController
  -> PlatformClient.getAllDepartmentsAndUsers
平台 getAllDepartmentsAndUsers
```

前端继续只访问档案服务。目录接口走现有登录拦截器。

### 5.1 目录接口

`GET /api/directory`

- 需要已登录，且具备 `archive:read`
- 成功响应沿用现有信封：`{ "code": 0, "data": ..., "message": "success" }`

`data` 结构：

```json
{
  "departments": [
    { "departmentId": 10000, "departmentName": "总部", "parentDepartmentId": -10000 }
  ],
  "users": [
    {
      "userId": 1,
      "loginName": "admin",
      "trueName": "管理员",
      "departmentId": 10000,
      "departmentName": "总部"
    }
  ],
  "roles": [
    { "roleCode": "ADMIN", "roleName": "超级管理员" }
  ],
  "userGroups": [
    { "groupId": "1", "groupName": "管理员组" }
  ]
}
```

整理规则：

- 部门保留全部平台部门，字段只含上述三项。
- 用户只保留 `userState` 为 `1` 或缺失该字段的启用用户。
- 角色从全部用户的 `roles` 汇总，按 `roleCode` 去重；`roleName` 缺失时用 `roleCode`。
- 用户组从全部用户的 `userGroupInfos` 汇总，按 `groupId` 去重；`groupName` 缺失时用 `groupId`。`groupId` 一律转成字符串，与现有授权判定一致。
- 不返回密码、电话、邮箱、证件号等无关字段。

平台调用失败时，接口返回非 0 `code` 和明确错误信息，不返回半成品目录。

### 5.2 平台客户端

`PlatformClient` 新增读取组织目录的方法，调用：

`POST /CloudUserManagement/rest/UserManageRestService/getAllDepartmentsAndUsers`

请求头沿用当前登录用户的 `userId`、`loginName`。成功时 `data` 含 `departments` 与 `users` 数组。

现有 `loginVerify`、权限查询行为不变。

### 5.3 前端组件

新增 `GrantSubjectPicker`：

- 输入：当前 `subjectType`、当前 `subjectId`、目录数据、是否禁用
- 输出：更新后的类型和对象 ID
- 内部负责用户树 / 用户列表切换，以及部门树、角色、用户组选项

`TagAdminPage` 与 `TagPanel`：

- 进入可授权状态时加载目录
- 用选择器替换类型旁的 ID 输入框
- 授权仍调用现有 `grantTag(tagId, subjectType, subjectId)`

目录在页面内加载一次即可，多条标签共用同一份目录。

## 6. 错误处理

- 未登录或票据失效：沿用现有 401 处理，跳转登录页。
- 无 `archive:read`：目录接口拒绝访问。
- 目录加载失败：页面提示错误，授权按钮不可用。
- 未选择对象：不发起授权请求。
- 授权失败：沿用现有错误提示，保留已选对象便于重试。

## 7. 测试

后端：

- 已登录且具备 `archive:read` 时可读取目录，包含部门、用户、角色、用户组。
- 目录用户不含密码、电话、邮箱。
- 未登录访问目录返回 401。
- 平台目录不可用时返回失败，不返回空成功。

前端：

- 选择器在用户类型下可切换用户树和用户列表，并能选出用户 ID。
- 部门类型展示部门树，并能选出部门 ID。
- 角色、用户组按名称选择，提交对应编码或 ID。
- 标签授权页和 `TagPanel` 都不再出现「对象 ID」。
- 未选对象时不能授权；选中后提交现有 `grantTag` 参数。

## 8. 验收

1. 标签授权页给用户授权时，可通过用户树或用户列表按姓名选择，无需填写 ID。
2. 给部门授权时，可通过部门树按名称选择。
3. 给角色、用户组授权时，可按名称选择。
4. 档案详情中的标签授权使用同一套选择方式。
5. 授权成功后，被授权对象仍按现有规则看到对应标签。
