# 动态本体档案

本地可运行的人物 / 组织机构动态本体档案系统。身份走 `platform-mocks`，抽取、打标、本体建议和审核辅助走 `qianxun-mocks`。

## 访问地址

| 服务 | 地址 |
|---|---|
| 前端 | http://127.0.0.1:5173 |
| 后端 | http://127.0.0.1:8080 |
| 健康检查 | http://127.0.0.1:8080/api/health |
| platform-mocks | http://127.0.0.1:11010 |
| 平台登录页 | http://127.0.0.1:11010/qianxun/login |
| qianxun-mocks | http://127.0.0.1:18080 |
| MinIO API | http://127.0.0.1:9000 |
| MinIO 控制台 | http://127.0.0.1:9001 |

前端开发代理把 `/api` 转到 `http://127.0.0.1:8080`。

常用页面：

- 登录：`/login`
- 人物档案：`/persons`（治理入口在本页「治理」按钮展开）
- 机构档案：`/orgs`
- 检索：顶栏搜索，或 `/search`
- 标签：`/tags`
- 导入：`/import`
- 审核：`/reviews`
- 本体管理：`/ontology`
- 导出：人物/机构列表页的「导出」按钮，提交异步任务后下载 CSV

## 测试账号

本地账号密码均为 `123456`。前端登录页可直接选择 mock 用户，请求头携带 `userId`、`loginName`、`tgt`。

| 登录名 | userId | tgt | 角色 |
|---|---|---|---|
| admin | 1 | mock-tgt-admin | ADMIN |
| zhangsan | 2 | mock-tgt-zhangsan | DEV |
| lisi | 3 | mock-tgt-lisi | PM |

## Docker Compose 一键启动

项目依赖都写在 `docker-compose.yaml`：PostgreSQL、`platform-mocks`、`qianxun-mocks`、MinIO、后端、前端。只需 Docker。档案权威存储是 PostgreSQL（主体、对齐键、标签 ACL、任务、审计）和 Jena TDB2（本体与人物/机构事实）。

```bash
docker compose -f docker-compose.yaml up -d --build
```

启动后打开 http://127.0.0.1:5173 。停止：

```bash
docker compose -f docker-compose.yaml down
```

端口可用环境变量覆盖，见 `.env.example`。若本机端口已被占用，先改端口再启动。

## 本地启动

需要 Java 21、Maven、Node.js 18+、Docker。人物头像上传到 MinIO，档案中保存 `/api/avatars/{id}`，页面按当前身份鉴权后展示。

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
./scripts/start-local.sh
```

脚本会：

1. 若 `5432` 未被占用，用 Docker Compose 启动 PostgreSQL。
2. 若 `9000` 未被占用，用 Docker Compose 启动 MinIO。
3. 若 `11010` 未被占用，编译并启动 `platform-mocks`；端口已占用时不启动第二份。
4. 若 `18080` 未被占用，启动 `qianxun-mocks`。
5. 启动后端 `8080` 与前端 `5173`。

## 配置项

后端配置见 `backend/src/main/resources/application.yml`。

| 配置键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8080` | 后端端口 |
| `archive.platform.base-url` | `http://127.0.0.1:11010` | 用户平台地址 |
| `archive.platform.dev-grant-all` | `true` | 本地给已登录用户授予档案功能权限 |
| `spring.datasource.url` | `jdbc:postgresql://127.0.0.1:5432/archive` | PostgreSQL 地址 |
| `archive.data-dir` | `./data` | 上传原文与导出文件目录；启动时若发现旧 JSON 且新库为空会导入一次 |
| `archive.tdb2.path` | `./data/tdb2` | Jena TDB2 路径 |
| `archive.extract.concurrency` | `2` | 抽取并发 |
| `archive.extract.rate-per-minute` | `60` | 抽取限流 |
| `archive.extract.max-retries` | `1` | 抽取失败重试次数 |
| `archive.tagging.cron` | `0 0 2 * * *` | 增量打标调度 |
| `archive.tagging.threshold` | `0.90` | 自动打标置信度阈值 |
| `archive.tagging.concurrency` | `2` | 打标并发 |
| `archive.tagging.rate-per-minute` | `60` | 打标限流 |
| `archive.tagging.user-id` | `1` | 公开层打标任务身份 |
| `archive.qianxun.base-url` | `http://127.0.0.1:18080` | 千寻服务地址 |
| `archive.qianxun.extract-profile` | `extract-expert` | 抽取专家标识；留空或专家不可用时，结构化抽取改走大模型 |
| `archive.llm.base-url` | `https://api.deepseek.com` | 结构化抽取回退大模型地址 |
| `archive.llm.model` | `deepseek-chat` | 结构化抽取回退模型 |
| `archive.llm.api-key` | 空 | 通过环境变量 `ARCHIVE_LLM_API_KEY` 配置，不要写入仓库 |
| `archive.qianxun.tag-profile` | `tag-expert` | 标签专家标识 |
| `archive.qianxun.ontology-profile` | `ontology-expert` | 本体建议专家标识 |
| `archive.qianxun.review-profile` | `review-expert` | 审核辅助专家标识 |
| `archive.qianxun.timeout-ms` | `30000` | 千寻调用超时 |
| `archive.qianxun.auto-ingest-threshold` | `0.90` | 自动入库置信度阈值 |
| `archive.minio.enabled` | `true` | 是否把人物头像写入 MinIO；测试环境关闭后改用内存对象存储 |
| `archive.minio.endpoint` | `http://127.0.0.1:9000` | MinIO 地址 |
| `archive.minio.access-key` | `archive` | MinIO 访问键 |
| `archive.minio.secret-key` | `archive-secret` | MinIO 密钥 |
| `archive.minio.bucket` | `archive-avatars` | 头像桶名 |

## 运行测试

后端测试依赖本机 `platform-mocks`（`11010`）和 Docker（Testcontainers 启动 PostgreSQL 16）。`CoreFlowIT` 的结构化抽取还需要 `qianxun-mocks`（`18080`）。

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"

# 如 18080 空闲：
# (cd qianxun-mocks && npm start)

cd backend && mvn test
cd ../frontend && npm test
```

核心流程集成测试：

```bash
cd backend && mvn -Dtest=CoreFlowIT test
```
