#!/bin/bash
# ============================================
# 副本接入主库（profile: mysql-ha）
# 由 /docker-entrypoint-initdb.d 在副本空库阶段执行：
#   1) 等待主库可达且复制账号真的能登录；
#   2) 以 GTID 自动定位建立复制通道（跳过从库自行执行迁移的危险路径）；
#   3) 只启动 IO/SQL 线程，不写任何业务数据。
# 本脚本不修改主库账本，也不会覆盖已有快照。
#
# 与主库 init 脚本共用同一条纪律（见 01_create_v2_users.sh 顶部）：
# 探测用真查询、等待有上限、结尾回读断言。initdb.d 只在卷的第一次启动执行，
# 这里静默失败的话，"副本没在复制"会一直看不见到下次重建卷。
# ============================================
set -euo pipefail

: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未注入}"
: "${REPLICATION_PASSWORD:?REPLICATION_PASSWORD 未注入}"

SOURCE_HOST="${SOURCE_HOST:-mysql}"
SOURCE_PORT="${SOURCE_PORT:-3306}"

# 探测必须用真查询而不是 mysqladmin ping：ping 判的是"有没有应答"，认证被拒时同样 exit 0
# （本机 mysql:8.4.11 实测：MYSQL_PWD=definitely-wrong mysqladmin ping -h 127.0.0.1 -s → 0）。
# 用复制账号登录一次性覆盖 网络可达 + 主库已建该账号 + 两边密码一致。
# 上限 60 次 × 3s = 180s：超时是**失败**而不是无限等待——无限等待会让容器一直停在
# starting，而 initdb.d 只有一次机会，之后再没人回头看。
echo "等待主库 ${SOURCE_HOST}:${SOURCE_PORT} 上的复制账号 feige_v2_replicator 可登录..."
attempt=0
until MYSQL_PWD="${REPLICATION_PASSWORD}" mysql \
        -h "${SOURCE_HOST}" -P "${SOURCE_PORT}" --connect-timeout=5 \
        -u feige_v2_replicator -N -B -e 'SELECT 1' >/dev/null 2>&1; do
    attempt=$((attempt + 1))
    if [ "${attempt}" -ge 60 ]; then
        echo "FATAL: 等不到 ${SOURCE_HOST}:${SOURCE_PORT} 接受 feige_v2_replicator 登录（已试 ${attempt} 次）" >&2
        echo "       最常见原因：主库容器初始化时没有注入 MYSQL_REPLICATION_PASSWORD，因此没建复制账号；" >&2
        echo "       或主库仍在初始化。注意主库的 initdb.d 只在数据卷第一次启动时执行。" >&2
        exit 1
    fi
    sleep 3
done
echo "主库就绪（第 $((attempt + 1)) 次探测成功）。"

# 本地 root 一律用 MYSQL_PWD 传密码，不落 argv（与官方 entrypoint 的 passfile 同一个理由）
MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql -u root <<EOSQL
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

# 结尾回读：语句"没报错"不等于通道建上了（CHANGE REPLICATION SOURCE 写的是复制元数据表，
# 副本的 super_read_only 会把它拒成什么样子，只有真跑一次才知道）。
CONFIGURED=$(MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql -u root -N -B -e \
    "SELECT COUNT(*) FROM performance_schema.replication_connection_configuration
      WHERE HOST = '${SOURCE_HOST}' AND PORT = ${SOURCE_PORT}")
if [ "${CONFIGURED}" != "1" ]; then
    echo "FATAL: 复制通道未建立（回读 replication_connection_configuration 得到 '${CONFIGURED}'，期望 1）" >&2
    exit 1
fi

echo "复制通道已建立并回读确认（尚未 START REPLICA，由运维在维护窗口显式启动：)"
echo "  docker compose -f docker-v2/docker-compose.yml --profile mysql-ha exec mysql-replica \\"
echo "    mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" -e \"START REPLICA; SHOW REPLICA STATUS\\G\""
