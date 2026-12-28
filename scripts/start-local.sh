#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEFAULT_JAVA_HOME="/Users/zhaotianxiang/Library/Java/JavaVirtualMachines/ms-21.0.8/Contents/Home"
if [[ -z "${JAVA_HOME:-}" ]]; then
  JAVA_HOME="$DEFAULT_JAVA_HOME"
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
  echo "Java 21 is required. JAVA_HOME=$JAVA_HOME is not usable." >&2
  exit 1
fi

JAVA_VERSION="$("$JAVA_HOME/bin/java" -version 2>&1 | head -n 1)"
if [[ "$JAVA_VERSION" != *"21."* ]]; then
  echo "Java 21 is required, found: $JAVA_VERSION" >&2
  exit 1
fi

LOG_DIR="${TMPDIR:-/tmp}/dynamic-ontology-archive"
mkdir -p "$LOG_DIR"
PIDS=()

port_taken() {
  local port="$1"
  if command -v lsof >/dev/null 2>&1; then
    lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1
    return $?
  fi
  nc -z 127.0.0.1 "$port" >/dev/null 2>&1
}

wait_http() {
  local url="$1"
  local name="$2"
  local i
  for i in $(seq 1 60); do
    if curl -fsS "$url" >/dev/null 2>&1; then
      echo "$name is ready: $url"
      return 0
    fi
    sleep 1
  done
  echo "$name did not become ready: $url" >&2
  return 1
}

kill_tree() {
  local root="$1"
  local signal="${2:-TERM}"
  local child
  if [[ -z "$root" ]]; then
    return 0
  fi
  for child in $(pgrep -P "$root" 2>/dev/null || true); do
    kill_tree "$child" "$signal"
  done
  kill "-$signal" "$root" >/dev/null 2>&1 || true
}

cleanup() {
  local pid
  trap - EXIT INT TERM
  for pid in "${PIDS[@]:-}"; do
    kill_tree "$pid" TERM
    kill -TERM -- "-$pid" >/dev/null 2>&1 || true
  done
  sleep 1
  for pid in "${PIDS[@]:-}"; do
    kill_tree "$pid" KILL
    kill -KILL -- "-$pid" >/dev/null 2>&1 || true
  done
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

start_postgres() {
  if ! command -v docker >/dev/null 2>&1; then
    echo "docker is required to start PostgreSQL" >&2
    return 1
  fi
  if port_taken 5432; then
    echo "postgres already listening on 5432; skip starting a second instance"
    return 0
  fi
  echo "starting postgres on 5432"
  docker compose -f "$ROOT/docker-compose.yaml" up -d postgres
  local i
  for i in $(seq 1 60); do
    if docker compose -f "$ROOT/docker-compose.yaml" exec -T postgres pg_isready -U archive -d archive >/dev/null 2>&1; then
      echo "postgres is ready"
      return 0
    fi
    sleep 1
  done
  echo "postgres did not become ready" >&2
  return 1
}

start_fuseki() {
  if ! command -v docker >/dev/null 2>&1; then
    echo "docker is required to start Jena Fuseki" >&2
    return 1
  fi
  local fuseki_port="${FUSEKI_PORT:-3030}"
  if curl -fsS "http://127.0.0.1:${fuseki_port}/archive/sparql?query=ASK%20%7B%7D" >/dev/null 2>&1; then
    echo "fuseki already listening on ${fuseki_port}; skip starting a second instance"
    export ARCHIVE_FUSEKI_URL="http://127.0.0.1:${fuseki_port}/archive"
    return 0
  fi
  if port_taken "$fuseki_port"; then
    echo "port ${fuseki_port} is taken but Fuseki dataset ping failed" >&2
    return 1
  fi
  echo "starting fuseki on ${fuseki_port}"
  FUSEKI_PORT="$fuseki_port" docker compose -f "$ROOT/docker-compose.yaml" up -d fuseki
  wait_http "http://127.0.0.1:${fuseki_port}/archive/sparql?query=ASK%20%7B%7D" "fuseki"
  export ARCHIVE_FUSEKI_URL="http://127.0.0.1:${fuseki_port}/archive"
}

start_minio() {
  if ! command -v docker >/dev/null 2>&1; then
    echo "docker is required to start MinIO for avatar storage" >&2
    return 1
  fi
  if port_taken 9000 && curl -fsS "http://127.0.0.1:9000/minio/health/live" >/dev/null 2>&1; then
    echo "minio already listening on 9000; skip starting a second instance"
    echo "if avatar upload fails, set archive.minio.access-key/secret-key to that MinIO account"
    return 0
  fi
  local api_port=9000
  local console_port=9001
  if port_taken 9000; then
    api_port=19000
    console_port=19001
  fi
  echo "starting minio on ${api_port}"
  MINIO_API_PORT="$api_port" MINIO_CONSOLE_PORT="$console_port" \
    docker compose -f "$ROOT/docker-compose.yaml" up -d minio
  export ARCHIVE_MINIO_ENDPOINT="http://127.0.0.1:${api_port}"
  wait_http "http://127.0.0.1:${api_port}/minio/health/live" "minio"
}

start_platform_mocks() {
  if port_taken 11010; then
    echo "platform-mocks already listening on 11010; skip starting a second instance"
    return 0
  fi
  echo "starting platform-mocks on 11010"
  mkdir -p "$ROOT/platform-mocks/out"
  set -m
  (
    cd "$ROOT/platform-mocks"
    javac -encoding UTF-8 -d out src/mock/PlatformMockServer.java
    exec java -cp out mock.PlatformMockServer 11010 data/users.json
  ) >"$LOG_DIR/platform-mocks.log" 2>&1 &
  PIDS+=("$!")
  set +m
  wait_http "http://127.0.0.1:11010/qianxun/login" "platform-mocks"
}

start_qianxun_mocks() {
  if port_taken 18080; then
    echo "qianxun-mocks already listening on 18080; skip starting a second instance"
    return 0
  fi
  echo "starting qianxun-mocks on 18080"
  if [[ ! -d "$ROOT/qianxun-mocks/node_modules" ]]; then
    (cd "$ROOT/qianxun-mocks" && npm install)
  fi
  set -m
  (
    cd "$ROOT/qianxun-mocks"
    if [[ -f "$ROOT/.env.local" ]]; then
      set -a
      # shellcheck disable=SC1091
      source "$ROOT/.env.local"
      set +a
    fi
    exec npm start
  ) >"$LOG_DIR/qianxun-mocks.log" 2>&1 &
  PIDS+=("$!")
  set +m
  wait_http "http://127.0.0.1:18080/QianXunService/v1/models" "qianxun-mocks"
}

start_backend() {
  if port_taken 8080; then
    echo "backend already listening on 8080; skip starting a second instance"
    return 0
  fi
  echo "starting backend on 8080 with Java 21"
  set -m
  (
    cd "$ROOT/backend"
    if [[ -f "$ROOT/.env.local" ]]; then
      set -a
      # shellcheck disable=SC1091
      source "$ROOT/.env.local"
      set +a
    fi
    if [[ -n "${ARCHIVE_MINIO_ENDPOINT:-}" ]]; then
      export ARCHIVE_MINIO_ENDPOINT
    fi
    if [[ -n "${ARCHIVE_FUSEKI_URL:-}" ]]; then
      export ARCHIVE_FUSEKI_URL
    fi
    exec mvn -q spring-boot:run
  ) >"$LOG_DIR/backend.log" 2>&1 &
  PIDS+=("$!")
  set +m
  wait_http "http://127.0.0.1:8080/DynamicOntologyArchiveService/rest/api/health" "backend"
}

start_frontend() {
  if port_taken 5173; then
    echo "frontend already listening on 5173; skip starting a second instance"
    return 0
  fi
  echo "starting frontend on 5173"
  if [[ ! -d "$ROOT/frontend/node_modules" ]]; then
    (cd "$ROOT/frontend" && npm install)
  fi
  set -m
  (cd "$ROOT/frontend" && exec npm run dev -- --host 127.0.0.1 --port 5173) >"$LOG_DIR/frontend.log" 2>&1 &
  PIDS+=("$!")
  set +m
  wait_http "http://127.0.0.1:5173/dynamicontologyarchive/" "frontend"
}

start_postgres
start_fuseki
start_minio
start_platform_mocks
start_qianxun_mocks
start_backend
start_frontend

cat <<EOF

Local stack is up.
  Frontend:        http://127.0.0.1:5173/dynamicontologyarchive/
  Backend:         http://127.0.0.1:8080/DynamicOntologyArchiveService/rest
  platform-mocks:  http://127.0.0.1:11010
  qianxun-mocks:   http://127.0.0.1:18080
  PostgreSQL:      127.0.0.1:5432
  Fuseki:          http://127.0.0.1:3030/archive
  MinIO:           http://127.0.0.1:9000
  MinIO console:   http://127.0.0.1:9001
  Logs:            $LOG_DIR

Test accounts: admin / zhangsan / lisi
Press Ctrl+C to stop processes started by this script.
EOF

if [[ ${#PIDS[@]} -eq 0 ]]; then
  echo "All services were already running."
  trap - EXIT INT TERM
  exit 0
fi

wait
