# 动态本体档案

本地可运行的人物 / 组织机构动态本体档案系统。身份走 `platform-mocks`；抽取、打标、本体建议和审核辅助由后端内置专家在同一进程内完成。

## 访问地址

| 服务 | 地址 |
|---|---|
| 前端 | http://127.0.0.1:5173/dynamicontologyarchive/ |
| 后端 | http://127.0.0.1:8080/DynamicOntologyArchiveService/rest |
| 健康检查 | http://127.0.0.1:8080/DynamicOntologyArchiveService/rest/api/health |
| platform-mocks | http://127.0.0.1:11010 |
| 平台登录页 | http://127.0.0.1:11010/qianxun/login |
| MinIO API | http://127.0.0.1:9000 |
| MinIO 控制台 | http://127.0.0.1:9001 |
| Jena Fuseki | http://127.0.0.1:3030 |
| Fuseki SPARQL | http://127.0.0.1:3030/archive |

前端公共路径为 `/dynamicontologyarchive/`。开发代理把 `/DynamicOntologyArchiveService/rest` 转到 `http://127.0.0.1:8080`。后端基础路径为 `/DynamicOntologyArchiveService/rest`，所有接口都挂在该路径下的 `/api/...`。

## 接口约定

所有业务接口统一使用 `POST`，请求体固定为：

```json
{
  "jsonArg": {},
  "generalArgument": {
    "userId": 11,
    "loginName": "admin",
    "userIp": "127.0.0.1"
  }
}
```

- 业务参数放在 `jsonArg` 中，不再使用 URL 查询参数传递业务参数。
- 用户身份放在 `generalArgument` 中；登录票据 `tgt` 仍通过请求头携带并交给 `platform-mocks` 校验。
- 文件上传使用 JSON，在 `jsonArg` 中传 `fileName`、`contentType`、`contentBase64`；头像、附件和导出文件下载同样返回 Base64。
- 响应统一为 `{"code":0,"data":{},"message":"success"}`；失败时 `code` 为对应错误码，`data` 为 `null`，`message` 说明原因。
- 旧的 REST 路径/方法保留了兼容转换：非 JSON 上传、旧的 GET/PUT/PATCH/DELETE 请求会由后端转换成同一套 `POST` 接口处理。

常用动作路径在原有路径基础上按动作区分，例如：
`/api/persons/create`、`/api/orgs/create`、`/api/archives/{iri}/update`、`/api/tags/create`、`/api/archives/{iri}/tags/add`、`/api/archives/{iri}/tags/remove`、`/api/ontology/properties/update`。

常用页面：

- 登录：`/dynamicontologyarchive/login`
- 人物档案：`/dynamicontologyarchive/persons`（治理入口在本页「治理」按钮展开）
- 机构档案：`/dynamicontologyarchive/orgs`
- 检索：顶栏搜索，或 `/dynamicontologyarchive/search`
- 标签：`/dynamicontologyarchive/tags`
- 导入：`/dynamicontologyarchive/import`
- 审核：`/dynamicontologyarchive/reviews`
- 本体管理：`/dynamicontologyarchive/ontology`
- 导出：人物/机构列表页的「导出」按钮，提交异步任务后下载 CSV

## 测试账号

本地账号密码均为 `123456`。前端登录页可直接选择 mock 用户，请求头携带 `userId`、`loginName`、`tgt`。

| 登录名 | userId | tgt | 角色 |
|---|---|---|---|
| admin | 1 | mock-tgt-admin | ADMIN |
| zhangsan | 2 | mock-tgt-zhangsan | DEV |
| lisi | 3 | mock-tgt-lisi | PM |

## Kubernetes 部署（当前方式）

当前部署在 Docker Desktop 内置 Kubernetes 上：Fuseki、后端、前端、platform-mocks、MinIO 使用 `k8s/local` 清单；PostgreSQL 使用 `6s-postgres` 命名空间中已运行的 `postgres-0` Service。完整的镜像构建、数据库准备、大模型 Secret、数据迁移和访问地址见 [k8s/README.md](k8s/README.md)。

```bash
# 构建镜像；标签需与 k8s/local 清单一致（当前为 20261229-api，详见 k8s/README.md）
docker build -t dynamic-ontology-archive-backend:20261229-api ./backend
docker build -t dynamic-ontology-archive-frontend:20261229-api ./frontend
docker build -t dynamic-ontology-archive-platform-mocks:latest ./platform-mocks

# 集群里还没有 6s-postgres/postgres-0 时先执行
kubectl apply -k k8s/postgres

# 部署应用栈
kubectl apply -k k8s/local
```

本地导入前需要通过 Secret `archive-llm` 设置 `ARCHIVE_LLM_API_KEY`，命令见 `k8s/README.md`。

## Docker Compose（旧版本地开发，可选）

以下命令会在 Docker 里另起 PostgreSQL 和 Fuseki，只用于不依赖 Kubernetes 的本地开发，与上面的 k8s 部署不要同时占用同一组端口。

项目依赖都写在 `docker-compose.yaml`：PostgreSQL、`stain/jena-fuseki`、`platform-mocks`、MinIO、后端、前端。只需 Docker。抽取、打标、本体建议和审核辅助专家已合并进后端，不再有单独的千寻 mock 服务。档案权威存储是 PostgreSQL（主体、对齐键、标签 ACL、任务、审计）和独立 Fuseki 服务中的 TDB2（本体与人物/机构事实）。后端运行时通过 Fuseki 读写语义数据，不再打开内嵌 TDB2 目录作为权威库。

```bash
docker compose -f docker-compose.yaml up -d --build
```

本地导入前必须设置 `ARCHIVE_LLM_API_KEY`；未设置时文件导入失败，提示未配置大模型。

启动后打开 http://127.0.0.1:5173/dynamicontologyarchive/ 。停止：

```bash
docker compose -f docker-compose.yaml down
```

端口可用环境变量覆盖，见 `.env.example`。若本机端口已被占用，先改端口再启动。

## 本地启动（旧版，可选）

需要 Java 21、Maven、Node.js 18+、Docker。人物头像上传到 MinIO，档案中保存 `/api/avatars/{id}`，页面按当前身份鉴权后展示。语义库由独立 Fuseki 提供，本地脚本会用 Docker Compose 拉起它。

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
./scripts/start-local.sh
```

脚本会：

1. 若 `5432` 未被占用，用 Docker Compose 启动 PostgreSQL。
2. 若 Fuseki 数据集 `archive` 未就绪，用 Docker Compose 启动 `stain/jena-fuseki`（默认 `3030`）。
3. 若 `9000` 未被占用，用 Docker Compose 启动 MinIO。
4. 若 `11010` 未被占用，编译并启动 `platform-mocks`；端口已占用时不启动第二份。
5. 启动后端 `8080` 与前端 `5173`。PostgreSQL 或 Fuseki 不可用时后端启动失败。抽取等专家随后端进程启动，不再另起服务。

本地导入前必须设置 `ARCHIVE_LLM_API_KEY`；未设置时文件导入失败，提示未配置大模型。

## 配置项

后端配置见 `backend/src/main/resources/application.yml`。

| 配置键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8080` | 后端端口 |
| `server.servlet.context-path` | `/DynamicOntologyArchiveService/rest` | 后端基础路径 |
| `archive.platform.base-url` | `http://127.0.0.1:11010` | 用户平台地址 |
| `archive.platform.dev-grant-all` | `true` | 本地给已登录用户授予档案功能权限 |
| `spring.datasource.url` | `jdbc:postgresql://127.0.0.1:5432/archive` | PostgreSQL 地址 |
| `archive.data-dir` | `./data` | 上传原文与导出文件目录；启动时若发现旧 JSON 且新库为空会导入一次 |
| `archive.fuseki.url` | `http://127.0.0.1:3030/archive` | Fuseki 数据集地址；后端通过它读写本体和事实。Compose 使用镜像 `stain/jena-fuseki`，管理账号 `admin`，密码默认 `archive`（`FUSEKI_ADMIN_PASSWORD`） |
| `archive.tdb2.path` | `./data/tdb2` | 旧版内嵌 TDB2 目录，仅用于启动时迁移，不再作为运行时权威库 |
| `archive.extract.concurrency` | `2` | 抽取并发 |
| `archive.extract.rate-per-minute` | `60` | 抽取限流 |
| `archive.extract.max-retries` | `1` | 抽取失败重试次数 |
| `archive.tagging.cron` | `0 0 2 * * *` | 增量打标调度 |
| `archive.tagging.threshold` | `0.90` | 自动打标置信度阈值 |
| `archive.tagging.concurrency` | `2` | 打标并发 |
| `archive.tagging.rate-per-minute` | `60` | 打标限流 |
| `archive.tagging.user-id` | `1` | 公开层打标任务身份 |
| `archive.qianxun.base-url` | `local` | 千寻专家位置；`local` 表示在后端进程内运行（默认），也可填外部千寻兼容服务地址 |
| `archive.qianxun.extract-profile` | `extract-expert` | 抽取专家标识；留空时结构化抽取改走大模型 |
| `archive.llm.base-url` | `https://api.deepseek.com` | 抽取大模型地址；内置 `extract-expert` 与结构化回退共用 |
| `archive.llm.model` | `deepseek-flash` | 抽取大模型；可用 `ARCHIVE_LLM_MODEL` 覆盖 |
| `archive.llm.api-key` | 空 | 通过环境变量 `ARCHIVE_LLM_API_KEY` 配置，不要写入仓库。内置 `extract-expert` 与后端结构化回退共用该密钥 |
| `archive.llm.timeout-ms` | `60000` | 抽取大模型超时 |
| `archive.llm.max-tokens` | `16384` | 抽取大模型最大输出 token |
| `archive.qianxun.tag-profile` | `tag-expert` | 标签专家标识 |
| `archive.qianxun.ontology-profile` | `ontology-expert` | 本体建议专家标识 |
| `archive.qianxun.review-profile` | `review-expert` | 审核辅助专家标识 |
| `archive.qianxun.timeout-ms` | `90000` | 外部千寻调用超时；本地模式使用 `archive.llm.timeout-ms` |
| `archive.qianxun.auto-ingest-threshold` | `0.90` | 自动入库置信度阈值 |
| `archive.minio.enabled` | `true` | 是否把人物头像写入 MinIO；测试环境关闭后改用内存对象存储 |
| `archive.minio.endpoint` | `http://127.0.0.1:9000` | MinIO 地址 |
| `archive.minio.access-key` | `archive` | MinIO 访问键 |
| `archive.minio.secret-key` | `archive-secret` | MinIO 密钥 |
| `archive.minio.bucket` | `archive-avatars` | 头像桶名 |

## 数据目录与旧 TDB2 迁移

- Compose 中 Fuseki 使用镜像 `stain/jena-fuseki`，TDB2 数据写到独立卷 `fuseki-data`，路径 `/fuseki/databases/archive`。
- 后端上传原文和导出文件仍在 `archive-data`（容器内 `/data`）。旧版语义数据如果还在 `/data/tdb2` 或本地 `./data/tdb2`，会留在原处，不会被后端当作运行时权威库打开。
- 后端启动时：若 `archive.tdb2.path` 指向的目录里已有 TDB2 文件、Fuseki 数据集为空、且尚未记录 `tdb2-to-fuseki-v1`，就把旧图复制到 Fuseki。旧目录不会被删除。
- 若 Fuseki 已有数据，则跳过复制，避免覆盖现库；旧目录仍保留，需要时可停掉后端后手工核对。
- 迁移失败时启动失败，不会回退到内嵌 TDB2、JSON 或内存权威库。

手工核对或补迁：

```bash
# 确认 Fuseki 可访问
curl -fsS 'http://127.0.0.1:3030/$/ping'

# 启动后端时会自动迁移空的 Fuseki；也可在后端日志中确认 tdb2-to-fuseki-v1
```

## 运行测试

后端测试依赖本机 `platform-mocks`（`11010`）和 Docker（Testcontainers 启动 PostgreSQL 16 与 `stain/jena-fuseki`）。抽取、打标、本体建议和审核辅助专家在后端进程内运行，不需要另起千寻 mock。

`CoreFlowIT` 使用测试内置的假 DeepSeek，不访问外网，也不需要先手动启动假模型。

bash：

```bash
cd backend && mvn test
cd backend && mvn -Dtest=CoreFlowIT test
cd ../frontend && npm test
```

PowerShell：

```powershell
cd backend; mvn test
cd backend; mvn -Dtest=CoreFlowIT test
cd ../frontend; npm test
```

手工验收仍使用真实 `ARCHIVE_LLM_API_KEY`，不要把假服务用于导入测试简历。
