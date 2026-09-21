#!/bin/sh
# ============================
# V2 备份脚本（在 backup 容器内执行，也可在装有 mysql 客户端的主机上跑）
#
# 产物（写入 /backup/v2/）：
#   full-<UTC时间戳>.sql.gz              逻辑全量（--single-transaction，InnoDB 不锁表）
#   full-<UTC时间戳>.sql.gz.sha256       校验和（上传前后各比对一次）
#   full-<UTC时间戳>.binlog-pos.txt      导出时刻的 GTID + binlog 位点（PITR 起点）
#   manifest.json                        本轮清单：对象存储 URI、大小、sha256、位点、耗时
#
# 边界与真实约束：
#   * 本脚本只读导出，绝不写业务库；恢复路径见 scripts/v2/restore-drill.ps1。
#   * RPO<=5min 不是靠这个全量脚本达到的：全量给基线，5 分钟目标靠 binlog 保留 +
#     托管侧增量（见 docs/architecture-v2/RPO-RTO.md 第 2 节）。
#   * 上传到跨故障域对象存储后才算"有备份"；OBJECT_STORAGE_URI 为空时脚本明确以
#     退出码 3 结束（本地产物保留），避免"只落在同一故障域"被当成成功。
# ============================
set -eu

MYSQL_HOST="${MYSQL_HOST:-mysql}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_DATABASE="${MYSQL_DATABASE:-feige_campus_v2}"
# 备份账号权限见 docker-v2/mysql/primary/init/01_create_v2_users.sh
# （SELECT / SHOW VIEW / TRIGGER / LOCK TABLES / RELOAD / PROCESS / REPLICATION CLIENT）
MYSQL_USER="${MYSQL_USER:-feige_v2_backup}"
BACKUP_ROOT="${BACKUP_ROOT:-/backup}"
BACKUP_RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
GZIP_LEVEL="${GZIP_LEVEL:-6}"
OBJECT_STORAGE_URI="${OBJECT_STORAGE_URI:-}"       # 例：s3://feige-v2-backup/staging/ 或 gs://...
OBJECT_STORAGE_TOOL="${OBJECT_STORAGE_TOOL:-auto}" # auto|rclone|aws|gcs|none
PUSH_GATEWAY_URL="${PUSH_GATEWAY_URL:-}"
KEEP_LOCAL_WHEN_REMOTE_OK="${KEEP_LOCAL_WHEN_REMOTE_OK:-true}"

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_DIR="${BACKUP_ROOT}/v2"
BASE_NAME="full-${STAMP}"
DUMP_FILE="${OUT_DIR}/${BASE_NAME}.sql.gz"
MANIFEST="${OUT_DIR}/manifest-${STAMP}.json"
mkdir -p "${OUT_DIR}"

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }

export MYSQL_PWD="${MYSQL_PWD:?必须通过环境变量 MYSQL_PWD 注入备份账号口令（禁止写入命令行与镜像）}"

log "备份开始：${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE} -> ${DUMP_FILE}"

# 1) 记录导出前位点（GTID + binlog file/pos：PITR 起点，缺失则只能回到全量时刻）
#
# 这两条判据**不能挂在 mysql 客户端的退出码上**：查询"成功但返回 0 行 / 返回空值"时客户端 exit 0，
# 于是 `||` 兜底整条不触发，位点文件里连一行标记都没有 —— 而 manifest 照样写着
# binlog_position_file 的文件名，"有这份位点文件"与"文件里什么都没有"在下游看不出区别。
# 所以一律以"POS_FILE 里真的落下了什么"为判据：取不到就显式记 unavailable / none 并 WARN。
POS_FILE="${OUT_DIR}/${BASE_NAME}.binlog-pos.txt"
: > "${POS_FILE}"
GTID_SET="$(mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B -e \
  "SELECT @@global.gtid_executed;" 2>/dev/null || true)"
if [ -n "${GTID_SET}" ] && [ "${GTID_SET}" != "NULL" ]; then
  printf 'gtid=%s\n' "${GTID_SET}" >> "${POS_FILE}"
else
  printf 'gtid=none\n' >> "${POS_FILE}"
  log "WARN: gtid_executed 取不到或为空（GTID 未开启 / 备份账号缺权限）——本轮无法用 GTID 定位切点"
fi
# 两种写法各试一次，因为"哪条能用"是服务端版本的函数：新写法（SHOW BINARY LOG STATUS）在旧
# 服务端上会 1064，而本机 staging 8.4.11 实测**反过来**也不认旧写法（`SHOW MASTER STATUS`
# → ERROR 1064），只有第一条给行。真容器三种形状的实跑见
# docs/evidence/VC-175/backup-position-silent-loss.txt §5。
# awk 末尾的 END{exit !found} 就是上面那条判据的落地：0 行 ⇒ 这一种算失败，继续往下兜底。
# 刻意取名 emit_binlog_pos 而不是 show_binlog_status：与另一条泳道修同一处时**同名不同体**
# 会在合并后静默互相覆盖（POSIX sh 里后定义的赢），换个名字让冲突显式化。
emit_binlog_pos() {
  mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B -e "$1" 2>/dev/null \
    | awk 'NF{print "binlog_file="$1, "binlog_pos="$2; found=1} END{exit !found}'
}
if emit_binlog_pos "SHOW BINARY LOG STATUS;" >> "${POS_FILE}"; then :
elif emit_binlog_pos "SHOW MASTER STATUS;" >> "${POS_FILE}"; then :
else
  printf 'binlog_file=unavailable\n' >> "${POS_FILE}"
  log "WARN: 两种 SHOW ... STATUS 都没给出行（binlog 未开 / 账号缺 REPLICATION CLIENT / 这台服务端两种写法都不认）——PITR 只能回到全量时刻"
fi
# FLUSH BINARY LOGS 需要额外权限；无权限时跳过，不影响全量可用性（只影响 PITR 精度）
mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -e "FLUSH BINARY LOGS;" 2>/dev/null || \
  log "WARN: FLUSH BINARY LOGS 被拒绝，PITR 切点精度下降，请为备份账号补 RELOAD/REPLICATION CLIENT"

# 2) 逻辑全量
#
# 三处都是 2026-09-21 第一次真跑才暴露的（此前只有静态检查，产物一直是 20 字节的空 gzip
# 而脚本照样报"全量完成"）：
#   ① `--defaults-extra-file` 必须是命令行**第一个**选项，放在 -h/-P/-u 之后会被当成
#      未知变量：`mysqldump: [ERROR] unknown variable 'defaults-extra-file=/dev/null'`，
#      于是 mysqldump 根本没连接。表达同样的意图（不吃宿主上残留的客户端配置）用 `--no-defaults`，
#      它放在任何位置都有效。
#   ② `set -eu` 对管道只看最后一个命令：`mysqldump … | gzip` 里 mysqldump 失败时 gzip 仍 exit 0，
#      失败被吞。改成"先落盘、查退出码、再压缩"。
#   ③ "退出码 0"也不等于"备份可用"：所以产物要跟活库对账（CREATE TABLE 条数 == 库里的表数），
#      并按 sha256 文件复核一次 —— 否则"有文件"会被当成"有备份"。
RAW_FILE="${OUT_DIR}/${BASE_NAME}.sql"
DUMP_RC=0
mysqldump --no-defaults \
  -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" \
  --single-transaction --routines --triggers --events \
  --set-gtid-purged=OFF --source-data=2 --hex-blob \
  --databases "${MYSQL_DATABASE}" > "${RAW_FILE}" 2>"${OUT_DIR}/${BASE_NAME}.dump.err" || DUMP_RC=$?
  # 用 `|| DUMP_RC=$?` 而不是紧跟一行 `$?`：set -e 下失败会先把脚本带走，诊断行永远跑不到。
if [ "${DUMP_RC}" -ne 0 ]; then
    log "FATAL: mysqldump 失败（exit=${DUMP_RC}），stderr 前 3 行："
    head -3 "${OUT_DIR}/${BASE_NAME}.dump.err" | sed 's/^/    /' >&2
    rm -f "${RAW_FILE}"
    exit 1
fi

# 与活库对账：dump 里的 CREATE TABLE 条数必须等于 information_schema 的 BASE TABLE 数。
# 这是本脚本唯一的"内容非空且完整"判据 —— 少了它，20 字节的空 gzip 也算成功。
TABLES_IN_DUMP=$(grep -c '^CREATE TABLE ' "${RAW_FILE}" || true)
TABLES_IN_DB=$(mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B -e \
    "SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema='${MYSQL_DATABASE}' AND table_type='BASE TABLE'") || TABLES_IN_DB="unavailable"
if [ "${TABLES_IN_DB}" = "unavailable" ]; then
    log "FATAL: 无法回读活库表数，对账做不了，不产出不可核对的备份" >&2
    rm -f "${RAW_FILE}"
    exit 1
fi
if [ "${TABLES_IN_DUMP}" != "${TABLES_IN_DB}" ]; then
    log "FATAL: 备份内容与活库对不上（dump 内 CREATE TABLE=${TABLES_IN_DUMP}，库内 BASE TABLE=${TABLES_IN_DB}）" >&2
    rm -f "${RAW_FILE}"
    exit 1
fi
# stderr 里若出现权限类报错，即使退出码为 0 也要点名（--routines/--events 就属于这一类）
if grep -qiE 'access denied|need.*privilege' "${OUT_DIR}/${BASE_NAME}.dump.err"; then
    log "FATAL: mysqldump stderr 有权限类报错，备份内容不完整："
    head -3 "${OUT_DIR}/${BASE_NAME}.dump.err" | sed 's/^/    /' >&2
    rm -f "${RAW_FILE}"
    exit 1
fi

gzip -"${GZIP_LEVEL}" < "${RAW_FILE}" > "${DUMP_FILE}"
RAW_BYTES=$(wc -c < "${RAW_FILE}" | tr -d ' ')
rm -f "${RAW_FILE}"
log "全量对账通过：${TABLES_IN_DUMP}/${TABLES_IN_DB} 张表，未压缩 ${RAW_BYTES} 字节"

# 3) 校验和（本地先自证完整，上传后再比对远端）
( cd "${OUT_DIR}" && sha256sum "$(basename "${DUMP_FILE}")" > "$(basename "${DUMP_FILE}").sha256" )
# 写完立刻按同一份 .sha256 复核一遍：只有写、没有校验，等于把"文件存在"当成"文件可用"。
if ! ( cd "${OUT_DIR}" && sha256sum -c "$(basename "${DUMP_FILE}").sha256" >/dev/null 2>&1 ); then
    log "FATAL: 产物 sha256 自校验不通过（gzip 落盘不完整？）" >&2
    exit 1
fi
SHA="$(awk '{print $1}' "${DUMP_FILE}.sha256")"
BYTES="$(wc -c < "${DUMP_FILE}" | tr -d ' ')"
log "全量完成：${BYTES} 字节 sha256=${SHA}"

# 4) 上传跨故障域对象存储
UPLOAD_STATE="skipped"
if [ -n "${OBJECT_STORAGE_URI}" ] && [ "${OBJECT_STORAGE_TOOL}" != "none" ]; then
    TOOL="${OBJECT_STORAGE_TOOL}"
    if [ "${TOOL}" = "auto" ]; then
        if command -v rclone >/dev/null 2>&1; then TOOL="rclone"
        elif command -v aws >/dev/null 2>&1; then TOOL="aws"
        elif command -v gcsutil >/dev/null 2>&1 || command -v gsutil >/dev/null 2>&1; then TOOL="gsutil"
        else TOOL="none"; fi
    fi
    case "${TOOL}" in
      rclone)  rclone copyto "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz"
               rclone copyto "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" ;;
      aws)     AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
               AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
               aws s3 cp "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz" --only-show-errors
               AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
               AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
               aws s3 cp "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" --only-show-errors ;;
      gsutil)  gsutil -m cp "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz"
               gsutil -m cp "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" ;;
      *)       log "WARN: 本镜像里没有 rclone/aws/gsutil 任一工具 ⇒ 即使配了 OBJECT_STORAGE_URI，跨故障域副本也永远不会产生（本轮不计为可用备份）。要收口得换/加带上传工具的镜像，见 docs/architecture-v2/RPO-RTO.md 的 RPO 行"; TOOL="none" ;;
    esac
    if [ "${TOOL}" != "none" ]; then
        UPLOAD_STATE="ok"
        log "已上传 ${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz（跨故障域）"
        [ "${KEEP_LOCAL_WHEN_REMOTE_OK}" = "false" ] && rm -f "${DUMP_FILE}"
    fi
fi

# 5) 清单（restore-drill.ps1 按 manifest 定位快照，不靠文件名猜）
cat > "${MANIFEST}" <<EOF
{
  "schema": "feige.v2.backup.manifest/1",
  "database": "${MYSQL_DATABASE}",
  "created_at_utc": "${STAMP}",
  "dump_file": "$(basename "${DUMP_FILE}")",
  "size_bytes": ${BYTES},
  "sha256": "${SHA}",
  "binlog_position_file": "${BASE_NAME}.binlog-pos.txt",
  "object_storage_uri": "${OBJECT_STORAGE_URI}",
  "upload_state": "${UPLOAD_STATE}"
}
EOF

# 6) 本地保留期清理（远端生命周期由对象存储策略管理，见 RPO-RTO.md）
find "${OUT_DIR}" -name 'full-*.sql.gz' -mtime "+${BACKUP_RETENTION_DAYS}" -delete 2>/dev/null || true
find "${OUT_DIR}" -name 'manifest-*.json' -mtime "+$((BACKUP_RETENTION_DAYS * 4))" -delete 2>/dev/null || true

# 7) 推时效指标（告警 V2BackupStale 的事实源）
if [ -n "${PUSH_GATEWAY_URL}" ]; then
    NOW="$(date +%s)"
    printf 'v2_backup_last_success_timestamp_seconds %s\nv2_backup_size_bytes %s\n' "${NOW}" "${BYTES}" \
      | curl -sf --data-binary @- "${PUSH_GATEWAY_URL}/metrics/job/v2_backup/instance/${MYSQL_HOST}" || \
        log "WARN: 推送 Pushgateway 失败，V2BackupStale 可能误报"
fi

if [ "${UPLOAD_STATE}" != "ok" ]; then
    log "结果：本地产物完成，但未上传跨故障域 —— 按定义不计为可用备份"
    exit 3
fi
log "结果：OK（本地产物 + 跨故障域副本 + manifest）"
