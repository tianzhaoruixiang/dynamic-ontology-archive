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

前端开发代理把 `/api` 转到 `http://127.0.0.1:8080`。

常用页面：

- 登录：`/login`
- 人物档案：`/persons`
- 机构档案：`/orgs`
- 检索：`/search`
- 标签：`/tags`
- 导入：`/import`
- 审核：`/reviews`
- 本体管理：`/ontology`

## 测试账号

本地账号密码均为 `123456`。前端登录页可直接选择 mock 用户，请求头携带 `userId`、`loginName`、`tgt`。

| 登录名 | userId | tgt | 角色 |
|---|---|---|---|
| admin | 1 | mock-tgt-admin | ADMIN |
| zhangsan | 2 | mock-tgt-zhangsan | DEV |
| lisi | 3 | mock-tgt-lisi | PM |

## 本地启动

需要 Java 21、Maven、Node.js 18+。

```bash
export JAVA_HOME=/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
./scripts/start-local.sh
```

脚本会：

1. 若 `11010` 未被占用，编译并启动 `platform-mocks`；端口已占用时不启动第二份。
2. 若 `18080` 未被占用，启动 `qianxun-mocks`。
3. 启动后端 `8080` 与前端 `5173`。

## 配置项

后端配置见 `backend/src/main/resources/application.yml`。

| 配置键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8080` | 后端端口 |
| `archive.platform.base-url` | `http://127.0.0.1:11010` | 用户平台地址 |
| `archive.platform.dev-grant-all` | `true` | 本地给已登录用户授予档案功能权限 |
| `archive.storage` | `file` | 运行时存储；测试使用 `memory` |
| `archive.data-dir` | `./data` | 本地数据目录 |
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
| `archive.qianxun.extract-profile` | `extract-expert` | 抽取专家标识 |
| `archive.qianxun.tag-profile` | `tag-expert` | 标签专家标识 |
| `archive.qianxun.ontology-profile` | `ontology-expert` | 本体建议专家标识 |
| `archive.qianxun.review-profile` | `review-expert` | 审核辅助专家标识 |
| `archive.qianxun.timeout-ms` | `30000` | 千寻调用超时 |
| `archive.qianxun.auto-ingest-threshold` | `0.90` | 自动入库置信度阈值 |

## 运行测试

后端测试依赖本机 `platform-mocks`（`11010`）。`CoreFlowIT` 的结构化抽取还需要 `qianxun-mocks`（`18080`）。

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
