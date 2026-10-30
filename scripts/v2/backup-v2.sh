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
#   * 上传到跨故障域对象存储后才算"有备份"；以下三种"未成功上传"都以退出码 3 结束
#     （本地产物保留）：OBJECT_STORAGE_URI 为空（skipped）、上传后读回不符（mismatch）、
#     上传过程本身失败（failed，2026-10-20 起不再继承工具退出码 5 且必写 manifest）。
#     这样 runbook 只需判 exit 3，不会把"连接失败"误读成未知错误。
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
# 上传重试策略：整轮备份由 backup-loop.sh 周期重跑，单次上传不应无限等（2026-10-20 实测：
# 不可达端点时 rclone 默认 3×10 重试单条命令约 11 分钟，两条命令串跑 22 分钟才 exit 3）。
# 默认 2 次重试 × 3 次低层重试；可用 BACKUP_RCLONE_RETRIES / BACKUP_RCLONE_LOW_LEVEL_RETRIES 覆盖。
BACKUP_RCLONE_RETRIES="${BACKUP_RCLONE_RETRIES:-2}"
BACKUP_RCLONE_LOW_LEVEL_RETRIES="${BACKUP_RCLONE_LOW_LEVEL_RETRIES:-3}"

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
# MySQL 8.4 起 SHOW BINARY LOG STATUS 取代 SHOW MASTER STATUS，两者都试一次（位点词表沿用本仓
# V2-RECOVERY-DRILL.md 登记的 pre_dump_binlog_file/pre_dump_binlog_pos 一套，不并存第二套词表）。
# 必须分两条语句试，不能写成 `mysql … | awk … || mysql … | awk …`：awk 收到空输入也算
# 退出 0，整条 `||` 永远不会触发，实测在 8.0（不认新语法）上位点行会被静默省略。
show_binlog_status() {
    mysql -h "${MYSQL_HOST}" -P "${MYSQL_PORT}" -u "${MYSQL_USER}" -N -B \
        -e "$1" 2>/dev/null | awk 'NF{print "pre_dump_binlog_file="$1, "pre_dump_binlog_pos="$2; found=1} END{exit !found}'
}
show_binlog_status "SHOW BINARY LOG STATUS;" >> "${POS_FILE}" \
  || show_binlog_status "SHOW MASTER STATUS;" >> "${POS_FILE}" \
  || { printf 'pre_dump_binlog_file=unavailable\n' >> "${POS_FILE}"; log "WARN: 两种 SHOW ... STATUS 都没给出行（binlog 未开 / 账号缺 REPLICATION CLIENT / 服务端两种写法都不认）——PITR 只能回到全量时刻"; }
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

# stderr 里若出现权限类报错，即使退出码为 0 也要点名（--routines/--events 就属于这一类）。
# （与 L8 泳道对同一 P0 的修法合并：主体沿用本侧 PITR 锚点实现，此判据自 L8 移植。）
if grep -qiE 'access denied|need.*privilege' "${OUT_DIR}/${BASE_NAME}.dump.err"; then
    log "FATAL: mysqldump stderr 有权限类报错，备份内容不完整："
    head -3 "${OUT_DIR}/${BASE_NAME}.dump.err" | sed 's/^/    /' >&2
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

log "全量对账通过：${TABLES_IN_DUMP}/${TABLES_IN_DB} 张表，产物进入压缩与校验"
gzip -"${GZIP_LEVEL}" -c "${RAW_DUMP}" > "${DUMP_FILE}" || { log "FATAL: gzip 失败"; exit 4; }
gzip -t "${DUMP_FILE}" || { log "FATAL: 产物解压自检失败"; exit 4; }
rm -f "${RAW_DUMP}"

# 3) 校验和（本地先自证完整，上传后再比对远端）
( cd "${OUT_DIR}" && sha256sum "$(basename "${DUMP_FILE}")" > "$(basename "${DUMP_FILE}").sha256" )
# 写完立刻按同一份 .sha256 复核一遍：只有写、没有校验，等于把"文件存在"当成"文件可用"。
if ! ( cd "${OUT_DIR}" && sha256sum -c "$(basename "${DUMP_FILE}").sha256" >/dev/null 2>&1 ); then
    log "FATAL: 产物 sha256 自校验不通过（gzip 落盘不完整？）" >&2
    exit 1
fi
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
    # 上传过程本身失败（连接拒绝/DNS/TLS/403/超时）必须收敛为 failed 状态，不能让 set -e
    # 直接带着工具退出码终止脚本：2026-10-20 实测不可达端点时 rclone 退出 5 → 脚本在写 manifest
    # 与 exit-3 语义之前中止，留下"有本地 dump、无 manifest、退出码 5"的三不像现场，
    # 与 runbook 里"exit 3 = 不计为可用备份"的承诺不一致。
    # 注意：if ! { … } 会抑制 set -e，所以两条命令必须用 && 串联而不是换行并列——
    # 否则第一条（dump）失败后仍会执行第二条（sha256）并再跑满一轮重试，失败检测时间翻倍。
    if ! {
      case "${TOOL}" in
        rclone)  rclone copyto "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz" \
                     --retries "${BACKUP_RCLONE_RETRIES}" --low-level-retries "${BACKUP_RCLONE_LOW_LEVEL_RETRIES}" \
                 && rclone copyto "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" \
                     --retries "${BACKUP_RCLONE_RETRIES}" --low-level-retries "${BACKUP_RCLONE_LOW_LEVEL_RETRIES}" ;;
        aws)     AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
                 AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
                 aws s3 cp "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz" --only-show-errors \
                 && AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
                 AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
                 aws s3 cp "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" --only-show-errors ;;
        gsutil)  gsutil -m cp "${DUMP_FILE}" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz" \
                 && gsutil -m cp "${DUMP_FILE}.sha256" "${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz.sha256" ;;
        *)       false ;;
      esac
    }; then
        if [ "${TOOL}" = "none" ]; then
            log "WARN: 本镜像里没有 rclone/aws/gsutil 任一工具 ⇒ 即使配了 OBJECT_STORAGE_URI，跨故障域副本也永远不会产生（本轮不计为可用备份）。要收口得换/加带上传工具的镜像，见 docs/architecture-v2/RPO-RTO.md 的 RPO 行"
        else
            UPLOAD_STATE="failed"
            log "FATAL: 上传到对象存储失败（TOOL=${TOOL} uri=${OBJECT_STORAGE_URI}）——本地产物保留，本轮不计为可用备份（不推 last_success 指标）" >&2
        fi
    fi
    if [ "${TOOL}" != "none" ] && [ "${UPLOAD_STATE}" != "failed" ]; then
        # 上传后必须读回远端比对（fullaudit-20261006 D-FA-088）：整包回读哈希的带宽翻倍
        # 留给 restore-drill 全量核；这里读回 sidecar 校验和 + 远端文件大小——两者都符合
        # 才计为可用副本。不符时不删本地产物，UPLOAD_STATE=mismatch 走 exit 3 的
        # "不计为可用备份"语义，恢复操作者不会被假副本骗到。
        REMOTE_BASE="${OBJECT_STORAGE_URI%/}/${BASE_NAME}.sql.gz"
        case "${TOOL}" in
          rclone) REMOTE_SHA="$(rclone cat "${REMOTE_BASE}.sha256" 2>/dev/null | awk '{print $1}')"
                  REMOTE_BYTES="$(rclone ls "${REMOTE_BASE}" 2>/dev/null | awk '{print $1}' | head -n1)" ;;
          aws)    REMOTE_SHA="$(AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
                      AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
                      aws s3 cp "${REMOTE_BASE}.sha256" - 2>/dev/null | awk '{print $1}')"
                  REMOTE_BYTES="$(AWS_ACCESS_KEY_ID="${OBJECT_STORAGE_ACCESS_KEY:-}" \
                      AWS_SECRET_ACCESS_KEY="${OBJECT_STORAGE_SECRET_KEY:-}" \
                      aws s3 ls "${REMOTE_BASE}" 2>/dev/null | awk '{print $3}' | head -n1)" ;;
          gsutil) REMOTE_SHA="$(gsutil cat "${REMOTE_BASE}.sha256" 2>/dev/null | awk '{print $1}')"
                  REMOTE_BYTES="$(gsutil du "${REMOTE_BASE}" 2>/dev/null | awk '{print $1}' | head -n1)" ;;
        esac
        if [ "${REMOTE_SHA}" = "${SHA}" ] && [ -n "${REMOTE_BYTES}" ] && [ "${REMOTE_BYTES}" = "${BYTES}" ]; then
            UPLOAD_STATE="ok"
            log "已上传 ${REMOTE_BASE}（跨故障域）并读回比对通过 sha256=${REMOTE_SHA} bytes=${REMOTE_BYTES}"
            [ "${KEEP_LOCAL_WHEN_REMOTE_OK}" = "false" ] && rm -f "${DUMP_FILE}"
        else
            UPLOAD_STATE="mismatch"
            log "FATAL: 上传后读回比对不符 sha256 本地=${SHA} 远端=${REMOTE_SHA:-<空>}；bytes 本地=${BYTES} 远端=${REMOTE_BYTES:-<空>} —— 本地产物保留，本轮不计为可用备份" >&2
        fi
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

# 7) 只有"跨故障域副本已就绪"才推时效指标（告警 V2BackupStale 的事实源）。
#    此前先推指标再 exit 3：只落本地/上传不完整时也会刷新 last_success，
#    V2BackupStale / V2BackupAgeMetricMissing 因此永远绿——"备份假成功"比没备份更危险。
if [ "${UPLOAD_STATE}" != "ok" ]; then
    log "结果：本地产物完成，但未上传跨故障域 —— 按定义不计为可用备份（不推 last_success 指标）"
    exit 3
fi
if [ -n "${PUSH_GATEWAY_URL}" ]; then
    NOW="$(date +%s)"
    # 两条指标各写一行独立的 printf：把第二个名字接在字面量 \n 后面会让
    # check-metric-emission 的"引号开头"识别式看不见它（v2_backup_size_bytes 曾被误报为缺口）。
    { printf 'v2_backup_last_success_timestamp_seconds %s\n' "${NOW}"
      printf 'v2_backup_size_bytes %s\n' "${BYTES}"
    } | curl -sf --data-binary @- "${PUSH_GATEWAY_URL}/metrics/job/v2_backup/instance/${MYSQL_HOST}" || \
        log "WARN: 推送 Pushgateway 失败，V2BackupStale 可能误报"
fi
log "结果：OK（本地产物 + 跨故障域副本 + manifest）"
