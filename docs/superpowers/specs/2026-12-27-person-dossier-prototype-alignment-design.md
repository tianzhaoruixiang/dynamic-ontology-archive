# 人物档案原型对齐设计

日期：2026-12-27  
状态：已确认  
范围：按原型重做人物详情，并扩展人物本体；机构档案保持现状  
前置规格：

- `docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`
- `docs/superpowers/specs/2026-12-27-person-relation-communication-analysis-design.md`

## 1. 目标

人物详情改成原型三栏卷宗：左侧身份摘要，中间按原型区块排列，右侧锚点导航。人物本体补齐原型中的属性、分组和结构化记录。已有关系人分析和通联行为分析接到「关系图谱」「通联行为」。其余区块本轮提供展示、空状态和手工新增；导入抽取放到后续。

机构详情、机构列表和机构本体标签分组保持现状。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 页面范围 | 只改人物档案详情和人物本体 |
| 区块 | 原型中的全部区块都做，含当前为空的轨迹、物流、事件、言论等 |
| 空区块数据 | 先建本体和页面；无数据时显示空状态；导入后续再接 |
| 可见性 | 公开值按原型展示；私有层叠加到公开层 |
| 叠加规则 | 某属性一旦有当前用户可见的私有值，只显示私有值，并醒目标明「私有补充」 |
| 新增 | 本轮开放；每次新增由用户选择写入公开层或私有层 |
| 机构 | 机构详情和机构本体展示保持现状 |
| 染色身份 | 右侧导航保留灰色入口，本轮不做数据和页面 |

## 3. 范围

包含：

- 人物详情三栏布局、锚点导航、「显示空面板」开关
- 人物本体新增本地属性、`record` 值类型和原型分组
- 已有 Schema.org 人物事实映射到原型字段，IRI 不变
- 私有叠加展示、按属性写入、附件上传
- 详情页手工新增履历、轨迹、物流、事件、言论、污点、报告、经济、爱好、高光、健康、生物特征、手写笔迹、其他信息
- 详情页手工新增关系和通联，对端必须是已建档人物
- 关系图谱、通联行为复用现有分析接口
- 自动化测试；页面改完后做浏览器核对

不包含：

- 机构详情改版
- 空区块的导入抽取
- 可配置本体文件
- 染色身份的数据和页面
- 人物画像和「帮我分析」
- 2 跳关系图、独立分析页
- 因新增关系或通联自动新建人物

## 4. 架构

人物详情使用独立页面组件。机构详情继续使用现有公开层 / 私有层表单。人物页按人物展示映射渲染区块，不把机构模式的标签和分组改成原型文案。

| 单元 | 职责 |
|---|---|
| 人物本体 | 发布人物本地属性、`record` 字段定义、关系类型和通联渠道 |
| 档案服务 | 按层读写人物事实，校验 `record` 和附件地址 |
| 分析服务 | 返回当前用户可见的关系人、1 跳图、通联列表和统计 |
| 关系 / 通联写入 | 详情页新增时写入已有 Jena 关系存储和 PostgreSQL 通联表 |
| 附件存储 | 复用现有对象存储，返回可写入记录的文件地址 |
| 人物详情 | 三栏展示、叠加、新增、导航和空状态 |
| 机构详情 | 保持现有页面 |

共享 Schema.org 属性继续同时适用于人物和机构。机构 `uiSchema` 的标签、分组保持现状。人物详情用固定展示映射把这些 IRI 显示成原型字段名，并放入原型区块。仅适用于人物的属性和新增本地属性，在人物本体中使用原型标签和分组。

## 5. 页面结构

人物详情为三栏。

左侧固定身份栏：

- 头像、姓名、头像上传
- 机构与职务：由 `schema:worksFor` 与 `schema:jobTitle` 拼出
- 出生日期、证件号码、家庭地址
- 标签

原型侧栏中的「人物画像」和「帮我分析」本轮不做，页面不出现。

中间按以下顺序排列：

1. 基本信息
2. 码址信息
3. 履历信息
4. 关系图谱
5. 通联行为
6. 活动轨迹
7. 快递物流
8. 事件动态
9. 社交言论
10. 污点劣迹
11. 调研报告
12. 经济状况
13. 兴趣爱好
14. 高光时刻
15. 健康状况
16. 生物特征
17. 手写笔迹
18. 其他信息

右侧锚点导航与上述区块对应，并保留灰色「染色身份」。导航顶部提供「显示空面板」开关，默认打开。关闭后隐藏当前用户看不到任何值的区块；打开后这些区块显示空状态。

`ADMIN` 查看他人私有层时，他人私有内容不进入当前用户的叠加结果，放在页底「他人私有补充」，并沿用现有审计。

## 6. 本体

命名空间沿用：

- Schema.org：`https://schema.org/`
- 本地档案：`https://archive.local/ontology/archive#`

人物仍用 `schema:Person`。已有事实 IRI 不改。

### 6.1 原型字段映射

| 原型位置 | 原型字段 | 属性 IRI | 说明 |
|---|---|---|---|
| 侧栏 / 基本信息 | 中文名 | `schema:name` | 人物页显示「中文名」；机构页仍显示原标签 |
| 基本信息 | 外文名 | `schema:alternateName` | 人物页显示「外文名」 |
| 基本信息 | 英文名 | `schema:additionalName` | |
| 基本信息 | 性别 | `schema:gender` | |
| 侧栏 / 基本信息 | 出生日期 | `schema:birthDate` | |
| 基本信息 | 所属组织 | `schema:affiliation` | |
| 侧栏 / 基本信息 | 服务机构 | `schema:worksFor` | |
| 基本信息 | 其他工作抓手 | `archive:otherWorkLeverage` | 新增多值字符串 |
| 基本信息 | 个人简介 | `schema:description` | |
| 基本信息 | 备注 | `archive:remark` | 新增字符串 |
| 侧栏 | 职务 | `schema:jobTitle` | |
| 侧栏 / 码址 | 证件号码 / 身份证号 | `schema:identifier` | 人物页显示「身份证号」 |
| 码址 | 微信账号 | `archive:wechatAccount` | 新增多值字符串 |
| 码址 | 手机号 | `schema:telephone` | 人物页显示「手机号」 |
| 侧栏 | 家庭地址 | `schema:address` | |
| 侧栏 | 头像 | `schema:image` | |

码址中的手机号、微信账号只作为人物属性展示。通联统计仍只读通联事件。

现有但原型未画出的人物属性放入「其他信息」，避免已入库数据丢失：`schema:givenName`、`schema:familyName`、`schema:nationality`、`schema:email`、`schema:alumniOf`、`schema:knowsAbout`、`schema:knowsLanguage`、`schema:url`、`schema:sameAs`、`schema:award`、`archive:sourceDocument`。管理员新增的扩展属性同样显示在「其他信息」。职务和家庭地址只在侧栏展示，由侧栏的编辑入口修改。

### 6.2 结构化记录

新增值类型 `record`。值为 JSON 对象；`multiValued` 为 true 时，属性值是对象数组。事实存储继续把值编码为 JSON，与现有标量事实同一套分层。

本体为每个 `record` 属性声明若干 `archive:recordField`。每个字段是空白节点，含 `archive:fieldName`、`rdfs:label`、`archive:valueType`、`archive:required`、`archive:order`。字段值类型取 `string`、`number`、`boolean`、`date`、`datetime`、`file`。人物 `uiSchema` 在对应属性上返回 `recordFields`，供详情页生成新增表单。

| 区块 | 属性 IRI | 记录字段 |
|---|---|---|
| 履历信息 | `archive:educationExperience` | `school` 必填，`degree`，`major`，`startDate`，`endDate`，`description` |
| 履历信息 | `archive:workExperience` | `organization` 必填，`title`，`startDate`，`endDate`，`description` |
| 活动轨迹 | `archive:activityTrack` | `occurredAt` 必填，`place`，`description` |
| 快递物流 | `archive:logisticsRecord` | `occurredAt`，`trackingNo`，`company`，`address`，`description` |
| 事件动态 | `archive:eventRecord` | `occurredAt`，`title` 必填，`description` |
| 社交言论 | `archive:socialSpeech` | `occurredAt`，`platform`，`content` 必填 |
| 污点劣迹 | `archive:stainRecord` | `source`，`summary` 必填，`negative`，`occurredAt` |
| 调研报告 | `archive:researchReport` | `title` 必填，`description`，`fileUrl`，`uploadedAt` |
| 经济状况 | `archive:economicRecord` | `title` 必填，`amount`，`occurredAt`，`description` |
| 兴趣爱好 | `archive:interestRecord` | `name` 必填，`description` |
| 高光时刻 | `archive:highlightRecord` | `occurredAt`，`title` 必填，`description` |
| 健康状况 | `archive:healthRecord` | `title` 必填，`description`，`fileUrl`，`uploadedAt` |
| 生物特征 | `archive:biometricRecord` | `title` 必填，`description`，`fileUrl`，`uploadedAt` |
| 手写笔迹 | `archive:handwritingRecord` | `title` 必填，`description`，`fileUrl`，`uploadedAt` |
| 其他信息 | `archive:otherRecord` | `title` 必填，`content` |

日期字段使用 `YYYY-MM-DD`。`occurredAt` 使用 `YYYY-MM-DD` 或 ISO-8601 时间。`negative` 为布尔值，缺省按 `true` 展示为负面记录。`fileUrl` 必须是本系统附件地址。

污点劣迹区块提供「全部 / 负面记录」标签筛选和「污点描述」关键字筛选，只过滤当前可见记录，不改存储。

`record` 属性只在人物详情维护：不进入抽取清单，不出现在列表页的新建表单，管理员也不能在本体管理页新建 `record` 属性或改变其值类型。

### 6.3 关系与通联

关系图谱继续使用现有人物关系：亲属、同事、同学、上下级、其他关联。通联行为继续使用现有通联事件：通话、短信、邮件、即时通讯。本轮不扩展类型和渠道清单。

### 6.4 启动发布

应用启动时，把本规格中的人物本地属性、`record` 字段和人物展示所需注解合并进当前已发布本体并提升版本。管理员后来新增的扩展属性保留。机构属性的标签和分组不被这次合并改写。

本轮仍使用现有本体存储和发布流程。可配置本体文件规格不在本轮实施。

## 7. 读写、叠加与新增

### 7.1 读取

打开人物详情时读取：

- 人物 `uiSchema`
- 现有档案接口返回的 `publicValues`、`privateValues`、`adminPrivateByUser`
- 现有 `GET /api/person-analysis`

### 7.2 叠加

对当前用户自己的私有层：

- 标量属性：私有层有值时，只显示私有值，并标记「私有补充」
- `record` 属性和其他多值属性：私有层有该属性的值时，只显示私有值，并标记「私有补充」
- 私有层没有该属性时，显示公开值

公开值仍保存在公开层。侧栏摘要使用同一套叠加结果。

普通用户看不到他人私有值。`ADMIN` 的他人私有值只出现在页底独立区域。

### 7.3 写入

新增、编辑、上传都先选择公开层或私有层。

- 公开层写入要求 `archive:write`
- 私有层写入当前用户自己的补充，权限沿用现有私有写入
- 保存按属性提交，调用现有 `PUT /api/archives/{iri}` 与 `PUT /api/archives/{iri}/private`
- 一次提交只替换该层该属性的值，其他属性保持不变

头像上传保留，写入层同样可选公开或私有。

### 7.4 详情页新增

原型中带「新增」「上传」「新增/编辑」的区块，本轮都可手工维护：

- 履历、轨迹、物流、事件、言论、污点、报告、经济、爱好、高光、健康、生物特征、手写笔迹、其他信息：写入对应 `record` 属性
- 基本信息和码址：可编辑对应标量属性
- 关系图谱：新增关系，选择已建档人物和现有关系类型
- 通联行为：新增通联，选择已建档对端、现有渠道、发生时间和方向

新增关系和通联走新接口：

- `POST /api/archives/{iri}/relations`，正文含 `peerIri`、`type`、`layer`；上下级另含 `direction`，取 `superior` 或 `subordinate`，表示当前人物是上级还是下级
- `POST /api/archives/{iri}/communications`，正文含 `peerIri`、`channel`、`occurredAt`、`direction`、`layer`；通话可含 `durationSeconds`，其他渠道可含 `size`

手工新增的置信度记为 `1.0`，来源批次记为 `manual`。不能和自己建立关系或通联；同一对端、类型、层和所属用户的关系不重复新增。对端不是已建档人物时拒绝写入，不自动建档。公开层新增关系或通联要求 `archive:write`；私有层写入当前用户私有补充。可见性过滤与现有分析规则相同。

### 7.5 附件

报告、健康、生物特征、手写笔迹通过上传写入 `fileUrl`。上传接口为 `POST /api/archives/{iri}/attachments`，复用现有对象存储，返回 `/api/attachments/{objectId}`。允许 jpeg、png、webp、gif、pdf，单文件不超过 10MB。`GET /api/attachments/{objectId}` 仅在该地址已被某条当前用户可见的人物记录引用时返回文件。

## 8. 关系图谱与通联行为

这两块继续使用现有分析结果，只改放到原型区块：

- 关系人列表和 1 跳关系图
- 通联记录分页
- 频次、时段、主要对端统计

分析失败时，其他区块仍展示，这两块提示失败。

## 9. 异常

| 情况 | 处理 |
|---|---|
| 未登录或 TGT 失效 | `401` |
| 无读取权限 | `403` |
| 当前用户打不开该人物 | `404` |
| 无 `archive:write` 却写入公开层 | 拒绝写入 |
| 未知属性、已停用属性 | 拒绝保存 |
| `record` 缺必填字段、字段类型不符、未知字段 | 拒绝保存，页面提示原因 |
| 附件类型或大小非法、`fileUrl` 不是本系统地址 | 拒绝保存 |
| 关系或通联对端未建档、类型或渠道非法、通联缺时间 | 拒绝新增 |
| 分析接口失败 | 其他区块照常展示，关系 / 通联区提示失败 |
| 本体模式加载失败 | 不回退到写死字段 |

## 10. 测试与验收

自动化：

- 启动合并后，人物模式包含原型本地属性、`record` 字段和既有 Schema.org 人物属性
- 机构模式的标签和分组与本轮开始前一致
- 已有 `schema:identifier`、`schema:telephone`、`schema:name` 等事实仍能在人物详情对应字段显示
- 当前用户私有值覆盖同属性公开值，并出现「私有补充」标记
- 新增 `record` 可分别写入公开层和当前用户私有层
- 非法 `record`、非法附件被拒绝
- 详情页新增关系、通联只接受已建档人物；写入后出现在关系图谱和通联行为中
- 普通用户的叠加结果和分析结果不含他人私有层
- 机构详情接口和页面结构保持现状
- 模式加载失败时，人物详情不渲染写死业务字段

页面改完后，在浏览器核对人物详情三栏、锚点导航、显示空面板、私有标记、新增选层，以及机构详情仍为原布局。
