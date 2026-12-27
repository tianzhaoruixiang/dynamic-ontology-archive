# 可配置本体文件设计

日期：2026-12-27  
状态：待确认  
范围：把业务本体从 Java 常量中移出，改为运行目录中的 Turtle 文件；发布结果写回该文件，并保留历史版本  
前置规格：

- `docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`
- `docs/superpowers/specs/2026-12-27-person-relation-communication-analysis-design.md`
- `docs/superpowers/specs/2026-12-27-extract-proposed-ontology-properties-design.md`

## 1. 目标

业务本体改为可灵活配置的文件。Java 只保留加载、校验、发布、查询和页面模式生成，不再写死类、属性、关系类型、通联渠道、对齐键、反向属性、展示名或同义属性名。

运行目录中的 `ontology.ttl` 是可编辑的当前本体文件。管理页发布成功后写回该文件。启动时若文件与 Fuseki 中当前已发布本体不一致，以本地 `ontology.ttl` 为准重新发布。每次成功发布都保留历史版本。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| Java 词表 | 不写死任何业务本体内容 |
| 文件格式 | Turtle / OWL |
| 文件位置 | 运行数据目录 `archive.data-dir`，默认 `./data/ontology.ttl` |
| 首次导入后 | 管理页仍可增改属性并发布 |
| 发布写回 | 成功发布后把已发布本体写回 `ontology.ttl` |
| 启动一致性 | 文件与库不一致时，以本地 `ontology.ttl` 为准重新发布 |
| 运行中改文件 | 不自动生效；重启或管理页手动重新加载后生效 |
| 删除已有值属性 | 允许覆盖；旧事实保留，详情只读，不能再写入 |
| 历史版本 | 记录并保留；本轮不做管理页浏览或回滚 |

## 3. 范围

包含：

- 用一份 Turtle 描述当前全部业务本体
- 启动时按文件与已发布本体的差异决定是否重发布
- 管理页发布、手动从文件重新加载
- 发布成功后写回 `ontology.ttl`，并追加版本文件
- 抽取、对齐、审核、分析、详情渲染改为读取已发布模型
- 去掉 Java 中的业务本体常量

不包含：

- 管理页浏览或回滚历史版本
- 监视文件变化后的自动热加载
- 把存储内部图名、`archive:Fact`、`archive:TagAssertion` 改成可配置项
- 本轮新增多余主体类型的产品流程；文件可以声明主体类，但页面入口仍按已发布主体类生成现有人物/机构能力

## 4. 文件与目录

运行数据目录由现有 `archive.data-dir` 决定。

| 路径 | 用途 |
|---|---|
| `{data-dir}/ontology.ttl` | 当前本体文件，可手工编辑 |
| `{data-dir}/ontology/versions/{version}.ttl` | 历史发布快照，只追加不改写 |

仓库保留模板 `backend/src/main/resources/ontology/schemaorg-core.ttl`，只作为首次复制源，不是运行时权威。

升级规则：

1. 若 `{data-dir}/ontology.ttl` 已存在，直接使用该文件。
2. 若文件不存在，但 Fuseki 已有已发布本体，把当前已发布本体导出为 `ontology.ttl`，避免用模板覆盖线上已发布结果。
3. 若文件和已发布本体都不存在，把模板复制为 `ontology.ttl`，再发布为版本 `1`。

## 5. 文件内容

`ontology.ttl` 必须包含当前系统用到的全部业务本体：

- 主体类，以及该类是否作为档案主体
- 属性定义：IRI、显示名、说明、值类型、适用主体、分组、排序、详情/列表/检索展示、是否必填、是否停用
- 对象属性反向映射，使用 `owl:inverseOf`
- 对齐键，使用 `archive:alignmentKey` 和 `archive:alignmentOrder`
- 角色标记：显示名属性、头像属性
- 人物关系类、关系类型个体、显示名、是否有向
- 通联事件类、渠道个体、显示名
- 人与机构任职关系属性，供抽取识别

模板在现有 `schemaorg-core.ttl` 上补齐上述标记。当前 Java 中的这些内容必须迁入模板：

- `Person` / `Organization` 主体类型
- Schema.org 核心属性与本地扩展属性
- `AnalysisCatalog.defaults()` 中的关系类型和通联渠道
- 人物对齐键 `identifier`、`email`、`telephone`
- 机构对齐键 `leiCode`、`taxID`、`duns`、`identifier`
- 反向属性 `worksFor`/`employee`、`alumniOf`/`alumni`、`affiliation`/`member`
- 显示名属性 `schema:name`
- 头像属性 `schema:image`
- 抽取任职关系 `worksFor`、`alumniOf`、`affiliation`
- Schema.org 同义本地名拒绝列表：改为“文件中已声明的属性本地名不得再被本地扩展属性占用”

有向关系用 `archive:directed true` 标记。当前模板中仅上下级为有向。分析页对有向关系的方向文案读取该标记：当前人物是正向起点时显示配置中的正向角色名，否则显示反向角色名。模板为上下级提供 `archive:forwardLabel "下级"`、`archive:reverseLabel "上级"`。

加载器允许的值类型仍是系统能力：`string`、`number`、`date`、`boolean`、`object`、`url`。这是存储和表单机制，不是业务词表。

## 6. 架构

新增 `OntologyFileStore`，只负责：

- 定位 `ontology.ttl` 和版本目录
- 读取 Turtle
- 原子写回 `ontology.ttl`
- 追加 `{version}.ttl`

`OntologyService` 继续管理草稿、发布、一致性和 `uiSchema`。它通过已发布模型回答：

- 有哪些主体类
- 某属性是否存在、是否停用、值类型是什么
- 显示名、头像、对齐键
- 反向属性
- 关系类型、通联渠道及其显示名和是否有向

`ExtractService`、`ArchiveService`、`RelationService`、`CommunicationService`、`PersonAnalysisService`、`SearchService`、`PostgresArchiveRepository`、`ProposedPropertyService` 不再保存上述词表，一律查询 `OntologyService`。

`AnalysisCatalog` 改为从已发布模型构造，删除 `defaults()` 中的固定条目。

前端关系类型、通联渠道、主体类型显示名从后端已发布目录读取，不在页面写死业务词表。现有 `/persons`、`/orgs` 路由可保留，但页面标题和类型判断改为使用已发布主体类配置。

## 7. 数据流

### 7.1 启动

1. 按第 4 节准备 `ontology.ttl`。
2. 读取文件。解析失败则启动失败。
3. 读取 Fuseki 当前已发布本体。
4. 若库中没有已发布本体，按文件发布版本 `1`。
5. 若库中已有已发布本体，将文件模型与已发布模型做 RDF 同构比较。比较前先按第 8 节把“文件缺失但档案已有值”的属性补成停用属性。
6. 同构则继续使用当前版本，不新增版本。
7. 不同构则以文件为准发布新版本。
8. 发布成功后写回 `ontology.ttl`，并追加版本文件。

启动时文件非法、一致性失败，或写回失败：服务启动失败，已发布本体和历史版本保持原样。若当时还没有任何已发布本体，服务不得带着空本体对外提供档案接口。

### 7.2 管理页发布

1. 校验草稿。
2. 一致性检查失败则发布失败，草稿回到当前已发布模型。
3. 生成下一版本号，写入 Fuseki 版本图和 current 图。
4. 追加 `{data-dir}/ontology/versions/{version}.ttl`。
5. 原子写回 `{data-dir}/ontology.ttl`。
6. 任一步失败：回滚到上一版已发布本体，不留下新的当前版本。

写回 Turtle 时允许重排前缀和语句顺序，不保留手工注释。

### 7.3 手动从文件重新加载

管理页提供“从文件重新加载”。权限为 `ontology:manage`。

1. 读取当前 `ontology.ttl`。
2. 按第 8 节处理缺失但已有档案值的属性。
3. 校验并做一致性检查。
4. 若结果与当前已发布本体同构，返回未变更，不新增版本。
5. 否则按第 7.2 节发布并写回。

服务运行期间直接修改 `ontology.ttl` 不会自动生效。

## 8. 覆盖与兼容

手动重新加载或启动按文件重发布时：

- 文件中删除、且档案中没有任何事实的属性，可以从新版本中消失。
- 文件中删除、但档案中已有事实的属性，自动补回并标记 `archive:deprecated true`。详情只读展示旧值，编辑页不再提供写入。
- 属性 IRI 保持稳定。文件修改 IRI 视为删除旧属性并新增新属性。
- 已有档案事实的属性不能改值类型。文件若这样修改，发布失败。
- 关系类型或通联渠道若仍被已有关系边或通联事件使用，文件删除该项时发布失败，避免分析目录与存量数据脱节。

本地扩展属性 IRI 仍必须使用文件中声明的本地命名空间。当前模板命名空间是 `https://archive.local/ontology/archive#`。该命名空间本身也写在文件前缀中，Java 通过已发布模型读取，不把它当作业务词表常量。

## 9. 管理页

本体管理页在现有能力之外增加：

- 当前版本号
- `ontology.ttl` 的实际路径
- “从文件重新加载”按钮

本轮不提供历史版本列表、对比或回滚。需要回看时，直接打开 `{data-dir}/ontology/versions/{version}.ttl`。

新增接口：

- `GET /api/ontology/current`：返回 `version`、`path`
- `POST /api/ontology/reload`：从文件重新加载并在需要时发布

两个接口都要求 `ontology:manage`。

## 10. 错误处理

| 情况 | 结果 |
|---|---|
| 文件缺失且无法从模板或已发布本体生成 | 启动失败 |
| Turtle 无法解析 | 启动失败，或重新加载返回 400 |
| 缺少显示名、主体类等必要标记 | 发布失败 |
| OWL 一致性失败 | 发布失败，保持上一版 |
| 已有值属性被改值类型 | 发布失败 |
| 仍被使用的关系类型或渠道被删除 | 发布失败 |
| Fuseki 写入失败 | 发布失败，文件和版本不变 |
| 版本文件或 `ontology.ttl` 写回失败 | 回滚到上一版已发布本体 |
| 文件与当前已发布本体同构 | 不新增版本 |

## 11. 测试

后端：

- 空数据目录首次启动会复制模板并发布版本 `1`
- 已有发布本体但缺少 `ontology.ttl` 时，导出当前已发布本体，不拿模板覆盖
- 修改 `ontology.ttl` 后重启，会按文件发布新版本
- 文件与已发布本体同构时，重启不新增版本
- 管理页发布后，Fuseki、`ontology.ttl`、`versions/{version}.ttl` 一致
- 从文件重新加载会在内容变化时新增版本
- 删除已有档案值的属性后重载，详情仍能只读看到旧值
- 坏文件、一致性失败、值类型冲突时，当前版本和历史版本不变
- 抽取对齐、关系写入、通联写入、人物分析都从已发布模型读取目录，不再依赖 Java 默认词表

前端：

- 本体管理页展示版本号和文件路径
- 点击“从文件重新加载”后刷新当前模式
- 人物详情中的关系类型和通联渠道显示名来自接口目录

回归：

- 现有人物/机构建档、导入、审核、检索、导出、关系分析和通联分析继续可用

## 12. 验收

1. Java 主代码中不再出现人物/机构属性清单、关系类型、通联渠道、对齐键、反向属性、显示名属性和头像属性这些业务本体常量。
2. 首次启动生成 `{data-dir}/ontology.ttl`，并发布版本 `1`。
3. 管理页发布后，文件、库和版本快照一致，版本号递增。
4. 修改运行目录中的 `ontology.ttl` 后重启，若与库不一致，按文件发布新版本。
5. 文件删除已有档案值的属性后重新加载，旧值仍只读可见。
6. 发布失败时，当前 `ontology.ttl` 和历史版本都不变。
7. 不改前端业务字段代码，仅通过本体文件或管理页发布，档案页就能按新模式展示属性。
