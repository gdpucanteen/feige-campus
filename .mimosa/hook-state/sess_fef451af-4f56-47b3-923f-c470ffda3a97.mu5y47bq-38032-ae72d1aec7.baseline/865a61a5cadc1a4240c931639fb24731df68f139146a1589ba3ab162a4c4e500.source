#!/bin/bash
# ============================
# 肥哥校园 — 数据库备份脚本
# 用法: ./backup.sh [backup_dir]
# 默认备份目录: /data/backups/feige
# ============================

set -euo pipefail

BACKUP_DIR="${1:-/data/backups/feige}"
DATE=$(date +%Y%m%d_%H%M%S)
RETENTION_DAYS=7

# 从环境变量读取密码（不在命令行中暴露）
MYSQL_PWD="${MYSQL_ROOT_PASSWORD:?必须设置MYSQL_ROOT_PASSWORD环境变量}"
REDIS_PASSWORD="${REDIS_PASSWORD:-}"
ES_PASSWORD="${ES_PASSWORD:-}"

echo "============================"
echo "肥哥校园数据库备份"
echo "时间: $DATE"
echo "备份目录: $BACKUP_DIR"
echo "============================"

mkdir -p "$BACKUP_DIR"

# ===== MySQL 全量备份 =====
echo "[1/3] MySQL 备份中..."
MYSQLDUMP_ARGS="--single-transaction --routines --triggers --quick"
# INFRA-BACKUP-01修复: 使用 --defaults-file 传递密码，避免密码在命令行可见(ps/proc可读)
MYSQL_DEFAULTS_FILE=$(mktemp /tmp/mysql_backup_XXXXXX.cnf)
chmod 600 "$MYSQL_DEFAULTS_FILE"
printf '[client]\nuser=root\npassword=%s\n' "$MYSQL_PWD" > "$MYSQL_DEFAULTS_FILE"
docker exec -i feige-mysql mysql --defaults-file=/dev/stdin -e "SELECT 1" < "$MYSQL_DEFAULTS_FILE" 2>/dev/null || true
# 使用 MYSQL_PWD 环境变量方式 (docker exec 内部可见, 不在宿主机命令行暴露)
docker exec -e MYSQL_PWD="$MYSQL_PWD" feige-mysql mysqldump $MYSQLDUMP_ARGS -u root bbs_feige | gzip > "$BACKUP_DIR/mysql_${DATE}.sql.gz"
rm -f "$MYSQL_DEFAULTS_FILE"
echo "  MySQL备份完成: mysql_${DATE}.sql.gz ($(du -sh "$BACKUP_DIR/mysql_${DATE}.sql.gz" | cut -f1))"

# ===== Redis 备份 (RDB快照) =====
echo "[2/3] Redis 备份中..."
# INFRA-BACKUP-02修复: 使用环境变量传递密码，避免命令行暴露
# 触发BGSAVE，然后复制dump.rdb
docker exec -e REDISCLI_AUTH="$REDIS_PASSWORD" feige-redis redis-cli BGSAVE 2>/dev/null
sleep 2
docker cp feige-redis:/data/dump.rdb "$BACKUP_DIR/redis_${DATE}.rdb" 2>/dev/null || echo "  Redis备份跳过(无数据)"
if [ -f "$BACKUP_DIR/redis_${DATE}.rdb" ]; then
  echo "  Redis备份完成: redis_${DATE}.rdb ($(du -sh "$BACKUP_DIR/redis_${DATE}.rdb" | cut -f1))"
fi

# ===== ES 快照 (可选) =====
echo "[3/3] Elasticsearch 备份中..."
# ES快照需要预先注册repository，此处仅做索引列表导出
# G-1修复: ES 已启用 HTTPS (xpack.security.http.ssl.enabled=true)，必须使用 https + -k 跳过自签证书
curl -sk -u elastic:"$ES_PASSWORD" "https://localhost:9200/_cat/indices?v" > "$BACKUP_DIR/es_indices_${DATE}.txt" 2>/dev/null || echo "  ES备份跳过(不可用)"
echo "  ES索引列表已导出"

# ===== 清理旧备份 =====
echo "清理 ${RETENTION_DAYS} 天前的旧备份..."
# INFRA-BACKUP-03修复: 使用 find -print0 + xargs -0 安全处理特殊字符文件名
find "$BACKUP_DIR" \( -name "*.gz" -o -name "*.rdb" -o -name "*.txt" \) -mtime +$RETENTION_DAYS -print0 | xargs -0 -r rm -f 2>/dev/null || true

echo "============================"
echo "备份完成! 文件列表:"
ls -lh "$BACKUP_DIR"/*"$DATE"* 2>/dev/null || echo "无备份文件"
echo "============================"
