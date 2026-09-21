#!/bin/bash
# ============================================
# 副本接入主库（profile: mysql-ha）
# 由 /docker-entrypoint-initdb.d 在副本空库阶段执行：
#   1) 等待主库可达且复制账号真的能登录；
#   2) 以 GTID 自动定位建立复制通道（跳过从库自行执行迁移的危险路径）；
#   3) 装上只读护栏（SET PERSIST，跨重启保留）；本脚本刻意**不** START REPLICA ——
#      回放线程由运维在维护窗口显式拉起，避免"副本被误当成可自动接管"的错觉。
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

# MySQL 8.4 对"复制账号的密码"有 32 字符上限，且只在 CHANGE REPLICATION SOURCE 这一步判：
# 主库那边 CREATE USER ... IDENTIFIED BY 用同样的长密码是**成功**的（实测 44 字符照建），
# 登录探测也成功 —— 于是失败点被推到本行，报 "ERROR 3056 (HY000) … exceeds the maximum
# length of 32 characters"，而 3056 在 initdb.d 里意味着 entrypoint 直接退出、容器重启、
# 第二次启动跳过整个 initdb.d ⇒ 复制通道永远不会存在。所以在这里先点名判掉。
if [ "${#REPLICATION_PASSWORD}" -gt 32 ]; then
    echo "FATAL: MYSQL_REPLICATION_PASSWORD 长度 ${#REPLICATION_PASSWORD} 超过 MySQL 复制账号的 32 字符上限" >&2
    echo "       （主库 feige_v2_replicator 已按这个长密码建号并能正常登录，只有这里会拒）" >&2
    echo "       处置：换一个 ≤32 字符的值，先在主库 ALTER USER 'feige_v2_replicator'@'%' IDENTIFIED BY '…'，" >&2
    echo "       再删除副本数据卷重跑本 profile。" >&2
    exit 1
fi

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

# 本地 root 用探测而不是假定：官方镜像首启的顺序是"临时服务器 → 镜像自己的 ALTER USER root /
# 建库 SQL → 再跑 /docker-entrypoint-initdb.d"（这个顺序是 2026-09-21 真跑 mysql-ha 反证出来的：
# 镜像自己那一步撞 1290 时，我的脚本一行 echo 都没打出来）。所以正常情况下跑到这里 root 密码
# 已经设上了；但探测保留，因为一旦镜像那一步因别的原因没跑成，假定"有密码"会让本脚本以
# 1045 退出、把真实原因盖在最后一行日志里 —— 探测则把"连不上"这件事点名说清楚。
CONN=(--protocol=socket --host=localhost --user=root)
can_connect() { MYSQL_PWD="$1" mysql "${CONN[@]}" -N -B -e 'SELECT 1' >/dev/null 2>&1; }
if can_connect "${MYSQL_ROOT_PASSWORD}"; then
    ROOT_PW="${MYSQL_ROOT_PASSWORD}"
elif can_connect ""; then
    ROOT_PW=""
    echo "warning: root@localhost 此刻是空密码 —— 镜像自己的设密步骤没生效，查上面几行日志。" >&2
else
    echo "FATAL: 临时服务器上以 root 连不上本机 MySQL（MYSQL_ROOT_PASSWORD 与空密码都被拒）" >&2
    exit 1
fi
run_sql() { MYSQL_PWD="${ROOT_PW}" mysql "${CONN[@]}" "$@"; }

run_sql <<EOSQL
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

# 结尾回读：语句"没报错"不等于通道建上了（CHANGE REPLICATION SOURCE 写的是复制元数据表）。
CONFIGURED=$(run_sql -N -B -e \
    "SELECT COUNT(*) FROM performance_schema.replication_connection_configuration
      WHERE HOST = '${SOURCE_HOST}' AND PORT = ${SOURCE_PORT}")
if [ "${CONFIGURED}" != "1" ]; then
    echo "FATAL: 复制通道未建立（回读 replication_connection_configuration 得到 '${CONFIGURED}'，期望 1）" >&2
    exit 1
fi

# 只读护栏改在这里装（原先烘在 conf.d 的 [mysqld] 里，会把镜像自己的设密步骤撞成 1290，
# 见 conf.d/my.cnf 的注释）。SET PERSIST 同时作用于当前会话与 mysqld-auto.cnf，
# 所以真实例一起来就是只读的，且跨重启保留；复制线程不受 read_only 影响，不影响回放。
run_sql <<EOSQL
    SET PERSIST super_read_only = ON;
EOSQL
# 回读判"生效"而不是判"元数据表说它被持久化了"：实测 performance_schema.variables_info
# 里的 VARIABLE_SOURCE=PERSISTED 要等服务重启后读 mysqld-auto.cnf 才出现，
# 在 SET PERSIST 之后的同一次首启里查它必然得到 0 —— 那是一条恒假的判据（本轮真跑撞见）。
# 跨重启持久这件事交给演练证明（重启后 @@super_read_only 仍为 1 才是证据）。
GUARD=$(run_sql -N -B -e "SELECT CONCAT(@@super_read_only, @@read_only)")
if [ "${GUARD}" != "11" ]; then
    echo "FATAL: 只读护栏没生效（@@super_read_only@@read_only='${GUARD}'，期望 '11'）" >&2
    exit 1
fi

echo "复制通道已建立、只读护栏已持久化（两项都回读确认；尚未 START REPLICA，由运维在维护窗口显式启动：)"
echo "  docker compose -f docker-v2/docker-compose.yml --profile mysql-ha exec mysql-replica \\"
echo "    mysql --protocol=socket -uroot -p\"\$MYSQL_ROOT_PASSWORD\" -e \"START REPLICA; SHOW REPLICA STATUS\\G\""
echo "  （注意走 socket：root 只有 localhost 条目，用 -h 127.0.0.1 会被 1130 拒）"
