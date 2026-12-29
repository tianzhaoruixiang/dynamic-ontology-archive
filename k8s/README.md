# Kubernetes 部署

本项目当前的部署方式：除 PostgreSQL 复用 `6s-postgres` 命名空间中已运行的实例外，Fuseki、后端、前端、platform-mocks、MinIO 都由本目录的 kustomize 清单部署到 Kubernetes。

## 拓扑

| 资源 | 命名空间 | 说明 |
|---|---|---|
| PostgreSQL | `6s-postgres` | 已运行实例；应用通过 Service `postgres-0` 连接，地址 `postgres-0.6s-postgres.svc.cluster.local:5432`，库名 `archive` |
| Fuseki | `dynamic-ontology-archive` | StatefulSet `fuseki`，镜像 `stain/jena-fuseki`，数据集 `archive`，数据在 PVC `data-fuseki-0` |
| 后端 | `dynamic-ontology-archive` | Deployment `backend`，PVC `archive-data` 保存上传原文和导出文件 |
| 前端 | `dynamic-ontology-archive` | Deployment `frontend`（nginx），把 `/DynamicOntologyArchiveService/rest` 代理到集群内 `backend:8080` |
| platform-mocks | `dynamic-ontology-archive` | Deployment/Service `platform-mocks` |
| MinIO | `dynamic-ontology-archive` | Deployment `minio`，PVC `minio-data` 保存头像桶 `archive-avatars` |

清单目录：

- `k8s/local/`：应用栈，`kubectl apply -k k8s/local`
- `k8s/postgres/`：仅在集群中还没有 `6s-postgres/postgres-0` 时用来创建该 PostgreSQL；已有实例时不要 apply 这个 overlay

## 前置条件

- Docker Desktop 已启用内置 Kubernetes（Settings → Kubernetes → Enable Kubernetes，当前为 kind 模式）
- 当前 kubectl context 为 `docker-desktop`：

  ```bash
  kubectl config use-context docker-desktop
  kubectl get nodes
  ```

- 本机 Docker 可构建镜像；Docker Desktop 会按需把本机 Docker 镜像同步给内置 Kubernetes，所以本地镜像可以直接被 Pod 使用。清单里都使用 `imagePullPolicy: IfNotPresent`。后端/前端清单使用具体版本标签（当前为 `20261229-api`），`platform-mocks` 使用 `latest`。
- 清单使用 Docker Desktop 默认 StorageClass `standard`（local-path）；其他集群请替换为集群自己的 StorageClass。
- 宿主机端口 `5173`、`8080`、`3030`、`11010`、`9000`、`9001` 未被其他进程占用。Docker Desktop 的 LoadBalancer 会把 Service 端口直接发布到 `localhost`。

## 1. 构建镜像

后端/前端镜像标签需要与 `k8s/local/backend.yaml`、`k8s/local/frontend.yaml` 中的 `image` 一致（当前清单为 `20261229-api`）：

```bash
docker build -t dynamic-ontology-archive-backend:20261229-api ./backend
docker build -t dynamic-ontology-archive-frontend:20261229-api ./frontend
docker build -t dynamic-ontology-archive-platform-mocks:latest ./platform-mocks
```

清单使用具体版本标签，是为了避免 kubelet 在同名 `:latest` 镜像更新后继续复用旧镜像。修改代码后递增标签并同步修改清单，见“更新镜像”。

## 2. 准备 PostgreSQL

应用默认连接 `6s-postgres` 命名空间中的 `postgres-0` Service。先确认它已经存在：

```bash
kubectl -n 6s-postgres get statefulset postgres
kubectl -n 6s-postgres get svc postgres-0
```

如果集群里还没有该实例，可以用下面的 overlay 创建（StatefulSet `postgres`，Pod 名 `postgres-0`，Service 名 `postgres-0`，库/用户/密码默认都是 `archive`）：

```bash
kubectl apply -k k8s/postgres
kubectl -n 6s-postgres rollout status statefulset/postgres
```

如果使用集群里已有的其他 PostgreSQL 实例，只需修改 `k8s/local/secret.yaml` 中 `archive-secrets` 的 `ARCHIVE_DB_URL`、`ARCHIVE_DB_USER`、`ARCHIVE_DB_PASSWORD`，不需要 apply `k8s/postgres`。

## 3. 配置大模型密钥

`k8s/local` 里的 `archive-secrets` 只包含本地默认数据库/MinIO/Fuseki 口令，不包含大模型密钥。大模型密钥单独放在 Secret `archive-llm`，后端以 `optional: true` 引用：

```bash
kubectl -n dynamic-ontology-archive create secret generic archive-llm \
  --from-literal=ARCHIVE_LLM_API_KEY="$ARCHIVE_LLM_API_KEY" \
  --dry-run=client -o yaml | kubectl apply -f -
```

也可以复制 `k8s/local/llm-secret.example.yaml` 为 `k8s/local/llm-secret.yaml`，填入密钥后 `kubectl apply -f k8s/local/llm-secret.yaml`。**不要提交带密钥的 Secret。** 未配置时后端仍能启动，但文件导入会失败并提示未配置大模型。

## 4. 部署应用栈

```bash
kubectl apply -k k8s/local
kubectl -n dynamic-ontology-archive rollout status deployment/backend
kubectl -n dynamic-ontology-archive rollout status deployment/frontend
kubectl -n dynamic-ontology-archive get pod,svc,pvc
```

访问地址（Docker Desktop LoadBalancer 发布到 localhost，端口保持与原来一致）：

| 服务 | 地址 |
|---|---|
| 前端 | http://127.0.0.1:5173/dynamicontologyarchive/ |
| 后端 | http://127.0.0.1:8080/DynamicOntologyArchiveService/rest |
| 健康检查 | http://127.0.0.1:8080/DynamicOntologyArchiveService/rest/api/health |
| platform-mocks | http://127.0.0.1:11010 |
| Fuseki | http://127.0.0.1:3030/archive |
| MinIO API | http://127.0.0.1:9000 |
| MinIO 控制台 | http://127.0.0.1:9001 |

Fuseki 管理账号 `admin`，密码取 `archive-secrets` 的 `FUSEKI_ADMIN_PASSWORD`（本地默认 `archive`）。

PostgreSQL 只通过集群内 Service 暴露，宿主机需要直连时用端口转发：

```bash
kubectl -n 6s-postgres port-forward svc/postgres-0 5432:5432
# 另一个终端：psql -h 127.0.0.1 -p 5432 -U archive -d archive
```

## 数据迁移

本次切换时已经把 Docker Compose 卷中的数据迁入集群：

- PostgreSQL：从 Compose 的 `archive` 库 `pg_dump` 后恢复到 `6s-postgres` 中的 PostgreSQL
- Fuseki：从 Compose Fuseki 导出 N-Quads，再 `POST /archive/data` 导入 k8s Fuseki 的 `archive` 数据集
- 后端数据：`archive-data` 卷（上传原文、导出文件）复制到 PVC `archive-data`
- MinIO：`minio-data` 卷复制到 PVC `minio-data`

当前集群中这些数据已经迁移完成。如果要在干净集群上重做迁移，可按下面的顺序执行（Compose 栈需先停掉，避免占用端口）：

```bash
# 1) PostgreSQL 导出与恢复
docker compose -f docker-compose.yaml up -d postgres
docker exec dynamic-ontology-archive-postgres-1 \
  pg_dump -U archive -d archive --no-owner --no-privileges -f /tmp/archive.sql
docker cp dynamic-ontology-archive-postgres-1:/tmp/archive.sql ./archive.sql
kubectl cp ./archive.sql 6s-postgres/postgres-0:/tmp/archive.sql
kubectl -n 6s-postgres exec postgres-0 -- psql -U archive -d archive -f /tmp/archive.sql

# 2) Fuseki 导出与导入
docker compose -f docker-compose.yaml up -d fuseki
curl -fsS -u admin:archive -H 'Accept: application/n-quads' \
  http://127.0.0.1:3030/archive/data -o ./fuseki.nq
kubectl apply -k k8s/local
# 等待 k8s Fuseki 就绪并暴露到 localhost:3030 后：
curl -fsS -u admin:archive -H 'Content-Type: application/n-quads' \
  --data-binary @./fuseki.nq http://127.0.0.1:3030/archive/data

# 3) archive-data / minio-data 卷
# 停掉 backend/minio 的 Pod 后，用临时 Pod 挂载对应 PVC，将卷内容解包到 /data。
```

## 更新镜像

每次发布使用新的版本标签构建，并更新 Deployment 的 image；不要只重启 Pod 复用旧标签：

```bash
TAG=20261230-1
docker build -t dynamic-ontology-archive-backend:$TAG ./backend
docker build -t dynamic-ontology-archive-frontend:$TAG ./frontend
docker build -t dynamic-ontology-archive-platform-mocks:$TAG ./platform-mocks
kubectl -n dynamic-ontology-archive set image deployment/backend backend=dynamic-ontology-archive-backend:$TAG
kubectl -n dynamic-ontology-archive set image deployment/frontend frontend=dynamic-ontology-archive-frontend:$TAG
kubectl -n dynamic-ontology-archive set image deployment/platform-mocks platform-mocks=dynamic-ontology-archive-platform-mocks:$TAG
kubectl -n dynamic-ontology-archive rollout status deployment/backend
```

同时把 `k8s/local/backend.yaml`、`frontend.yaml`、`platform-mocks.yaml` 里的 `image` 改成同一个 `TAG`，避免下次 `kubectl apply -k k8s/local` 回退到旧镜像。

如果只改了后端代码，可以只重建并更新 `deployment/backend`。

## 卸载

只删除应用栈，保留 PostgreSQL（它在 `6s-postgres` 命名空间）：

```bash
kubectl delete -k k8s/local
```

注意：`delete -k` 会删除 PVC（`archive-data`、`minio-data`、`data-fuseki-0`），需要保留数据时先备份或只删除 Deployment/StatefulSet/Service。
