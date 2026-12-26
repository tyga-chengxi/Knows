#!/usr/bin/env bash
# ==============================================================================
# Knows 隔离恢复演练脚本（SHA256 校验 -> MySQL/MinIO/Qdrant 恢复 -> 数据对账 -> RTO/RPO 报告）
#
# 安全红线：
# - 严禁直接指向生产库/生产桶/生产 Qdrant！必须显式设置 DRILL_ISOLATED_CONFIRMED=true
#   并提供独立的 DRILL_* 目标地址与凭据（全部走环境变量，零明文密钥）。
# - 任何校验和失败或表行数/对象数/向量点数对账不一致，脚本必返回非零退出码。
#
# 用法示例：
#   DRILL_ISOLATED_CONFIRMED=true \
#   DRILL_MYSQL_HOST=127.0.0.1 DRILL_MYSQL_PORT=13306 DRILL_MYSQL_DATABASE=knows_drill \
#   DRILL_MYSQL_USER=knows DRILL_MYSQL_PASSWORD="<drill_pwd>" \
#   DRILL_MINIO_ENDPOINT=http://127.0.0.1:19000 DRILL_MINIO_ROOT_USER=knows-minio DRILL_MINIO_ROOT_PASSWORD="<drill_pwd>" \
#   DRILL_QDRANT_URL=http://127.0.0.1:16333 \
#   ./scripts/ops/restore-drill.sh --backup-dir ./backups/20261226-030000
# ==============================================================================
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

BACKUP_DIR=""
BACKUP_ROOT="${BACKUP_ROOT:-${REPO_ROOT}/backups}"
DRILL_REPORT_DIR="${DRILL_REPORT_DIR:-${REPO_ROOT}/restore-drill-reports}"
TARGET_RTO_SECONDS="${TARGET_RTO_SECONDS:-1800}"
TARGET_RPO_SECONDS="${TARGET_RPO_SECONDS:-86400}"

usage() {
  cat <<'EOF'
Usage: restore-drill.sh [options]

Options:
  --backup-dir <dir>    指定待演练的备份目录（缺省读取 $BACKUP_ROOT/LATEST）
  --backup-root <dir>   备份根目录（默认: ./backups）
  --report-dir <dir>    演练报告输出目录（默认: ./restore-drill-reports）
  -h, --help            显示帮助

Required Environment Variables:
  DRILL_ISOLATED_CONFIRMED=true
  DRILL_MYSQL_HOST / DRILL_MYSQL_PORT / DRILL_MYSQL_DATABASE / DRILL_MYSQL_USER / DRILL_MYSQL_PASSWORD
  DRILL_MINIO_ENDPOINT / DRILL_MINIO_ROOT_USER / DRILL_MINIO_ROOT_PASSWORD (unless SKIP_MINIO=true)
  DRILL_QDRANT_URL (and optional DRILL_QDRANT_API_KEY, unless SKIP_QDRANT=true)
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --backup-dir)
      BACKUP_DIR="$2"
      shift 2
      ;;
    --backup-root)
      BACKUP_ROOT="$2"
      shift 2
      ;;
    --report-dir)
      DRILL_REPORT_DIR="$2"
      shift 2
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

# ---- 1. 隔离护栏与输入校验 ----
if [[ "${DRILL_ISOLATED_CONFIRMED:-}" != "true" ]]; then
  die "安全阻断：恢复演练会重建目标库与桶数据！请确认目标为隔离演练实例后显式设置 DRILL_ISOLATED_CONFIRMED=true。"
fi

if [[ -z "$BACKUP_DIR" ]]; then
  [[ -f "${BACKUP_ROOT}/LATEST" ]] || die "未指定 --backup-dir 且找不到 ${BACKUP_ROOT}/LATEST"
  LATEST_ID="$(tr -d '\r\n' < "${BACKUP_ROOT}/LATEST")"
  BACKUP_DIR="${BACKUP_ROOT}/${LATEST_ID}"
fi
[[ -d "$BACKUP_DIR" ]] || die "备份目录不存在: ${BACKUP_DIR}"
[[ -f "${BACKUP_DIR}/SHA256SUMS" ]] || die "备份目录缺少 SHA256SUMS: ${BACKUP_DIR}"
[[ -f "${BACKUP_DIR}/manifest.json" ]] || die "备份目录缺少 manifest.json: ${BACKUP_DIR}"

SKIP_MINIO="${SKIP_MINIO:-false}"
SKIP_QDRANT="${SKIP_QDRANT:-false}"

DRILL_MYSQL_HOST="${DRILL_MYSQL_HOST:-}"
DRILL_MYSQL_PORT="${DRILL_MYSQL_PORT:-}"
DRILL_MYSQL_DATABASE="${DRILL_MYSQL_DATABASE:-}"
DRILL_MYSQL_USER="${DRILL_MYSQL_USER:-}"
DRILL_MYSQL_PASSWORD="${DRILL_MYSQL_PASSWORD:-}"
DRILL_MINIO_ENDPOINT="${DRILL_MINIO_ENDPOINT:-}"
DRILL_MINIO_ROOT_USER="${DRILL_MINIO_ROOT_USER:-}"
DRILL_MINIO_ROOT_PASSWORD="${DRILL_MINIO_ROOT_PASSWORD:-}"
DRILL_QDRANT_URL="${DRILL_QDRANT_URL:-}"
DRILL_QDRANT_API_KEY="${DRILL_QDRANT_API_KEY:-}"

require_var() {
  local name="$1"
  local val="$2"
  [[ -n "$val" && "$val" != *__CHANGE_ME__* ]] || die "缺少演练环境变量: ${name}"
}

require_var "DRILL_MYSQL_HOST" "$DRILL_MYSQL_HOST"
require_var "DRILL_MYSQL_PORT" "$DRILL_MYSQL_PORT"
require_var "DRILL_MYSQL_DATABASE" "$DRILL_MYSQL_DATABASE"
require_var "DRILL_MYSQL_USER" "$DRILL_MYSQL_USER"
require_var "DRILL_MYSQL_PASSWORD" "$DRILL_MYSQL_PASSWORD"

# 防呆检查：禁止演练目标与当前环境中的生产 MySQL 主机+端口+库名完全相同
if [[ "${DRILL_MYSQL_HOST}" == "${MYSQL_HOST:-}" && "${DRILL_MYSQL_PORT}" == "${MYSQL_HOST_PORT:-3306}" && "${DRILL_MYSQL_DATABASE}" == "${MYSQL_DATABASE:-knows}" ]]; then
  die "安全阻断：DRILL_MYSQL 目标与当前环境变量中的生产库完全一致，拒绝执行破坏性演练恢复！"
fi

if [[ "$SKIP_MINIO" != "true" ]]; then
  require_var "DRILL_MINIO_ENDPOINT" "$DRILL_MINIO_ENDPOINT"
  require_var "DRILL_MINIO_ROOT_USER" "$DRILL_MINIO_ROOT_USER"
  require_var "DRILL_MINIO_ROOT_PASSWORD" "$DRILL_MINIO_ROOT_PASSWORD"
fi
if [[ "$SKIP_QDRANT" != "true" ]]; then
  require_var "DRILL_QDRANT_URL" "$DRILL_QDRANT_URL"
fi

TMP_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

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

# ---- 2. 校验备份包完整性（SHA256SUMS）并启动 RTO 计时 ----
log "INFO" "[1/5] 校验备份包 SHA256SUMS (${BACKUP_DIR})..."
(
  cd "$BACKUP_DIR"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -c SHA256SUMS
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 -c SHA256SUMS
  else
    die "缺少 sha256sum 或 shasum 工具。"
  fi
)

BACKUP_ID="$(json_query '.backupId' 'print(data["backupId"])' 'console.log(data.backupId);' < "${BACKUP_DIR}/manifest.json")"
BACKUP_EPOCH="$(json_query '.createdAtEpoch' 'print(data["createdAtEpoch"])' 'console.log(data.createdAtEpoch);' < "${BACKUP_DIR}/manifest.json")"
SRC_MYSQL_DB="$(json_query '.mysql.database' 'print(data["mysql"]["database"])' 'console.log(data.mysql.database);' < "${BACKUP_DIR}/manifest.json")"
BINLOG_ENABLED="$(json_query '.mysql.binlogEnabled' 'print(data["mysql"]["binlogEnabled"])' 'console.log(data.mysql.binlogEnabled);' < "${BACKUP_DIR}/manifest.json")"

DRILL_START_EPOCH="$(date -u '+%s')"
DRILL_START_ISO="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
OBSERVED_RPO_SECONDS=$((DRILL_START_EPOCH - BACKUP_EPOCH))
OVERALL_STATUS="PASS"
FAILURE_REASONS=()

# ---- 3. 恢复 MySQL 至隔离演练库并校验逐表行数 ----
log "INFO" "[2/5] 恢复 MySQL 至隔离库 ${DRILL_MYSQL_HOST}:${DRILL_MYSQL_PORT}/${DRILL_MYSQL_DATABASE}..."
MYSQL_START="$(date -u '+%s')"
MYSQL_DUMP_FILE="${BACKUP_DIR}/mysql/${SRC_MYSQL_DB}.sql.gz"
[[ -f "$MYSQL_DUMP_FILE" ]] || die "找不到 MySQL 备份文件: ${MYSQL_DUMP_FILE}"

drill_mysql() {
  MYSQL_PWD="${DRILL_MYSQL_PASSWORD}" mysql -h"${DRILL_MYSQL_HOST}" -P"${DRILL_MYSQL_PORT}" \
    -u"${DRILL_MYSQL_USER}" --default-character-set=utf8mb4 "$@"
}

drill_mysql -e "DROP DATABASE IF EXISTS \`${DRILL_MYSQL_DATABASE}\`; CREATE DATABASE \`${DRILL_MYSQL_DATABASE}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"
# 重定向 CREATE DATABASE / USE 语句至隔离库名，避免误覆盖源库名
gzip -dc "$MYSQL_DUMP_FILE" \
  | sed -E "s/^USE \`${SRC_MYSQL_DB}\`;/USE \`${DRILL_MYSQL_DATABASE}\`;/g; s/^CREATE DATABASE (\/\*[^*]*\*\/ )?IF NOT EXISTS \`${SRC_MYSQL_DB}\`/CREATE DATABASE IF NOT EXISTS \`${DRILL_MYSQL_DATABASE}\`/g" \
  | drill_mysql "$DRILL_MYSQL_DATABASE"

MYSQL_END="$(date -u '+%s')"
MYSQL_DURATION=$((MYSQL_END - MYSQL_START))

MYSQL_TABLES_CHECKED=0
MYSQL_TABLES_MISMATCH=0
while IFS=$'\t' read -r tbl expected_cnt; do
  tbl="${tbl%$'\r'}"
  expected_cnt="${expected_cnt%$'\r'}"
  [[ -z "$tbl" ]] && continue
  actual_cnt="$(drill_mysql -N -B "$DRILL_MYSQL_DATABASE" -e "SELECT COUNT(*) FROM \`${tbl}\`;" | tr -d '\r')"
  MYSQL_TABLES_CHECKED=$((MYSQL_TABLES_CHECKED + 1))
  if [[ "$actual_cnt" != "$expected_cnt" ]]; then
    MYSQL_TABLES_MISMATCH=$((MYSQL_TABLES_MISMATCH + 1))
    OVERALL_STATUS="FAIL"
    FAILURE_REASONS+=("MySQL 表 ${tbl} 行数不一致: expected=${expected_cnt}, actual=${actual_cnt}")
  fi
done < "${BACKUP_DIR}/mysql/table-row-counts.tsv"
log "INFO" "MySQL 演练校验完成：${MYSQL_TABLES_CHECKED} 张表，不一致=${MYSQL_TABLES_MISMATCH}，耗时=${MYSQL_DURATION}s"

# ---- 4. 恢复 MinIO 至隔离实例并校验各桶对象数 ----
MINIO_START="$(date -u '+%s')"
MINIO_BUCKETS_CHECKED=0
MINIO_BUCKETS_MISMATCH=0
if [[ "$SKIP_MINIO" == "true" || ! -f "${BACKUP_DIR}/minio/minio-buckets.tar.gz" ]]; then
  log "WARN" "[3/5] 跳过 MinIO 恢复演练（SKIP_MINIO=${SKIP_MINIO} 或无归档包）"
else
  log "INFO" "[3/5] 恢复 MinIO 桶至隔离实例 ${DRILL_MINIO_ENDPOINT}..."
  mkdir -p "${TMP_DIR}/mc-config" "${TMP_DIR}/minio-extract"
  tar -C "${TMP_DIR}/minio-extract" -xzf "${BACKUP_DIR}/minio/minio-buckets.tar.gz"
  MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc alias set knows_drill \
    "$DRILL_MINIO_ENDPOINT" "$DRILL_MINIO_ROOT_USER" "$DRILL_MINIO_ROOT_PASSWORD" >/dev/null

  while IFS=$'\t' read -r bucket expected_objs _bytes; do
    bucket="${bucket%$'\r'}"
    expected_objs="${expected_objs%$'\r'}"
    [[ -z "$bucket" ]] && continue
    MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc mb --ignore-existing "knows_drill/${bucket}" >/dev/null
    MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc anonymous set none "knows_drill/${bucket}" >/dev/null
    if [[ -d "${TMP_DIR}/minio-extract/${bucket}" ]]; then
      MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc mirror --overwrite --remove \
        "${TMP_DIR}/minio-extract/${bucket}" "knows_drill/${bucket}" >/dev/null
    fi
    actual_objs="$(MC_CONFIG_DIR="${TMP_DIR}/mc-config" mc ls --recursive "knows_drill/${bucket}" 2>/dev/null | wc -l | tr -d ' ')"
    MINIO_BUCKETS_CHECKED=$((MINIO_BUCKETS_CHECKED + 1))
    if [[ "$actual_objs" != "$expected_objs" ]]; then
      MINIO_BUCKETS_MISMATCH=$((MINIO_BUCKETS_MISMATCH + 1))
      OVERALL_STATUS="FAIL"
      FAILURE_REASONS+=("MinIO 桶 ${bucket} 对象数不一致: expected=${expected_objs}, actual=${actual_objs}")
    fi
  done < "${BACKUP_DIR}/minio/object-counts.tsv"
fi
MINIO_END="$(date -u '+%s')"
MINIO_DURATION=$((MINIO_END - MINIO_START))
log "INFO" "MinIO 演练校验完成：${MINIO_BUCKETS_CHECKED} 个桶，不一致=${MINIO_BUCKETS_MISMATCH}，耗时=${MINIO_DURATION}s"

# ---- 5. 恢复 Qdrant 快照与别名并校验向量点数 ----
QDRANT_START="$(date -u '+%s')"
QDRANT_COLS_CHECKED=0
QDRANT_COLS_MISMATCH=0

drill_qdrant_curl() {
  local extra_headers=()
  if [[ -n "$DRILL_QDRANT_API_KEY" ]]; then
    extra_headers+=(-H "api-key: ${DRILL_QDRANT_API_KEY}")
  fi
  curl -fsS --connect-timeout 5 --max-time 300 "${extra_headers[@]}" "$@"
}

if [[ "$SKIP_QDRANT" == "true" || ! -f "${BACKUP_DIR}/qdrant/point-counts.tsv" ]]; then
  log "WARN" "[4/5] 跳过 Qdrant 恢复演练（SKIP_QDRANT=${SKIP_QDRANT} 或无快照清单）"
else
  log "INFO" "[4/5] 恢复 Qdrant 快照至隔离实例 ${DRILL_QDRANT_URL}..."
  while IFS=$'\t' read -r col expected_pts; do
    col="${col%$'\r'}"
    expected_pts="${expected_pts%$'\r'}"
    [[ -z "$col" ]] && continue
    snap_file="$(find "${BACKUP_DIR}/qdrant" -maxdepth 1 -type f -name "${col}__*.snapshot" | head -n 1 || true)"
    if [[ -z "$snap_file" ]]; then
      QDRANT_COLS_MISMATCH=$((QDRANT_COLS_MISMATCH + 1))
      OVERALL_STATUS="FAIL"
      FAILURE_REASONS+=("Qdrant 集合 ${col} 缺少对应快照文件")
      continue
    fi
    drill_qdrant_curl -X POST \
      "${DRILL_QDRANT_URL}/collections/${col}/snapshots/upload?priority=snapshot&wait=true" \
      -F "snapshot=@${snap_file}" >/dev/null

    actual_pts="$(drill_qdrant_curl "${DRILL_QDRANT_URL}/collections/${col}" | json_query \
      '.result.points_count // 0' \
      'print(data.get("result",{}).get("points_count") or 0)' \
      'console.log(data.result?.points_count ?? 0);')"
    QDRANT_COLS_CHECKED=$((QDRANT_COLS_CHECKED + 1))
    if [[ "$actual_pts" != "$expected_pts" ]]; then
      QDRANT_COLS_MISMATCH=$((QDRANT_COLS_MISMATCH + 1))
      OVERALL_STATUS="FAIL"
      FAILURE_REASONS+=("Qdrant 集合 ${col} 向量点数不一致: expected=${expected_pts}, actual=${actual_pts}")
    fi
  done < "${BACKUP_DIR}/qdrant/point-counts.tsv"

  # 重建集合别名（如 knows_chunks_active -> knows_chunks_v1）
  if [[ -f "${BACKUP_DIR}/qdrant/aliases.json" ]]; then
    ALIAS_LINES="$(json_query \
      '.result.aliases[]? | "\(.alias_name)\t\(.collection_name)"' \
      'for a in data.get("result",{}).get("aliases",[]): print(f"{a[\"alias_name\"]}\t{a[\"collection_name\"]}")' \
      'for (const a of (data.result?.aliases||[])) console.log(`${a.alias_name}\t${a.collection_name}`);' \
      < "${BACKUP_DIR}/qdrant/aliases.json")"
    while IFS=$'\t' read -r alias_name col_name; do
      alias_name="${alias_name%$'\r'}"
      col_name="${col_name%$'\r'}"
      [[ -z "$alias_name" || -z "$col_name" ]] && continue
      drill_qdrant_curl -X POST "${DRILL_QDRANT_URL}/collections/aliases" \
        -H "Content-Type: application/json" \
        -d "{\"actions\":[{\"delete_alias\":{\"alias_name\":\"${alias_name}\"}},{\"create_alias\":{\"collection_name\":\"${col_name}\",\"alias_name\":\"${alias_name}\"}}]}" >/dev/null
    done <<<"$ALIAS_LINES"
  fi
fi
QDRANT_END="$(date -u '+%s')"
QDRANT_DURATION=$((QDRANT_END - QDRANT_START))
log "INFO" "Qdrant 演练校验完成：${QDRANT_COLS_CHECKED} 个集合，不一致=${QDRANT_COLS_MISMATCH}，耗时=${QDRANT_DURATION}s"

# ---- 6. 汇总 RTO / RPO 演练报告 ----
DRILL_END_EPOCH="$(date -u '+%s')"
OBSERVED_RTO_SECONDS=$((DRILL_END_EPOCH - DRILL_START_EPOCH))
RTO_SLA_OK="true"
if [[ "$OBSERVED_RTO_SECONDS" -gt "$TARGET_RTO_SECONDS" ]]; then
  RTO_SLA_OK="false"
  OVERALL_STATUS="FAIL"
  FAILURE_REASONS+=("实测 RTO (${OBSERVED_RTO_SECONDS}s) 超过目标阈值 (${TARGET_RTO_SECONDS}s)")
fi

mkdir -p "$DRILL_REPORT_DIR"
REPORT_BASE="${DRILL_REPORT_DIR}/drill-report-${BACKUP_ID}-$(date '+%Y%m%d%H%M%S')"

cat > "${REPORT_BASE}.json" <<EOF
{
  "status": "${OVERALL_STATUS}",
  "backupId": "${BACKUP_ID}",
  "drillStartedAtUtc": "${DRILL_START_ISO}",
  "rtoSeconds": ${OBSERVED_RTO_SECONDS},
  "targetRtoSeconds": ${TARGET_RTO_SECONDS},
  "rtoSlaPassed": ${RTO_SLA_OK},
  "rpoSecondsSinceSnapshot": ${OBSERVED_RPO_SECONDS},
  "targetRpoSeconds": ${TARGET_RPO_SECONDS},
  "binlogPitrAvailable": "${BINLOG_ENABLED}",
  "components": {
    "mysql": { "durationSeconds": ${MYSQL_DURATION}, "tablesChecked": ${MYSQL_TABLES_CHECKED}, "mismatches": ${MYSQL_TABLES_MISMATCH} },
    "minio": { "durationSeconds": ${MINIO_DURATION}, "bucketsChecked": ${MINIO_BUCKETS_CHECKED}, "mismatches": ${MINIO_BUCKETS_MISMATCH} },
    "qdrant": { "durationSeconds": ${QDRANT_DURATION}, "collectionsChecked": ${QDRANT_COLS_CHECKED}, "mismatches": ${QDRANT_COLS_MISMATCH} }
  }
}
EOF

{
  echo "# Knows 隔离恢复演练报告"
  echo ""
  echo "- **结论**：\`${OVERALL_STATUS}\`"
  echo "- **备份批次**：\`${BACKUP_ID}\`"
  echo "- **演练时间（UTC）**：\`${DRILL_START_ISO}\`"
  echo "- **实测 RTO**：\`${OBSERVED_RTO_SECONDS}s\`（目标 ≤ \`${TARGET_RTO_SECONDS}s\`，达标=\`${RTO_SLA_OK}\`）"
  echo "- **快照距今 RPO**：\`${OBSERVED_RPO_SECONDS}s\`（目标 ≤ \`${TARGET_RPO_SECONDS}s\`；MySQL binlog PITR 可用=\`${BINLOG_ENABLED}\`）"
  echo ""
  echo "## 分组件对账明细"
  echo ""
  echo "| 组件 | 恢复耗时 | 校验对象数 | 不一致项 |"
  echo "|---|---:|---:|---:|"
  echo "| MySQL 8.4 (\`${DRILL_MYSQL_DATABASE}\`) | ${MYSQL_DURATION}s | ${MYSQL_TABLES_CHECKED} 张表 | ${MYSQL_TABLES_MISMATCH} |"
  echo "| MinIO | ${MINIO_DURATION}s | ${MINIO_BUCKETS_CHECKED} 个桶 | ${MINIO_BUCKETS_MISMATCH} |"
  echo "| Qdrant | ${QDRANT_DURATION}s | ${QDRANT_COLS_CHECKED} 个集合 | ${QDRANT_COLS_MISMATCH} |"
  if [[ ${#FAILURE_REASONS[@]} -gt 0 ]]; then
    echo ""
    echo "## 失败原因"
    echo ""
    for reason in "${FAILURE_REASONS[@]}"; do
      echo "- ${reason}"
    done
  fi
} > "${REPORT_BASE}.md"

log "INFO" "[5/5] 演练报告已输出：${REPORT_BASE}.md 与 ${REPORT_BASE}.json"
if [[ "$OVERALL_STATUS" != "PASS" ]]; then
  die "恢复演练未通过（RTO=${OBSERVED_RTO_SECONDS}s），请查看报告: ${REPORT_BASE}.md"
fi
log "INFO" "恢复演练全部通过：RTO=${OBSERVED_RTO_SECONDS}s / RPO=${OBSERVED_RPO_SECONDS}s"
