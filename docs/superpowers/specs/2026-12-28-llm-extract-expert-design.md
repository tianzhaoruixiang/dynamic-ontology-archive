# 本地抽取专家改为 DeepSeek 智能化本体抽取设计

日期：2026-12-28  
状态：待用户审阅  
范围：把本地 `qianxun-mocks` 的 `extract-expert` 从正则抽取改为调用 DeepSeek，按当前档案本体抽取人物、机构、关系与通联  
前置规格：`docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`、`docs/superpowers/specs/2026-12-27-extract-proposed-ontology-properties-design.md`、`docs/superpowers/specs/2026-12-27-person-relation-communication-analysis-design.md`

## 1. 目标

本地导入不再把标题词抽成人名，也不再只返回邮箱和电话。`extract-expert` 读取材料正文和后端下发的已发布本体清单，调用 DeepSeek 做智能化抽取，并按现有专家 JSON 合同返回结果。后端继续负责对齐、融合、置信度门槛、审核和入库。

未配置 DeepSeek 密钥时，抽取直接失败，不回退到正则抽取。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 模型 | DeepSeek，OpenAI 兼容接口 |
| 实现路径 | 改造 `qianxun-mocks` 的 `extract-expert`，由它调用 DeepSeek |
| 无密钥 | 直接失败，提示未配置大模型 |
| 正则回退 | 运行时取消 |
| 后端职责 | 不改对齐、融合、审核、入库主流程 |
| 其他专家 | `tag-expert`、`ontology-expert`、`review-expert` 仍走现有 mock |
| 密钥 | 只通过环境变量提供，不写入仓库 |

## 3. 范围

包含：

- `extract-expert` 调用 DeepSeek 完成结构化和非结构化抽取
- DOCX 正文抽取后送入模型
- 按已发布属性、关系类型、通联渠道约束输出
- 无密钥、超时、空响应、非 JSON 的失败处理
- Compose 与本地启动把 `ARCHIVE_LLM_*` 传给 mock
- 后端调用千寻的超时覆盖大模型耗时
- mock 单测使用本地假 DeepSeek
- `CoreFlowIT` 改为可重复的假 DeepSeek，不绑外网

不包含：

- 改打标、本体建议、审核辅助专家
- 后端绕过千寻专家、直接改走 `FallbackExtractExpert`
- 抽取专家直接写档案或发布本体
- 取消现有对齐键、自动入库阈值或审核流
- 把真实 API 密钥写入代码、镜像或文档示例值

## 4. 架构与数据流

本地仍由 `qianxun-mocks` 对外提供 `extract-expert`。后端协议保持不变：先上传文件，再提交抽取请求，请求中带已发布属性、`relationTypes`、`communicationChannels`，非结构化材料另带 `fileId` 与 `fileName`。

```text
导入页 / API
  → 后端 ExtractService
    → 上传材料到 qianxun-mocks
    → 调用 extract-expert
      → mock 读取 fileId 对应正文，或读取结构化 records
      → 组装本体提示词
      → 调用 DeepSeek /chat/completions
      → 校验并返回专家 JSON
    → 后端按现有规则对齐、自动入库或进入审核
```

DeepSeek 不能按千寻 `fileId` 读文件。mock 必须先把文件转成正文，再把正文放进模型提示词。

职责：

- `qianxun-mocks`：保存上传文件、抽取正文、组装提示词、调用 DeepSeek、返回专家 JSON
- 后端：身份对齐、融合、审核、档案写入、头像抽取
- DeepSeek：只根据原文和本体清单抽取，不写档案
- 其他三个专家：保持现有 mock 行为

## 5. 正文读取

- `.docx`：读取 `word/document.xml`，去掉标签后得到正文
- 其他文本类文件：按 UTF-8 读取
- 结构化导入：使用请求中的 `records`
- 找不到 `fileId`、正文为空：抽取失败，不调用模型凑结果

头像仍由后端从 DOCX `word/media/` 抽取，不交给 DeepSeek。

## 6. 抽取合同

专家只返回 JSON 对象，字段必须包含：

- `persons`
- `organizations`
- `relations`
- `personRelations`
- `communications`
- `unaligned`

`proposedProperties` 可选。缺省数组按空数组处理。

`persons` 与 `organizations` 的每个元素必须是实体对象，属性放在 `properties` 数组中。`properties` 每项包含 `iri`、`value`、`confidence`、`evidence`。已知属性的 `iri` 来自本次请求的已发布属性列表。

`relations` 每项包含 `personIndex`、`organizationIndex`、`property`、`confidence`，下标从 0 开始。`property` 使用关系属性 IRI，例如 `https://schema.org/worksFor`。

`personRelations` 每项包含 `fromPersonIndex`、`toPersonIndex`、`fromIdentity`、`toIdentity`、`type`、`confidence`、`evidence`。`type` 必须来自本次请求的 `relationTypes`，当前为 `family`、`colleague`、`classmate`、`superior`、`associate`。身份对象可含 `identifier`、`email`、`telephone`。

`communications` 每项包含 `subjectPersonIndex`、`peerPersonIndex`、`subjectIdentity`、`peerIdentity`、`channel`、`occurredAt`、`direction`、`durationSeconds`、`size`、`confidence`、`evidence`。`channel` 必须来自本次请求的 `communicationChannels`，当前为 `call`、`sms`、`email`、`im`。

抽取规则：

1. 姓名取材料中的真实人名，例如「林启年」。不得把「个人简历」「补充材料」「基本信息」等标题当作姓名。
2. 覆盖原文出现的已发布人物 / 机构属性，包括证件号、邮箱、电话、出生日期、地址、教育、任职及机构身份键。
3. 机构名取真实机构名称，不得把「任职机构」或前后缀粘连短语当作机构名。
4. 只抽取原文出现的事实，不编造证件号、关系或通联。
5. 已经对齐的字段不再放入 `unaligned`。
6. 模型若返回 Markdown 代码块，mock 先去掉围栏再解析 JSON。
7. 返回内容必须能被解析为 JSON 对象；否则本次抽取失败。对象缺少上述数组字段时，mock 补成空数组后再返回。`persons` 或 `organizations` 若不是实体数组，也按抽取失败处理。

提示词必须带上本次请求中的属性清单、关系类型和通联渠道，并要求模型只输出 JSON。当前 DeepSeek 模型默认开启 thinking，抽取请求必须发送 `thinking: { "type": "disabled" }`。

真实模型输出与现有入库规则不完全一致，后端保留以下必要适配，且不降低自动入库阈值：

- 对象属性值非法时跳过该属性，不把整个人物送审。现有测试：`organizationNameInObjectPropertyDoesNotBlockPersonIngest`。
- 裸本地属性名映射到 `https://schema.org/` 或档案本体 IRI。现有测试：`extractedValueForRecordPropertyAutoIngests`、`schemaOrgPrefixedRecordIriAutoIngests`、`organizationNameInObjectPropertyDoesNotBlockPersonIngest`。
- 记录属性的字符串值会被收成记录对象。现有测试：`extractedValueForRecordPropertyAutoIngests`。
- 第二次导入合并多值属性，而不是整段替换。现有测试：`secondImportKeepsExistingMultiValuedJobTitle`。
- 记录属性仍受 `0.90` 置信度门槛约束；低于阈值必须进入审核，不得自动入库。

## 7. 配置

`qianxun-mocks` 读取：

| 变量 | 默认值 | 含义 |
|---|---|---|
| `ARCHIVE_LLM_BASE_URL` | `https://api.deepseek.com` | DeepSeek 兼容地址 |
| `ARCHIVE_LLM_MODEL` | `deepseek-flash` | 模型名；`deepseek-chat` 已于 2026-07-24 退役，可用环境变量覆盖 |
| `ARCHIVE_LLM_API_KEY` | 空 | 密钥；为空则抽取失败 |
| `ARCHIVE_LLM_TIMEOUT_MS` | `60000` | 调用 DeepSeek 的超时 |

后端：

| 变量 | 新默认值 | 含义 |
|---|---|---|
| `archive.qianxun.timeout-ms` | `90000` | 调用千寻专家的超时，必须高于 `ARCHIVE_LLM_TIMEOUT_MS`（默认 `60000`） |

Compose 把 `ARCHIVE_LLM_BASE_URL`、`ARCHIVE_LLM_MODEL`、`ARCHIVE_LLM_API_KEY`、`ARCHIVE_LLM_TIMEOUT_MS` 传给 `qianxun-mocks`。后端原有 `ARCHIVE_LLM_*` 保留，供结构化回退路径继续使用；本地默认仍启用 `extract-expert`，因此正常导入走 mock 中的 DeepSeek 抽取。

`.env.example` 与 README 补充 mock 侧密钥配置说明。示例中的密钥保持为空。

## 8. 失败处理

| 情况 | 处理 |
|---|---|
| 未配置 `ARCHIVE_LLM_API_KEY` | `extract-expert` 返回错误，提示未配置大模型 |
| DeepSeek 超时、HTTP 失败、空内容 | 本次抽取失败 |
| 返回非 JSON，或人物 / 机构不是实体数组 | 本次抽取失败 |
| 返回 JSON 对象但缺少某个数组字段 | mock 补成空数组后返回 |
| 找不到上传文件或正文为空 | 本次抽取失败 |
| 打标 / 本体建议 / 审核辅助 | 不受本次改动影响 |
| 正则抽取 | 运行时不再使用 |

失败信息通过现有千寻调用错误传到导入批次，不自动改写入库。后端读取 mock 错误体，批次进度和导入任务列表在失败数大于 0 时展示失败原因，包括「未配置大模型」。

## 9. 测试

- 为 `qianxun-mocks` 增加自动化测试，启动本地假 DeepSeek，不访问外网。
- 覆盖：结构化抽取、DOCX / 文本非结构化抽取、提示词包含本体清单和正文、姓名不是标题词、返回关系与通联字段、无密钥失败、非 JSON 失败。
- 后端现有单测继续桩掉千寻 HTTP，不依赖真实密钥。
- `CoreFlowIT` 不访问真实 DeepSeek。仓库提供可随测试启动的假 DeepSeek，并把 `qianxun-mocks` 的 `ARCHIVE_LLM_BASE_URL` 指向该假服务；README 写明这一启动方式。
- 手工验收使用 `doc/智能导入测试简历/`：显示名为真实姓名；01 与 02 按身份键融合；06 保持独立；证件号、任职、关系和通联不再整批缺失。手工验收需要真实 `ARCHIVE_LLM_API_KEY`。

## 10. 验收

1. 配置真实 DeepSeek 密钥后，导入测试简历能抽出真实姓名、邮箱、电话，以及原文中的证件号等已发布属性。
2. 人物关系与通联按合同返回，不再固定为空数组。
3. 01 与 02 抽出的姓名都是「林启年」，因此融合后显示名保持「林启年」，不会被标题「补充材料」覆盖。
4. 06 与北京林启年保持为不同人物。
5. 未配置密钥时，文件导入失败，并提示未配置大模型。
6. 自动化测试在无外网、无真实密钥时仍可通过假 DeepSeek 跑通。
7. 打标、本体建议、审核辅助行为与改前一致。
