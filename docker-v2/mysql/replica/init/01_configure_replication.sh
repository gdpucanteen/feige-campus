#!/bin/bash
# ============================================
# 副本接入主库（profile: mysql-ha）
# 由 /docker-entrypoint-initdb.d 在副本空库阶段执行：
#   1) 等待主库可达；
#   2) 以 GTID 自动定位建立复制通道（跳过从库自行执行迁移的危险路径）；
#   3) 只启动 IO/SQL 线程，不写任何业务数据。
# 本脚本不修改主库账本，也不会覆盖已有快照。
# ============================================
set -euo pipefail

: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未注入}"
: "${REPLICATION_PASSWORD:?REPLICATION_PASSWORD 未注入}"

SOURCE_HOST="${SOURCE_HOST:-mysql}"
SOURCE_PORT="${SOURCE_PORT:-3306}"

echo "等待主库 ${SOURCE_HOST}:${SOURCE_PORT} 就绪..."
until mysqladmin ping -h "${SOURCE_HOST}" -P "${SOURCE_PORT}" --silent 2>/dev/null; do
    sleep 3
done

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<EOSQL
    CHANGE REPLICATION SOURCE TO
        SOURCE_HOST = '${SOURCE_HOST}',
        SOURCE_PORT = ${SOURCE_PORT},
        SOURCE_USER = 'feige_v2_replicator',
        SOURCE_PASSWORD = '${REPLICATION_PASSWORD}',
        SOURCE_AUTO_POSITION = 1,
        SOURCE_SSL = 1,
        GET_SOURCE_PUBLIC_KEY = 1,
        SOURCE_RETRY_COUNT = 86400,
        SOURCE_CONNECT_RETRY = 5;
EOSQL

echo "复制通道已建立（尚未 START REPLICA，由运维在维护窗口显式启动：)"
echo "  docker compose -f docker-v2/docker-compose.yml --profile mysql-ha exec mysql-replica \\"
echo "    mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" -e \"START REPLICA; SHOW REPLICA STATUS\\G\""
