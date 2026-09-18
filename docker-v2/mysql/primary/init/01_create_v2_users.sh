#!/bin/bash
# ============================================
# V2 库账号初始化（MySQL 首次 initdb 时由 docker-entrypoint 执行）
# 原则：应用账号最小权限 + 备份/对账/复制各用独立账号，
#       便于在 RPO-RTO.md 的恢复路径里按权限回退，而不是共用 root。
# 只作用于独立库 feige_campus_v2；不授予任何跨库权限与 GRANT OPTION。
# ============================================
set -euo pipefail

: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未注入}"
: "${FEIGE_APP_PASSWORD:?FEIGE_APP_PASSWORD 未注入}"

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<EOSQL
    -- 应用账号：仅 DML + Flyway 需要的 DDL，限 feige_campus_v2
    CREATE USER IF NOT EXISTS 'feige_v2_app'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT, INSERT, UPDATE, DELETE ON feige_campus_v2.* TO 'feige_v2_app'@'%';
    GRANT CREATE, ALTER, DROP, INDEX, REFERENCES ON feige_campus_v2.* TO 'feige_v2_app'@'%';
    -- V2 迁移在独立库上从空库建 full schema，需要建存储过程/事件的能力（不授予 SUPER/FILE）
    GRANT CREATE ROUTINE, ALTER ROUTINE, EXECUTE ON feige_campus_v2.* TO 'feige_v2_app'@'%';

    -- 对账/恢复演练只读账号：restore-drill.ps1 与账本校验 SQL 只能用它
    CREATE USER IF NOT EXISTS 'feige_v2_ro'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT ON feige_campus_v2.* TO 'feige_v2_ro'@'%';

    -- 备份账号：mysqldump 全量 + 记录 binlog 位点（PITR 依赖）
    CREATE USER IF NOT EXISTS 'feige_v2_backup'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT, SHOW VIEW, TRIGGER, LOCK TABLES, RELOAD, PROCESS, REPLICATION CLIENT ON *.* TO 'feige_v2_backup'@'%';

    FLUSH PRIVILEGES;
EOSQL

# 主从复制账号（仅启用 mysql-ha profile / 生产多副本时需要）
if [ -n "${REPLICATION_PASSWORD:-}" ]; then
    mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<EOSQL
        CREATE USER IF NOT EXISTS 'feige_v2_replicator'@'%' IDENTIFIED BY '${REPLICATION_PASSWORD}';
        GRANT REPLICATION SLAVE ON *.* TO 'feige_v2_replicator'@'%';
        FLUSH PRIVILEGES;
EOSQL
    echo "feige_v2_replicator created."
fi

echo "V2 账号初始化完成: feige_v2_app / feige_v2_ro / feige_v2_backup"
