# SQL 人物机构导入与人物本体补齐设计

日期：2026-12-29  
状态：已确认并实现  
范围：导入 Navicat 风格人物档案 SQL 转储，按列映射生成人物和机构档案；补齐人物本体；SQL 通道跳过大模型并做批处理  
前置规格：

- `docs/superpowers/specs/2026-12-26-person-dynamic-ontology-archive-design.md`
- `docs/superpowers/specs/2026-12-27-person-dossier-prototype-alignment-design.md`
- `docs/superpowers/specs/2026-12-27-person-relation-communication-analysis-design.md`

样本：`tbl_basic_archive_person.sql`，表 `tbl_basic_archive_person`，146 列，1000 条 `INSERT`。

## 1. 目标

系统支持上传与样本同类的 `.sql` 文件，解析其中的人物行，形成人物档案和机构档案。人物详情能看到样本中的业务字段。SQL 导入不调用抽取专家，1000 行样本的导入速度明显高于逐条大模型抽取。

现有 CSV / Excel 结构化导入和非结构化文件导入保持原路径。

## 2. 已确认约束

| 项 | 结论 |
|---|---|
| 导入路径 | 解析 `INSERT`，按列直接映射，不走大模型 |
| SQL 执行 | 上传的 SQL 不在任何数据库中执行 |
| 机构 | 按规范化名称创建或复用，并挂人物就读 / 任职关系 |
| 建档 | 有显示名即可新建人物 |
| 姓名 + 出生日期 | 只作判断依据，不能单独自动合并 |
| 同名同生日且无码址命中 | 进入审核 |
| 关系人 | 真实姓名且能唯一对齐到已有人物才写关系；否则写入备注，不新建人物 |
| 本体 | 样本中有业务含义的人物字段都补进本体；系统列不入库 |
| 写入层 | 沿用导入页选择的公开层或私有补充层 |
| 权限 | 沿用 `archive:import` / `archive:write` |

## 3. 范围

包含：

- 导入页 SQL 上传入口和任务列表展示
- Navicat / MySQL 风格人物转储解析
- 人物本体补齐、记录字段补齐、人物页分组展示
- 人物、机构映射、对齐、审核、分层、溯源
- SQL 批次的流式解析、批内缓存和批量写入
- 解析、映射、对齐、导入页单测，以及用缩小样本做的导入验收

不包含：

- 执行 `DROP` / `CREATE` / `INSERT` 到 PostgreSQL、Doris 或 Fuseki
- 通用任意 SQL、存储过程、多表 JOIN 还原
- 改 CSV / Excel / 非结构化材料的大模型抽取合同
- 按 `label_ids` 还原外部标签库
- 下载样本中的外部头像、照片、附件 URL 到本地对象存储
- 因关系人自动新建人物

## 4. 架构

| 单元 | 职责 |
|---|---|
| 导入页 | 选择 `.sql`、写入层；提交后展示批次进度 |
| `POST /api/extract/sql` | 接收 SQL 文件，创建导入批次 |
| `SqlDumpParser` | 流式读取转储，产出列名和行值；忽略非 `INSERT` 语句 |
| `PersonSqlMapper` | 把一行映射为人物事实、履历记录、机构名、关系人候选、标签名 |
| 人物本体 | 发布 SQL 样本所需的人物属性和记录字段 |
| 现有对齐 / 审核 / 档案写入 | SQL 批次复用，不另做一套可见性规则 |

数据流：

1. 用户上传 `.sql`，后端保存原文并创建批次。
2. 解析器确认存在人物档案表的 `INSERT`。缺少 `chinese_name` / `full_name` / `english_name` 这些显示名来源列时，整批失败。
3. 逐行映射。单行失败不影响后续行。
4. 先处理本批机构名称，创建或复用机构。
5. 再按码址、姓名和出生日期对齐人物并写入。
6. 最后写人物与机构关系、可对齐的人物关系，以及可读标签。

## 5. SQL 解析

接受：

- `INSERT INTO \`tbl_basic_archive_person\` VALUES (...);`
- `INSERT INTO tbl_basic_archive_person (col, ...) VALUES (...);`
- 字符串、`NULL`、数字、布尔、JSON 文本、数组文本

忽略：

- `SET`、`DROP TABLE`、`CREATE TABLE`、索引、注释、`FOREIGN_KEY_CHECKS`

拒绝整批：

- 文件不是 SQL 转储
- 没有任何可识别的人物 `INSERT`
- `INSERT` 列集合无法对应人物档案字段，且也没有可用的 `CREATE TABLE` 列顺序

字符串按 SQL 规则处理转义引号和反斜杠。样本中的 `NULL`、`'[\"]'` 数组、`'[{...}]'` JSON 都要能还原。

解析按行流式进行，不把 1000 行全部展开成中间 CSV 再导入。

## 6. 显示名与对齐

### 6.1 显示名

`schema:name` 取值顺序：

1. `chinese_name`
2. `full_name`
3. `english_name`

三者都空，该行失败，不建档。

- `english_name` → `schema:additionalName`
- `full_name`（与显示名不同时）、`alias`、`former_name` → `schema:alternateName`

### 6.2 码址

人物对齐综合使用这些码址，不因命中第一个键就停止：

- 身份证 `id_card` → `schema:identifier`
- 护照、回乡证、台胞证、驾驶证 → 对应证件属性
- 邮箱 `email`
- 手机、固话、MSISDN → `schema:telephone`
- 微信及其他社交账号

全部命中指向同一人且唯一，才挂到已有人物。码址冲突或多候选进入审核。

### 6.3 姓名与出生日期

姓名加出生日期只用于判断，不单独自动合并。

没有码址命中时：

- 有显示名，且库中和本批次都没有「同显示名且同出生日期」的人物：新建人物
- 有显示名，但已存在同显示名且同出生日期的人物：进入审核
- 有显示名但没有出生日期：可以新建；仅姓名相同不自动合并

仅 `schema:name` 或 `schema:alternateName` 相同，不自动合并。

## 7. 机构

从这些值抽出机构名：

- `college`
- `organization`
- `service_organization`
- 教育经历 `school`
- 工作经历、政治履历 `organization`
- 教育经历 `prechina_unit`

规则：

- 名称去掉首尾空白后精确匹配
- 已有同名机构则复用，否则新建机构档案
- SQL 导入中的机构没有税号、LEI 时，按名称对齐；这是本通道的明确规则，不改变其他导入对机构强键的要求
- `department`、履历中的部门写入人物任职信息，不单独建机构
- 人物与学校写就读；与任职单位、服务组织、来华前单位写任职或所属
- 同一批次内同名机构只创建一次

## 8. 关系人、标签、溯源

`relation_person`：

- `person_name` 为空，或为「未披露姓名」「未提供姓名」「未明确」，或明显是「某某母亲」这类称谓而不是姓名：不建人物、不写边，原文并入人物备注
- 姓名可用时，按第 6 节人物对齐规则查找已有人物
- 唯一命中才写关系。`relation_type` / `relation_name` 能对应亲属、同事、同学、上下级时用对应类型，否则用其他关联
- 对不上已有人物：不新建关系人，原文并入备注

标签：

- `business_tags`、`crowd` 中的可读名称导入为标签，可见性沿用现有默认规则
- `crowd` 同时写入人物属性「所属群体」，便于详情展示
- `label_ids` 只有数字、没有名称，跳过

溯源：

- 来源文档为上传的 SQL 文件名
- 原文片段至少包含行号、源 `id`、显示名，以及该字段原值
- 导入人和时间取提交用户和批次时间

## 9. 人物本体补齐

已有属性继续使用，不新建同义属性。例如邮箱仍用 `schema:email`，电话仍用 `schema:telephone`，微信仍用 `archive:wechatAccount`。

### 9.1 已有属性映射

| 源列 | 目标 |
|---|---|
| `chinese_name` / `full_name` / `english_name` | 显示名、英文名、别名，见 6.1 |
| `gender` | `schema:gender` |
| `birthday` | `schema:birthDate` |
| `nationality` | `schema:nationality` |
| `address` | `schema:address` |
| `position` | `schema:jobTitle` |
| `organization` | `schema:worksFor`，并生成机构 |
| `college` | `schema:alumniOf`，并生成机构 |
| `email` | `schema:email` |
| `mobile_number` / `phone_number` / `user_msisdn` | `schema:telephone` |
| `id_card` | `schema:identifier` |
| `wechat_account` | `archive:wechatAccount` |
| `web_site` / `home_website` | `schema:url` |
| `wiki` | `schema:sameAs` |
| `introduction` | `schema:description` |
| `remark` | `archive:remark` |
| `education` | `archive:highestEducation` |
| `marriage` | `archive:maritalStatus` |
| `belief` | `archive:religion` |
| `other_work_gripper` | `archive:otherWorkLeverage` |
| `education_experience` | `archive:educationExperience` |
| `work_experience` | `archive:workExperience` |
| `interest` | `archive:interestRecord` |
| `highlight_moment` | `archive:highlightRecord` |
| `misdeed` | `archive:stainRecord` |
| `health_condition` / `drug_allergy` | `archive:healthRecord` |
| `fingerprint` / `iris` / `vocalprint` / `other_biological_feature` / `body_characteristic` | `archive:biometricRecord` |
| `financial_situation` / `car` / `house` / `stock` / `benefit_transfer` / `assets_source` | `archive:economicRecord` |
| `other_basic_info` / `other_business_info` / `other_info` / `custom_fields` | `archive:otherRecord` |

多值列拆成多条值。空值、空数组、空 JSON 不写。

### 9.2 新增人物属性

以下源列在当前本体中没有对应属性，本次新增本地属性，显示名用样本注释中的中文名：

`birthplace`、`political_party`、`political_stand`、`office_address`、`crowd`、`department`、`home_visa`、`passport`、`facebook_account`、`facebook_username`、`industry`、`x_account`、`x_username`、`telegram_account`、`telegram_username`、`ins_account`、`ins_username`、`wechat_username`、`whatsapp_account`、`whatsapp_username`、`linkedin_account`、`youtube_account`、`character`、`weakness`、`skill`、`blood_type`、`present_country`、`present_region`、`political_status`、`business_source_channel`、`service_organization`、`management_department`、`sensitive_experience`、`security_risk`、`permission_info`、`former_name`、`nation`、`race`、`sex_orientation`、`death_date`、`birth_country`、`origin_place`、`household_address`、`native_language`、`proficient_languages`、`joinparty_date`、`leaveparty_date`、`height`、`poeple_weight`、`constellation`、`subject`、`occupation`、`career_rank`、`career_title`、`military_service_status`、`military_rank`、`is_confidential_personnel`、`security_clearance_level`、`is_hasve_children`、`number_of_children`、`is_disabled`、`duty`、`anti_china_activites`、`special_hobbit`、`other_code_info`、`mtp`、`drive_license`、`fax`、`active_regions`、`china_related_views`、`china_related_events`、`visit_year`、`leader_level`、`visit_country`、`exit_entry_info`、`visa_type`、`source`、`entered_by`、`source_department`、`attachment`、`avatar`、`photo`、`account_info`。

`account_info` 若能拆出账号类型和账号值，同时写入对应社交账号属性。`avatar`、`photo`、`attachment` 先保存 URL 文本，不在本次下载文件。

### 9.3 记录字段补齐

教育经历增加：来华日期、留学生类别、来华前单位。  
工作经历增加：部门。  
新增政治履历记录，字段与工作经历相同：单位、部门、职务、开始日期、结束日期、说明。

### 9.4 不入库列

`id`、`domain`、`sound_name`、`label_ids`、`create_user_id`、`create_time`、`update_time`、`_search`、`secondary_sort`、`behavior_score`、`source_id`。

源 `id` 只写入溯源，不作为档案 IRI。

### 9.5 页面

新增属性进入人物详情对应分组：基本信息、码址信息、履历信息、经济状况、健康状况、生物特征、其他信息。码址组展示各类证件、电话和社交账号。页面继续由本体模式生成，不为单个 SQL 列写死表单。

## 10. 导入页

在「结构化记录」「非结构化文件」之外增加「SQL 文件」：

- 接受 `.sql`
- 说明：只解析人物 `INSERT`，不执行上传的 SQL
- 提交后立即返回批次号
- 任务列表显示文件名、成功、失败、待审核、失败原因
- 失败项沿用现有重试

## 11. 性能

- SQL 批次不调用抽取专家，也不调用 DeepSeek
- 流式解析，按批映射和写入
- 批内缓存：人物码址、显示名加出生日期、机构名称
- 机构和人物写入走批量接口，避免每条事实单独提交事务
- 现有 CSV / Excel 导入可复用同一套批内缓存和批量写入；不改变其是否调用抽取专家的现有行为

验收速度：在本地开发环境导入样本 1000 行时，任务能在不依赖外网大模型的情况下完成，并持续更新进度。不以大模型抽取耗时作为该通道的时限。

## 12. 失败处理

| 情形 | 处理 |
|---|---|
| 非 SQL 或无法识别人物 `INSERT` | 整批失败 |
| 单行 SQL 语法损坏 | 该行失败，继续后续行 |
| 缺少显示名 | 该行失败 |
| JSON / 数组无法解析 | 该字段跳过并记入该行警告；若该行再无其他有效字段且无显示名，则失败 |
| 同名同生日需人工确认 | 该行进入审核 |
| 码址冲突 | 该行进入审核 |

## 13. 测试

- 解析样本风格 `INSERT`，含 `NULL`、转义 JSON、数组
- 忽略 `DROP TABLE` / `CREATE TABLE`，且测试库不被这些语句改动
- 显示名回退顺序
- 身份证、护照、手机、邮箱参与对齐
- 同名同生日且无码址进入审核
- 有显示名、无冲突时新建人物
- 学校和单位生成机构，同名复用
- 不可用关系人姓名不新建人物
- 系统列不出现在档案事实中
- 导入页可提交 `.sql`
- 缩小后的样本导入后，人物详情能看到姓名、生日、学校、护照或手机

## 14. 验收

1. 上传样本 SQL 后，任务列表出现该文件批次。
2. 导入完成后，人物列表能看到样本中的中文名。
3. 打开「金罗香」详情，能看到出生日期、学校、护照号、手机号。
4. 机构列表能看到「沈阳航空航天大学」等由样本生成的机构。
5. 同名同生日且无码址的冲突行出现在审核中。
6. 整个 SQL 批次不调用抽取专家。
