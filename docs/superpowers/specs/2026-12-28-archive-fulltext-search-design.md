# 档案全文检索设计

日期：2026-12-28  
状态：待评审  
范围：在现有 PostgreSQL 上为档案文本提供子串全文检索；不引入新数据库  
前置规格：

- `docs/superpowers/specs/2026-12-27-postgres-tdb2-storage-design.md`
- `docs/superpowers/specs/2026-12-28-person-list-prototype-alignment-design.md`

## 1. 目标

`/api/search` 的关键词 `q` 能命中档案中的全部文本，包括当前 `searchable=false` 的详情字段和结构化记录。匹配方式保持子串包含。公开/私有可见性保持现状。

不引入 Elasticsearch、独立检索库或新的数据库服务。Fuseki 继续作为事实权威库。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 检索范围 | 档案全部文本，不只 `searchable` 属性 |
| 匹配方式 | 子串包含，不区分大小写 |
| 存储 | 只用现有 PostgreSQL，启用 `pg_trgm` |
| 接口 | `/api/search` 的参数、分页、标签、筛选、分面保持现状 |
| 属性筛选 | `filters` 仍只允许 `searchable=true` 的属性 |
| 材料正文 | 导入材料和源文件正文这次不纳入 |
| 关联信息 | 标签名、关系、通联这次不纳入关键词检索 |

## 3. 范围

包含：

- PostgreSQL 检索投影表和 trigram 索引
- 档案写入、删除、启动时的投影同步
- `q` 走投影查询，并按当前用户可见性过滤
- 结构化记录拆成字段文本
- 自动化测试

不包含：

- 导入材料、附件文件正文
- 按相关度排序、高亮、分词检索
- 改人物列表、机构列表或综合检索的页面布局
- 更换 PostgreSQL 镜像，或安装 `zhparser` / `pg_jieba`

## 4. 架构

Fuseki 保存人物/机构事实。PostgreSQL 新增 `archive_search_chunk`，作为只读检索投影。

| 单元 | 职责 |
|---|---|
| 文本抽取 | 把一条事实转成可检索文本；跳过 URL、附件和对象 IRI |
| 检索投影 | 在 PostgreSQL 中保存归一化文本，并用 `pg_trgm` 做子串索引 |
| 检索服务 | `q` 非空时先取候选 IRI，再做现有可见性、标签、关联、筛选和分面 |
| 档案存储 | 事实仍写入 Fuseki；投影失败不得假装检索已更新 |

混合存储模式下，关键词检索以 PostgreSQL 投影为准。内存/文件模式下没有 PostgreSQL，检索服务用同一套文本抽取规则在内存中做子串匹配，保证无库路径结果一致。

## 5. 表结构

```sql
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE IF NOT EXISTS archive_search_chunk (
  id BIGSERIAL PRIMARY KEY,
  iri TEXT NOT NULL,
  subject_type TEXT NOT NULL,
  property_iri TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  text TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_search_chunk_iri
  ON archive_search_chunk (iri);

CREATE INDEX IF NOT EXISTS idx_search_chunk_text_trgm
  ON archive_search_chunk USING GIN (text gin_trgm_ops);
```

`text` 入库前去掉首尾空白并转成小写。`layer` 只取 `public` 或 `private`。公开层的 `owner_user_id` 为空。

`HybridStore.clearBusinessData()` 把 `archive_search_chunk` 列入清理表。

## 6. 文本抽取

对每条事实：

- 字符串、数字、日期、布尔：转成文本后各成一行。
- 多值属性：每个值一行。
- `record`：每个记录值一行，只拼接其中的 `string`、`number`、`date`、`datetime`、`boolean` 字段，字段之间用空格分开。
- 不入库：`url`、`file`、`object`，以及 `/api/attachments/...`、`/api/avatars/...`、`https://archive.local/id/` 开头的 IRI。
- 本体未声明或已弃用、但档案里仍有文本的属性，只要值是文本就入库。
- 空文本不入库。

属性类型优先看当前已发布本体。本体没有该属性时，按值本身判断：Map 按记录字段文本拼接，标量按文本，IRI/URL/附件路径丢弃。

## 7. 同步

- 服务启动时全量重建投影。
- 档案事实变化后，`SearchService.refreshAll()` 重建内存文档，并清空后重写 `archive_search_chunk`。
- 删除档案时删除该 IRI 的全部投影行。全量重写已经覆盖删除，单条删除作为同一刷新中的结果保留。
- 标签变化只刷新内存中的标签归属，不重写投影。`SearchConfig` 里标签变更不再走会重写投影的全量档案刷新；内存检索文档中的标签列表仍要更新。
- 投影刷新失败时，这次检索刷新失败，避免内存文档和 PostgreSQL 投影长期不一致。
- 启用扩展或建表失败时，后端启动失败。

当前规模下全量重写投影可以接受。这次不做按 IRI 的增量更新。

## 8. 查询

`q` 为空时，继续用现有列表逻辑，不查投影表。

`q` 非空时：

1. 将关键词按现有规则归一化。
2. 转义 `\`、`%`、`_`。
3. 在 PostgreSQL 取候选 IRI：

```sql
SELECT DISTINCT iri
FROM archive_search_chunk
WHERE subject_type = ?
  AND text LIKE '%' || ? || '%' ESCAPE '\'
  AND (
    layer = 'public'
    OR (layer = 'private' AND (? = TRUE OR owner_user_id = ?))
  )
```

管理员第三个绑定参数为 true，普通用户为 false，第四个参数为当前 `userId`。

4. 只对候选 IRI 做现有档案可见性、标签、关联、属性筛选和人物分面。
5. 关键词匹配不再读取 `searchable`。`filters` 仍只允许 `searchable=true` 的属性，并继续使用子串匹配。
6. 列表结果仍只返回公开值和可见显示名，不把他人私有原文写进列表。

人物分面继续只看公开层，与现有分面规则一致。私有文本可以让档案因 `q` 被召回，但不能改变分面计数所依据的公开值。

现有按显示名和对齐键的 `LIKE` 预过滤不再作为 `q` 的候选来源。

## 9. 错误处理

| 情况 | 行为 |
|---|---|
| `pg_trgm` 或建表失败 | 启动失败 |
| 投影重写失败 | 检索刷新失败，接口返回错误 |
| 关键词为空 | 不访问投影表 |
| 无命中 | 返回空列表，总数为 0 |
| 关键词含通配符 | 按字面匹配 |

## 10. 测试

- 当前 `searchable=false` 的字段能被 `q` 命中，例如地址。
- 教育经历中的学校名能被 `q` 命中。
- 他人私有电话、私有备注对普通用户不可搜，对本人和管理员可搜。
- 关键词含 `%` 时按字面匹配。
- 重新打开混合存储后仍能按投影检索。
- 现有标签、分面、权限用例保持通过。

## 11. 验收

- 不新增数据库服务或容器。
- 综合检索和列表关键词能搜到详情中的非 `searchable` 文本。
- 普通用户搜不到他人私有文本。
- 现有 `/api/search` 调用方无需改参数。
