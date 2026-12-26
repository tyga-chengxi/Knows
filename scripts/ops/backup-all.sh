#!/usr/bin/env bash
# ==============================================================================
# Knows 全量自动备份脚本（MySQL 8.4 + Binlog 位点 / MinIO 私有桶 / Qdrant 快照）
#
# 安全约定：
# - 严禁在本脚本中硬编码任何口令、密钥或 Token，全部凭据通过环境变量或 --env-file 注入。
# - MySQL 凭据统一通过 MYSQL_PWD 传递，避免出现在命令行参数与 ps 进程列表中。
# - 仅在本次备份全部成功且 SHA256 校验和生成完毕后，才更新 LATEST 指针并清理过期备份。
#
# 用法示例：
#   ./scripts/ops/backup-all.sh --env-file .env
#   BACKUP_MODE=docker BACKUP_ROOT=/var/backups/knows ./scripts/ops/backup-all.sh
#   ./scripts/ops/backup-all.sh --dry-run
# ==============================================================================
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

ENV_FILE=""
DRY_RUN="false"

usage() {
  cat <<'EOF'
Usage: backup-all.sh [options]

Options:
  --env-file <path>       从指定 .env 文件加载环境变量（忽略注释与空行，不覆盖已有 env）
  --backup-root <dir>     备份根目录（默认: ./backups 或 $BACKUP_ROOT）
  --mode <direct|docker>  运行模式：direct 使用本机 mysqldump/mc，docker 通过 docker compose/容器执行
  --retention-days <N>    保留天数（默认: $BACKUP_RETENTION_DAYS 或 7）
  --dry-run               仅校验配置并打印执行计划，不执行实际导出与清理
  -h, --help              显示帮助
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env-file)
      ENV_FILE="$2"
      shift 2
      ;;
    --backup-root)
      BACKUP_ROOT="$2"
      shift 2
      ;;
    --mode)
      BACKUP_MODE="$2"
      shift 2
      ;;
    --retention-days)
      BACKUP_RETENTION_DAYS="$2"
      shift 2
      ;;
    --dry-run)
      DRY_RUN="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "[ERROR] 未知参数: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

log() {
  printf '[%s] [%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$1" "$2"
}

die() {
  log "ERROR" "$1" >&2
  exit 1
}

# 安全加载 .env（不执行 shell 展开，避免特殊字符注入）
load_env_file() {
  local file="$1"
  [[ -f "$file" ]] || die "找不到指定的环境文件: $file"
  while IFS= read -r raw_line || [[ -n "$raw_line" ]]; do
    local line="${raw_line%$'\r'}"
    [[ -z "$line" || "$line" =~ ^[[:space:]]*# ]] && continue
    if [[ "$line" =~ ^[[:space:]]*([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
      local key="${BASH_REMATCH[1]}"
      local val="${BASH_REMATCH[2]}"
      # 去除首尾引号
      if [[ "$val" =~ ^\"(.*)\"$ ]]; then
        val="${BASH_REMATCH[1]}"
      elif [[ "$val" =~ ^\'(.*)\'$ ]]; then
        val="${BASH_REMATCH[1]}"
      fi
      if [[ -z "${!key+x}" ]]; then
        export "${key}=${val}"
      fi
    fi
  done < "$file"
}

if [[ -n "$ENV_FILE" ]]; then
  load_env_file "$ENV_FILE"
fi

# ---- 基础参数与默认值（零明文密钥） ----
BACKUP_MODE="${BACKUP_MODE:-direct}"
BACKUP_ROOT="${BACKUP_ROOT:-${REPO_ROOT}/backups}"
BACKUP_RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-7}"
COMPOSE_FILE="${COMPOSE_FILE:-${REPO_ROOT}/docker-compose.yml}"
COMPOSE_MYSQL_SERVICE="${COMPOSE_MYSQL_SERVICE:-mysql}"
COMPOSE_DOCKER_NETWORK="${COMPOSE_DOCKER_NETWORK:-knows_default}"
MC_IMAGE="${MC_IMAGE:-minio/mc:RELEASE.2025-04-16T18-13-26Z}"

MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-${MYSQL_HOST_PORT:-3306}}"
MYSQL_DATABASE="${MYSQL_DATABASE:-knows}"
MYSQL_BACKUP_USER="${MYSQL_BACKUP_USER:-${MYSQL_USER:-knows}}"
MYSQL_BACKUP_PASSWORD="${MYSQL_BACKUP_PASSWORD:-${MYSQL_PASSWORD:-}}"

MINIO_BACKUP_ENDPOINT="${MINIO_BACKUP_ENDPOINT:-http://127.0.0.1:${MINIO_API_PORT:-9000}}"
MINIO_BACKUP_USER="${MINIO_BACKUP_USER:-${MINIO_ROOT_USER:-}}"
MINIO_BACKUP_PASSWORD="${MINIO_BACKUP_PASSWORD:-${MINIO_ROOT_PASSWORD:-}}"
INCLUDE_ASR_TEMP="${INCLUDE_ASR_TEMP:-false}"
MINIO_BUCKETS="${MINIO_BUCKETS:-knows-resume knows-knowledge-src knows-export}"
if [[ "$INCLUDE_ASR_TEMP" == "true" ]]; then
  MINIO_BUCKETS="${MINIO_BUCKETS} knows-asr-temp"
fi

QDRANT_BACKUP_URL="${QDRANT_BACKUP_URL:-http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}}"
QDRANT_API_KEY="${QDRANT_API_KEY:-}"
QDRANT_COLLECTIONS="${QDRANT_COLLECTIONS:-}"
QDRANT_DELETE_REMOTE_SNAPSHOT="${QDRANT_DELETE_REMOTE_SNAPSHOT:-true}"
SKIP_QDRANT="${SKIP_QDRANT:-false}"
SKIP_MINIO="${SKIP_MINIO:-false}"

require_non_empty() {
  local name="$1"
  local val="$2"
  if [[ -z "$val" || "$val" == *__CHANGE_ME__* ]]; then
    die "环境变量 ${name} 未设置或仍为占位符，请在运行前通过环境变量注入真实值。"
  fi
}

require_non_empty "MYSQL_BACKUP_USER / MYSQL_USER" "$MYSQL_BACKUP_USER"
require_non_empty "MYSQL_BACKUP_PASSWORD / MYSQL_PASSWORD" "$MYSQL_BACKUP_PASSWORD"
if [[ "$SKIP_MINIO" != "true" ]]; then
  require_non_empty "MINIO_BACKUP_USER / MINIO_ROOT_USER" "$MINIO_BACKUP_USER"
  require_non_empty "MINIO_BACKUP_PASSWORD / MINIO_ROOT_PASSWORD" "$MINIO_BACKUP_PASSWORD"
fi

if ! [[ "$BACKUP_RETENTION_DAYS" =~ ^[0-9]+$ ]] || [[ "$BACKUP_RETENTION_DAYS" -lt 1 ]]; then
  die "BACKUP_RETENTION_DAYS 必须为正整数，当前值: ${BACKUP_RETENTION_DAYS}"
fi

# 临时工作目录（存放一次性 mc 配置，退出时必清理，不落盘敏感凭据）
TMP_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

TIMESTAMP_ID="$(date '+%Y%m%d-%H%M%S')"
CREATED_AT_ISO="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
CREATED_AT_EPOCH="$(date -u '+%s')"
RUN_DIR="${BACKUP_ROOT}/${TIMESTAMP_ID}"
STAGE_DIR="${BACKUP_ROOT}/.staging-${TIMESTAMP_ID}"

log "INFO" "备份任务启动 id=${TIMESTAMP_ID} mode=${BACKUP_MODE} root=${BACKUP_ROOT} retention=${BACKUP_RETENTION_DAYS}d"
if [[ "$DRY_RUN" == "true" ]]; then
  log "INFO" "[DRY-RUN] MySQL=${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE} (user=${MYSQL_BACKUP_USER})"
  log "INFO" "[DRY-RUN] MinIO=${MINIO_BACKUP_ENDPOINT} buckets=[${MINIO_BUCKETS}] skip=${SKIP_MINIO}"
  log "INFO" "[DRY-RUN] Qdrant=${QDRANT_BACKUP_URL} skip=${SKIP_QDRANT} deleteRemoteSnapshot=${QDRANT_DELETE_REMOTE_SNAPSHOT}"
  log "INFO" "[DRY-RUN] 校验通过，未执行实际备份或清理。"
  exit 0
fi

mkdir -p "${STAGE_DIR}/mysql" "${STAGE_DIR}/minio" "${STAGE_DIR}/qdrant"

# ---- JSON 解析辅助（优先 jq，回落 python3 / node） ----
json_query() {
  local expr_jq="$1"
  local expr_py="$2"
  local expr_node="$3"
  if command -v jq >/dev/null 2>&1; then
    jq -r "$expr_jq"
  elif command -v python3 >/dev/null 2>&1; then
    python3 -c "import json,sys; data=json.load(sys.stdin); ${expr_py}"
  elif command -v node >/dev/null 2>&1; then
    node -e "const fs=require('fs'); const data=JSON.parse(fs.readFileSync(0,'utf8')); ${expr_node}"
  else
    die "缺少 JSON 解析工具（请安装 jq、python3 或 node 之一）。"
  fi
}

# ---- 1. MySQL 8.4 全量 mysqldump + Binlog 位点 + 表行数基线 ----
run_mysql_cmd() {
  if [[ "$BACKUP_MODE" == "docker" ]]; then
    docker compose -f "$COMPOSE_FILE" exec -T -e "MYSQL_PWD=${MYSQL_BACKUP_PASSWORD}" \
      "$COMPOSE_MYSQL_SERVICE" mysql -u"${MYSQL_BACKUP_USER}" --default-character-set=utf8mb4 "$@"
  else
    MYSQL_PWD="${MYSQL_BACKUP_PASSWORD}" mysql -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" \
      -u"${MYSQL_BACKUP_USER}" --default-character-set=utf8mb4 "$@"
  fi
}

run_mysqldump_cmd() {
  if [[ "$BACKUP_MODE" == "docker" ]]; then
    docker compose -f "$COMPOSE_FILE" exec -T -e "MYSQL_PWD=${MYSQL_BACKUP_PASSWORD}" \
      "$COMPOSE_MYSQL_SERVICE" mysqldump -u"${MYSQL_BACKUP_USER}" --default-character-set=utf8mb4 "$@"
  else
    MYSQL_PWD="${MYSQL_BACKUP_PASSWORD}" mysqldump -h"${MYSQL_HOST}" -P"${MYSQL_PORT}" \
      -u"${MYSQL_BACKUP_USER}" --default-character-set=utf8mb4 "$@"
  fi
}

log "INFO" "[1/4] 正在备份 MySQL 8.4 数据库 (${MYSQL_DATABASE}) 与 binlog 位点..."
BINLOG_ENABLED="$(run_mysql_cmd -N -B -e "SELECT @@GLOBAL.log_bin;" 2>/dev/null | tr -d '\r' || echo "0")"
BINLOG_FILE="N/A"
BINLOG_POS="0"
GTID_EXECUTED="$(run_mysql_cmd -N -B -e "SELECT @@GLOBAL.gtid_executed;" 2>/dev/null | tr -d '\r\n' || echo "")"

if [[ "$BINLOG_ENABLED" == "1" || "${BINLOG_ENABLED^^}" == "ON" ]]; then
  # MySQL 8.4 使用 SHOW BINARY LOG STATUS；兼容 8.0 回落 SHOW MASTER STATUS
  BINLOG_RAW="$(run_mysql_cmd -N -B -e "SHOW BINARY LOG STATUS;" 2>/dev/null || run_mysql_cmd -N -B -e "SHOW MASTER STATUS;" 2>/dev/null || true)"
  if [[ -n "$BINLOG_RAW" ]]; then
    BINLOG_FILE="$(awk 'NR==1{print $1}' <<<"$BINLOG_RAW")"
    BINLOG_POS="$(awk 'NR==1{print $2}' <<<"$BINLOG_RAW")"
  fi
fi

{
  printf 'binlog_enabled=%s\n' "$BINLOG_ENABLED"
  printf 'binlog_file=%s\n' "$BINLOG_FILE"
  printf 'binlog_position=%s\n' "$BINLOG_POS"
  printf 'gtid_executed=%s\n' "$GTID_EXECUTED"
  printf 'captured_at_utc=%s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
} > "${STAGE_DIR}/mysql/binlog-position.txt"

DUMP_FLAGS=(
  --single-transaction
  --quick
  --routines
  --triggers
  --events
  --hex-blob
  --set-gtid-purged=AUTO
)
if [[ "$BINLOG_ENABLED" == "1" || "${BINLOG_ENABLED^^}" == "ON" ]]; then
  # MySQL 8.4 推荐 --source-data=2，并在失败时兼容 --master-data=2
  if ! run_mysqldump_cmd "${DUMP_FLAGS[@]}" --source-data=2 --databases "$MYSQL_DATABASE" \
      | gzip -c > "${STAGE_DIR}/mysql/${MYSQL_DATABASE}.sql.gz"; then
    log "WARN" "--source-data=2 不可用（可能权限不足或旧客户端），回落标准一致性导出"
    run_mysqldump_cmd "${DUMP_FLAGS[@]}" --databases "$MYSQL_DATABASE" \
      | gzip -c > "${STAGE_DIR}/mysql/${MYSQL_DATABASE}.sql.gz"
  fi
else
  log "WARN" "当前 MySQL 实例未开启 log_bin（仅完成全量一致快照，无法做 binlog PITR）"
  run_mysqldump_cmd "${DUMP_FLAGS[@]}" --databases "$MYSQL_DATABASE" \
    | gzip -c > "${STAGE_DIR}/mysql/${MYSQL_DATABASE}.sql.gz"
fi

# 采集每张基表的精确行数，供 restore-drill.sh 逐表对账
: > "${STAGE_DIR}/mysql/table-row-counts.tsv"
TABLES="$(run_mysql_cmd -N -B "$MYSQL_DATABASE" -e \
  "SELECT table_name FROM information_schema.tables WHERE table_schema='${MYSQL_DATABASE}' AND table_type='BASE TABLE' ORDER BY table_name;")"
MYSQL_TABLE_COUNT=0
while IFS= read -r tbl; do
  tbl="${tbl%$'\r'}"
  [[ -z "$tbl" ]] && continue
  cnt="$(run_mysql_cmd -N -B "$MYSQL_DATABASE" -e "SELECT COUNT(*) FROM \`${tbl}\`;" | tr -d '\r')"
  printf '%s\t%s\n' "$tbl" "$cnt" >> "${STAGE_DIR}/mysql/table-row-counts.tsv"
  MYSQL_TABLE_COUNT=$((MYSQL_TABLE_COUNT + 1))
done <<<"$TABLES"
log "INFO" "MySQL 备份完成：共 ${MYSQL_TABLE_COUNT} 张表，binlog=${BINLOG_FILE}:${BINLOG_POS}"

# ---- 2. MinIO 私有桶镜像与归档 ----
MINIO_TOTAL_OBJECTS=0
: > "${STAGE_DIR}/minio/object-counts.tsv"

run_mc() {
  if [[ "$BACKUP_MODE" == "docker" ]]; then
    docker run --rm --network "$COMPOSE_DOCKER_NETWORK" \
      -v "${TMP_DIR}/mc-config:/root/.mc" \
      -v "${STAGE_DIR}/minio:/backup-minio" \
      "$MC_IMAGE" "$@"
  else
    MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc "$@"
  fi
}

if [[ "$SKIP_MINIO" == "true" ]]; then
  log "WARN" "[2/4] SKIP_MINIO=true，跳过 MinIO 备份"
else
  log "INFO" "[2/4] 正在镜像并归档 MinIO 桶: ${MINIO_BUCKETS}"
  mkdir -p "${TMP_DIR}/mc-config" "${STAGE_DIR}/minio/mirror"
  MC_TARGET_ENDPOINT="$MINIO_BACKUP_ENDPOINT"
  if [[ "$BACKUP_MODE" == "docker" && "$MC_TARGET_ENDPOINT" == *"127.0.0.1"* ]]; then
    MC_TARGET_ENDPOINT="http://minio:9000"
  fi
  run_mc alias set knows_src "$MC_TARGET_ENDPOINT" "$MINIO_BACKUP_USER" "$MINIO_BACKUP_PASSWORD" >/dev/null

  for bucket in $MINIO_BUCKETS; do
    mkdir -p "${STAGE_DIR}/minio/mirror/${bucket}"
    if [[ "$BACKUP_MODE" == "docker" ]]; then
      MC_LOCAL_DEST="/backup-minio/mirror/${bucket}"
    else
      MC_LOCAL_DEST="${STAGE_DIR}/minio/mirror/${bucket}"
    fi
    if run_mc stat "knows_src/${bucket}" >/dev/null 2>&1; then
      run_mc mirror --overwrite --remove "knows_src/${bucket}" "$MC_LOCAL_DEST" >/dev/null
      obj_count="$(find "${STAGE_DIR}/minio/mirror/${bucket}" -type f | wc -l | tr -d ' ')"
      dir_bytes="$(du -sb "${STAGE_DIR}/minio/mirror/${bucket}" 2>/dev/null | awk '{print $1}' || echo 0)"
      printf '%s\t%s\t%s\n' "$bucket" "$obj_count" "$dir_bytes" >> "${STAGE_DIR}/minio/object-counts.tsv"
      MINIO_TOTAL_OBJECTS=$((MINIO_TOTAL_OBJECTS + obj_count))
      log "INFO" "MinIO 桶 ${bucket} 镜像完成：${obj_count} 个对象 (${dir_bytes} bytes)"
    else
      log "WARN" "MinIO 桶 ${bucket} 不存在，记为 0 对象"
      printf '%s\t0\t0\n' "$bucket" >> "${STAGE_DIR}/minio/object-counts.tsv"
    fi
  done

  tar -C "${STAGE_DIR}/minio/mirror" -czf "${STAGE_DIR}/minio/minio-buckets.tar.gz" .
  rm -rf "${STAGE_DIR}/minio/mirror"
fi

# ---- 3. Qdrant 集合快照与别名导出 ----
QDRANT_TOTAL_POINTS=0
: > "${STAGE_DIR}/qdrant/point-counts.tsv"

qdrant_curl() {
  local extra_headers=()
  if [[ -n "$QDRANT_API_KEY" ]]; then
    extra_headers+=(-H "api-key: ${QDRANT_API_KEY}")
  fi
  curl -fsS --connect-timeout 5 --max-time 300 "${extra_headers[@]}" "$@"
}

if [[ "$SKIP_QDRANT" == "true" ]]; then
  log "WARN" "[3/4] SKIP_QDRANT=true，跳过 Qdrant 快照导出"
else
  log "INFO" "[3/4] 正在导出 Qdrant 快照与集合别名 (${QDRANT_BACKUP_URL})..."
  qdrant_curl "${QDRANT_BACKUP_URL}/aliases" > "${STAGE_DIR}/qdrant/aliases.json"

  if [[ -n "$QDRANT_COLLECTIONS" ]]; then
    COL_LIST="$QDRANT_COLLECTIONS"
  else
    COL_LIST="$(qdrant_curl "${QDRANT_BACKUP_URL}/collections" | json_query \
      '.result.collections[]?.name' \
      'for c in data.get("result",{}).get("collections",[]): print(c["name"])' \
      'for (const c of (data.result?.collections||[])) console.log(c.name);')"
  fi

  for col in $COL_LIST; do
    col="${col%$'\r'}"
    [[ -z "$col" ]] && continue
    pts="$(qdrant_curl "${QDRANT_BACKUP_URL}/collections/${col}" | json_query \
      '.result.points_count // 0' \
      'print(data.get("result",{}).get("points_count") or 0)' \
      'console.log(data.result?.points_count ?? 0);')"
    printf '%s\t%s\n' "$col" "$pts" >> "${STAGE_DIR}/qdrant/point-counts.tsv"
    QDRANT_TOTAL_POINTS=$((QDRANT_TOTAL_POINTS + pts))

    snap_name="$(qdrant_curl -X POST "${QDRANT_BACKUP_URL}/collections/${col}/snapshots?wait=true" | json_query \
      '.result.name' \
      'print(data["result"]["name"])' \
      'console.log(data.result.name);')"
    [[ -n "$snap_name" ]] || die "Qdrant 集合 ${col} 快照创建未返回文件名"

    local_snap="${STAGE_DIR}/qdrant/${col}__${snap_name}"
    qdrant_curl -o "$local_snap" "${QDRANT_BACKUP_URL}/collections/${col}/snapshots/${snap_name}"
    log "INFO" "Qdrant 集合 ${col} 快照导出完成：${snap_name} (points=${pts})"

    if [[ "$QDRANT_DELETE_REMOTE_SNAPSHOT" == "true" ]]; then
      qdrant_curl -X DELETE "${QDRANT_BACKUP_URL}/collections/${col}/snapshots/${snap_name}" >/dev/null || \
        log "WARN" "清理 Qdrant 远端临时快照 ${snap_name} 失败，请人工复查"
    fi
  done
fi

# ---- 4. 生成元数据清单、SHA256 校验和与过期备份清理 ----
log "INFO" "[4/4] 正在生成 manifest.json 与 SHA256SUMS 校验和..."
cat > "${STAGE_DIR}/manifest.json" <<EOF
{
  "backupId": "${TIMESTAMP_ID}",
  "createdAtUtc": "${CREATED_AT_ISO}",
  "createdAtEpoch": ${CREATED_AT_EPOCH},
  "mode": "${BACKUP_MODE}",
  "mysql": {
    "database": "${MYSQL_DATABASE}",
    "tableCount": ${MYSQL_TABLE_COUNT},
    "binlogEnabled": "${BINLOG_ENABLED}",
    "binlogFile": "${BINLOG_FILE}",
    "binlogPosition": ${BINLOG_POS:-0}
  },
  "minio": {
    "skipped": ${SKIP_MINIO},
    "buckets": "${MINIO_BUCKETS}",
    "totalObjects": ${MINIO_TOTAL_OBJECTS}
  },
  "qdrant": {
    "skipped": ${SKIP_QDRANT},
    "totalPoints": ${QDRANT_TOTAL_POINTS}
  },
  "retentionDays": ${BACKUP_RETENTION_DAYS}
}
EOF

(
  cd "$STAGE_DIR"
  if command -v sha256sum >/dev/null 2>&1; then
    find . -type f ! -name 'SHA256SUMS' | sort | xargs sha256sum > SHA256SUMS
  elif command -v shasum >/dev/null 2>&1; then
    find . -type f ! -name 'SHA256SUMS' | sort | xargs shasum -a 256 > SHA256SUMS
  else
    die "缺少 sha256sum 或 shasum 工具，无法生成备份校验和。"
  fi
)

# 原子切换暂存目录至正式备份目录并刷新 LATEST 指针
mv "$STAGE_DIR" "$RUN_DIR"
printf '%s\n' "$TIMESTAMP_ID" > "${BACKUP_ROOT}/LATEST"

# 仅在本次备份成功后按保留天数清理过期目录（不误删本次目录）
log "INFO" "按保留策略清理超过 ${BACKUP_RETENTION_DAYS} 天的历史备份..."
PRUNED=0
while IFS= read -r old_dir; do
  [[ -z "$old_dir" || "$old_dir" == "$RUN_DIR" ]] && continue
  rm -rf "$old_dir"
  PRUNED=$((PRUNED + 1))
done < <(find "$BACKUP_ROOT" -mindepth 1 -maxdepth 1 -type d -name '20*' -mtime +"$BACKUP_RETENTION_DAYS" 2>/dev/null || true)

log "INFO" "全量备份全部完成：${RUN_DIR}（已清理过期备份 ${PRUNED} 份）"
