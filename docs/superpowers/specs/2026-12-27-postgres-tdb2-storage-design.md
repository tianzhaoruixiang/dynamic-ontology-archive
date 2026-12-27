# PostgreSQL 与 Jena TDB2 存储接入设计

日期：2026-12-27  
状态：待用户评审  
范围：把当前 JSON / 内存权威存储切换为规格中的混合存储  
前置规格：`docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`

## 1. 目标

按已确认的第一期规格，把档案系统的权威存储接到：

- PostgreSQL：标签 ACL、私有层归属、任务、审核、审计、原文索引、主体 IRI 与对齐键
- Jena TDB2：本体、人物与组织机构事实、标签断言、溯源

本轮交付后，运行时和全部后端测试都使用真实 PostgreSQL 与 TDB2。列表和检索改为按 IRI、对齐键和可见标签查库。Elasticsearch 千万级检索投影放到下一轮。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 本轮范围 | 接入 PostgreSQL + Jena TDB2；检索按 IRI / 对齐键查库 |
| 下一轮 | Elasticsearch 检索投影 |
| 运行时 | 只使用 PostgreSQL + TDB2，不以 memory / file 作为权威存储 |
| 后端测试 | 全部走真实 PostgreSQL 与 TDB2，不再保留内存权威实现 |
| 旧数据 | 启动时若发现旧文件且新库为空，自动导入一次 |
| 接入方式 | 抽出 PostgreSQL 仓库与 TDB2 语义库，业务服务只走这两套接口 |
| 测试库 | Testcontainers 启动 PostgreSQL；每个测试开始前清空业务表，并使用独立 TDB2 临时目录 |

## 3. 权威划分

| 存储 | 内容 |
|---|---|
| 平台 | 用户、部门、角色、功能权限 |
| PostgreSQL | 主体 IRI 与业务主键、对齐键、私有层归属、标签定义与 ACL、抽取 / 导出 / 打标任务、审核队列、审计、原文索引、迁移标记 |
| Jena TDB2 | 本体草稿与已发布版本、人物与机构事实、`archive:taggedWith` 断言、事实溯源 |
| 对象存储 / 文件 | 人物头像继续走 MinIO；导入原文继续落盘，库内只保留索引 |
| 本轮检索 | PostgreSQL 过滤分页 + 按 IRI 读取公开列表字段 |
| 下一轮检索 | Elasticsearch 投影 |

详情按主体 IRI 读取 TDB2。禁止用全库 SPARQL 承担列表和检索。

## 4. 图与分区

沿用前置规格 5.5：

- 本体图：`https://archive.local/graph/ontology/{version}`
- 草稿本体图：`https://archive.local/graph/ontology/draft`
- 人物事实按 `schema:Person` IRI 分区存放
- 组织机构事实按 `schema:Organization` IRI 分区存放
- 事实携带 `layer` 与 `ownerUserId`
- 不为每个用户创建独立全库命名图

公开层：`layer=public`，`ownerUserId` 为空。  
私有补充层：`layer=private`，`ownerUserId` 为导入者平台 `userId`。

## 5. 组件

业务服务保留现有对外 API、权限和可见性规则。内部改为调用存储接口。

| 组件 | 职责 |
|---|---|
| `PostgresArchiveRepository` | 主体、对齐键、私有层归属 |
| `PostgresTagRepository` | 标签定义、授权、抑制名单 |
| `PostgresTaskRepository` | 抽取批次 / 任务 / 审核、导出任务、打标运行记录 |
| `PostgresAuditRepository` | 档案与标签审计 |
| `Tdb2OntologyStore` | 本体草稿、已发布版本、发布快照 |
| `Tdb2FactStore` | 按主体 IRI 读写事实和 `taggedWith` |
| `JsonToHybridMigrator` | 旧 JSON / Turtle 一次性导入 |

`ArchiveService`、`TagService`、`ExtractService`、`OntologyService`、`SearchService`、`ExportService`、`TaggingJob` 改为依赖上述组件。删除把 `archives.json`、`tags.json`、`search.json`、`extract.json` 当作权威库的读写路径。

## 6. PostgreSQL 表

在现有 `schema.sql` 上扩展。schema 语句必须可重复执行（`IF NOT EXISTS`），启动时执行。

- `archive_subject(iri, subject_type, display_name, created_by, created_at, updated_at)`
- `archive_private_owner(iri, owner_user_id)`
- `archive_alignment_key(subject_type, key_iri, key_value, iri)`  
  人物键：`schema:identifier`、`schema:email`、`schema:telephone`  
  机构键：`schema:leiCode`、`schema:taxID`、`schema:duns`、`schema:identifier`  
  `(subject_type, key_iri, key_value)` 建索引；同一键对应多个 IRI 时视为对齐冲突
- `archive_tag(id, name, owner_user_id, auto)`
- `archive_tag_grant(tag_id, principal_type, principal_id)`
- `archive_tag_suppression(archive_iri, tag_id, layer, owner_user_id)`
- `archive_extract_batch`、`archive_extract_task`、`archive_extract_item`、`archive_extract_review`
- `archive_source_document(id, batch_id, owner_user_id, object_key, sha256, content_type)`
- `archive_export_job`
- `archive_tagging_run`
- `archive_audit(id, kind, operator_user_id, target_user_id, subject_iri, created_at, payload)`
- `archive_schema_migration(id, applied_at)`

对齐查找只走 `archive_alignment_key`，不扫描 TDB2 全库。

## 7. TDB2 事实模型

每条档案事实写成带溯源的断言，至少包含：

- 主体 IRI
- 属性 IRI
- 值
- `layer`
- `ownerUserId`（私有层）
- 来源批次或写入者（有则写）

标签断言使用 `archive:taggedWith`，并带同样的 `layer` 与 `ownerUserId`。标签名称、授权仍以 PostgreSQL 为准。

按主体 IRI 打开对应分区读取。普通用户只取该主体公开事实和本人私有事实。`ADMIN` 打开详情时读取该主体全部私有补充，并按来源 `userId` 分组。

## 8. 写入流

1. 校验已发布本体、权限和可见性。
2. 在 TDB2 写入或替换该主体分区的事实 / 标签断言。
3. TDB2 成功后，更新 PostgreSQL 中的主体、显示名、对齐键、私有层归属、任务状态和审计。
4. 任一步失败：撤销本批 TDB2 写入，任务标记失败，不留下半生效数据。

跨库顺序与前置规格 8.4 一致：业务库中的任务状态在 Jena 写入结果确定后更新。

本体发布：先把新版本写入 TDB2 本体图并做现有 Openllet TBox 检查；检查失败则版本不切换。发布成功后再更新当前版本指针。

## 9. 读取流

- 详情：PostgreSQL 判断主体是否存在，以及当前用户是否看得到公开层或自己的私有层；再按 IRI 读 TDB2，按现有可见性规则组装。对当前用户完全不可见时仍返回 404。
- 对齐：按 PostgreSQL 对齐键索引查找。
- 列表 / 检索：先在 PostgreSQL 按类型、名称 / 对齐键、可见标签过滤并分页，再按 IRI 补公开列表字段。默认每页 20 条，最大 100 条。
- 全文检索、可检索属性的千万级投影留给 Elasticsearch 下一轮。本轮名称检索使用 PostgreSQL 中的 `display_name` 与对齐键精确 / 前缀匹配，不把 TDB2 当检索引擎。

## 10. 迁移

启动顺序：

1. 连接 PostgreSQL，执行 schema。
2. 打开 TDB2。
3. 若 `archive_schema_migration` 尚无 `json-import-v1`，且 `archive.storage` 旧数据目录中存在 `archives.json`、`tags.json`、`extract.json` 或 `ontology/`，且 `archive_subject` 为空，则导入一次。
4. 导入成功后写入 `json-import-v1`。之后只读写 PostgreSQL 和 TDB2。
5. 旧 JSON / Turtle 文件保留，不再作为权威库。

导入失败则启动失败，不写迁移标记，避免半导入后继续对外服务。

导入映射：

- `archives.json` 的主体、事实、审计 → `archive_subject` / 对齐键 / 私有层归属 / TDB2 事实 / `archive_audit`
- `tags.json` 的标签、授权、打标、抑制、审计 → PostgreSQL 标签表 + TDB2 `taggedWith`
- `extract.json` 与上传目录 → 任务表与原文索引
- `ontology/` 已发布快照与当前版本 → TDB2 本体图

## 11. 运行与配置

- `docker-compose.yaml` 增加 PostgreSQL 16，库名 / 用户与现有 `application.yml` 对齐：`archive` / `archive`。
- 后端依赖 PostgreSQL 健康后再启动。
- 去掉 Spring JDBC 自动配置排除；`spring.sql.init.mode` 改为启动执行 schema。
- `archive.tdb2.path` 成为真实 TDB2 目录，默认 `./data/tdb2`。
- 本地启动脚本在 `5432` 空闲时用 Compose 拉起 PostgreSQL。
- PostgreSQL 或 TDB2 不可用时进程启动失败，接口不回退到 JSON 或内存。

测试配置：

- Testcontainers 提供 PostgreSQL JDBC URL。同一测试 JVM 复用一个 PostgreSQL 容器。
- 每个测试开始前清空业务表，并使用独立 TDB2 临时目录，避免用例互相污染。
- 现有依赖 `inMemory()` / `loadDefault()` 的后端测试改为真库夹具。
- 前端测试保持现状。
- 后端测试仍依赖本机 `platform-mocks`（`11010`）；`CoreFlowIT` 仍依赖 `qianxun-mocks`（`18080`）。

## 12. 错误处理

| 情况 | 行为 |
|---|---|
| PostgreSQL 或 TDB2 不可用 | 启动失败；运行中请求返回 500 信封 |
| TDB2 写入失败 | 不更新 PostgreSQL 任务为成功；返回失败 |
| PostgreSQL 更新失败 | 回滚本批 TDB2 写入，任务标记失败 |
| 对齐键冲突 | 进入审核，不自动合并 |
| 迁移失败 | 启动失败，不写 `json-import-v1` |
| 当前用户对主体完全不可见 | 继续返回 404 |

## 13. 测试

后端测试覆盖：

- 档案公开 / 私有分层与可见性
- 按对齐键查找人物和机构
- 标签 ACL 与私有层标签可见性
- 抽取批次、任务、审核在重启后仍在
- 管理员查看他人私有层写入审计
- 本体发布后重启仍加载已发布版本
- 旧 JSON 一次性导入
- 跨库写入失败后无半生效事实

验收时重启后端，先前写入的档案、标签、任务和已发布本体仍可读取。

## 14. 本轮不做

- Elasticsearch 投影与千万级检索
- Redis 或独立任务队列
- 把导入原文迁到 MinIO（头像仍走 MinIO）
- 普通用户直接 SPARQL
- 对千万实例做全库 OWL 推理
- 保留 memory / file 作为可切换权威存储

## 15. 成功标准

1. 本地与 Compose 启动后，后端连接 PostgreSQL 和 TDB2，不再把 JSON 文件当作权威库。
2. 创建、编辑、导入、打标、审核后的数据在进程重启后仍在。
3. 详情按 IRI 读取 TDB2；对齐按 PostgreSQL 索引查找。
4. 可见性、分页、审核、审计行为与当前 API 保持一致。
5. 全部后端测试在真实 PostgreSQL + TDB2 上通过。
6. 存在旧 JSON 且新库为空时，启动后能读到导入后的档案和本体。
