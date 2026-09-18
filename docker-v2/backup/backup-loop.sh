#!/bin/sh
# backup 容器的循环入口：周期调用 scripts/v2/backup-v2.sh（挂载在 /opt/v2）。
# 退出码语义必须被保留：
#   0  全量 + 跨故障域副本 + manifest 全部成功
#   3  本地产物成功但未上传（按定义不计为可用备份，日志按 WARN 输出）
#   其他 备份失败 —— 由 compose 的重启策略继续下一轮，不静默退出
set -u

BACKUP_SCRIPT="${BACKUP_SCRIPT:-/opt/v2/backup-v2.sh}"
INTERVAL_SECONDS="${BACKUP_INTERVAL_SECONDS:-900}"

if [ ! -f "${BACKUP_SCRIPT}" ]; then
    echo "找不到 ${BACKUP_SCRIPT}（需把 scripts/v2 挂载到 /opt/v2）" >&2
    exit 2
fi

echo "备份守护启动：每 ${INTERVAL_SECONDS}s 执行一次 ${BACKUP_SCRIPT}"
while :; do
    sh "${BACKUP_SCRIPT}"
    RC=$?
    case "${RC}" in
      0) echo "本轮备份：OK（含跨故障域副本）" ;;
      3) echo "本轮备份：本地产物完成，但未上传对象存储 —— 不计为可用备份" ;;
      *) echo "本轮备份：失败 rc=${RC}，30s 后重试" ; sleep 30; continue ;;
    esac
    sleep "${INTERVAL_SECONDS}"
done
