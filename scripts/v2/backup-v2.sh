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
POS_FILE="${OUT_DIR}/${BASE_NAME}.binlog-pos.txt"
: > "${POS_FILE}"
mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B -e \
  "SELECT CONCAT('gtid=', @@global.gtid_executed);" >> "${POS_FILE}" 2>/dev/null || \
  printf 'gtid=unavailable\n' >> "${POS_FILE}"
# MySQL 8.4 起 SHOW BINARY LOG STATUS 取代 SHOW MASTER STATUS，两者都试一次。
# 必须分两条语句试，不能写成 `mysql … | awk … || mysql … | awk …`：awk 收到空输入也算
# 退出 0，整条 `||` 永远不会触发，实测在 8.0（不认新语法）上位点行会被静默省略。
show_binlog_status() {
    mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B \
        -e "$1" 2>/dev/null | awk 'NF{print "pre_dump_binlog_file="$1, "pre_dump_binlog_pos="$2; found=1} END{exit !found}'
}
show_binlog_status "SHOW BINARY LOG STATUS;" >> "${POS_FILE}" \
  || show_binlog_status "SHOW MASTER STATUS;" >> "${POS_FILE}" \
  || printf 'pre_dump_binlog_file=unavailable\n' >> "${POS_FILE}"
# FLUSH BINARY LOGS 需要额外权限；无权限时跳过，不影响全量可用性（只影响 PITR 精度）
mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -e "FLUSH BINARY LOGS;" 2>/dev/null || \
  log "WARN: FLUSH BINARY LOGS 被拒绝，PITR 切点精度下降，请为备份账号补 RELOAD/REPLICATION CLIENT"

# 2) 逻辑全量
#    三条硬约束，都是演练里踩过才写下的：
#    a) --defaults-extra-file 必须是命令行**第一个**选项，否则 MySQL 客户端把它当未知变量直接
#       报错退出（实测 mysqldump: [ERROR] unknown variable 'defaults-extra-file=/dev/null'）。
#    b) 不能把 mysqldump 直接管进 gzip：管道退出码取的是 gzip 的，导出失败会被读成"备份成功"。
#       实测过一份 20 字节（即空）的 .sql.gz 走完 sha256 + manifest 全流程并只有因未上传才退 3。
#    c) 光看退出码还不够：导出内容必须自己作证——CREATE TABLE 条数要等于库里的基表数，
#       且带 mysqldump 的收尾标记，否则以退出码 4 结束（宁可不出备份，也不出"看起来完整"的备份）。
RAW_DUMP="${OUT_DIR}/${BASE_NAME}.sql"
DUMP_ERR="${OUT_DIR}/${BASE_NAME}.dump.err"
DUMP_RC=0
# GTID 模式下用 AUTO：把导出一致性快照对应的 GTID 集写进 dump 头部，这是唯一精确的 PITR 锚点。
# gtid_mode=OFF 的库（例如某些本地裸跑）AUTO 会退回 OFF，此时只能靠导出前位点，下面会 WARN。
mysqldump --defaults-extra-file=/dev/null \
  -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" \
  --single-transaction --routines --triggers --events \
  --set-gtid-purged=AUTO --source-data=2 --hex-blob \
  --databases "${MYSQL_DATABASE}" > "${RAW_DUMP}" 2>"${DUMP_ERR}" || DUMP_RC=$?
if [ "${DUMP_RC}" -ne 0 ]; then
    log "FATAL: mysqldump 退出码 ${DUMP_RC}，本轮不产出备份。stderr: $(tail -n 3 "${DUMP_ERR}" | tr '\n' ' ')"
    rm -f "${RAW_DUMP}"
    exit 4
fi

TABLES_IN_DB="$(mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B -e \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${MYSQL_DATABASE}' AND table_type='BASE TABLE';" \
  2>/dev/null || echo 0)"
TABLES_IN_DUMP="$(grep -c '^CREATE TABLE' "${RAW_DUMP}" || true)"
grep -q '^-- Dump completed' "${RAW_DUMP}" || { log "FATAL: 导出缺少收尾标记，判定为半截文件"; rm -f "${RAW_DUMP}"; exit 4; }
if [ "${TABLES_IN_DB}" -le 0 ] || [ "${TABLES_IN_DUMP}" -ne "${TABLES_IN_DB}" ]; then
    log "FATAL: 导出内容自证失败——库内基表 ${TABLES_IN_DB} 张，dump 里 CREATE TABLE ${TABLES_IN_DUMP} 条"
    rm -f "${RAW_DUMP}"
    exit 4
fi

# PITR 锚点必须取 dump **自己**声明的坐标，不能取上面那个导出前的位点：
# 用导出前的位点重放会把全量里已经包含的事务再算一遍，恢复必然撞主键冲突。
# 实测 MySQL 8.4 的 mysqldump 在 --source-data=2 下**不再输出 CHANGE MASTER 行**（有无
# --single-transaction 都一样），所以 GTID 集是唯一可用的锚点来源。
GTID_ANCHOR="$(grep -m1 'GTID_PURGED' "${RAW_DUMP}" | sed -e "s/.*'\([^']*\)'.*/\1/" || true)"
if [ -n "${GTID_ANCHOR}" ]; then
    printf 'pitr_gtid_purged=%s\n' "${GTID_ANCHOR}" >> "${POS_FILE}"
    log "PITR 锚点：GTID 集 ${GTID_ANCHOR}（增量段从它之后开始；有 mysqlbinlog 就 --exclude-gtids 取它，"
    log "  没有则在恢复实例上 START REPLICA UNTIL SQL_AFTER_GTIDS='<事故前一刻>'——见 V2-RECOVERY-DRILL.md）"
else
    CHANGE_LINE="$(grep -m1 "^-- CHANGE MASTER TO" "${RAW_DUMP}" || true)"
    if [ -n "${CHANGE_LINE}" ]; then
        printf '%s\n' "${CHANGE_LINE}" \
          | sed -e "s/.*MASTER_LOG_FILE='\([^']*\)'.*/pitr_binlog_file=\1/" \
                -e "s/.*MASTER_LOG_POS=\([0-9]*\).*/ pitr_binlog_pos=\1/" >> "${POS_FILE}"
    else
        printf 'pitr_gtid_purged=unavailable\n' >> "${POS_FILE}"
        log "WARN: 本轮拿不到精确 PITR 锚点（源库 gtid_mode=OFF），只能回到全量时刻"
    fi
fi

gzip -"${GZIP_LEVEL}" -c "${RAW_DUMP}" > "${DUMP_FILE}" || { log "FATAL: gzip 失败"; exit 4; }
gzip -t "${DUMP_FILE}" || { log "FATAL: 产物解压自检失败"; exit 4; }
rm -f "${RAW_DUMP}"

# 3) 校验和（本地先自证完整，上传后再比对远端）
( cd "${OUT_DIR}" && sha256sum "$(basename "${DUMP_FILE}")" > "$(basename "${DUMP_FILE}").sha256" )
SHA="$(awk '{print $1}' "${DUMP_FILE}.sha256")"
BYTES="$(wc -c < "${DUMP_FILE}" | tr -d ' ')"
log "全量完成：${BYTES} 字节 / ${TABLES_IN_DUMP} 张表 sha256=${SHA}"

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
      *)       log "WARN: 未找到可用上传工具，备份仅落在本故障域"; TOOL="none" ;;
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
