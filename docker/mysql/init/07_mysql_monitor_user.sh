#!/bin/bash
# ============================================
# P3/BUG-17修复: MySQL Exporter 监控用户初始化
# 由 /docker-entrypoint-initdb.d 在首次初始化时自动执行
# （原 07_mysql_monitor_user.sql 因硬编码弱口令 monitor_pass 且随初始化自动执行，已删除）
#
# 密码通过 MYSQL_MONITOR_PASSWORD 环境变量注入（docker-compose.yml 对 mysql 服务
# 强制 ${MYSQL_MONITOR_PASSWORD:?} 校验），需与 docker/monitoring/.env 中的
# MYSQL_MONITOR_PASSWORD 保持一致（供 mysqld-exporter 的 my.cnf 使用）。
#
# 注意: 密码值不要包含单引号/反斜杠等 SQL 特殊字符。
# ============================================
set -euo pipefail

if [ -z "${MYSQL_MONITOR_PASSWORD:-}" ]; then
    echo "ERROR: MYSQL_MONITOR_PASSWORD is not set — refusing to create a default/weak monitor user" >&2
    exit 1
fi

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<EOSQL
    -- BUG-17修复: 来源限 Docker 常用私网网段 172.16.0.0/12，不再开放 '%'
    CREATE USER IF NOT EXISTS 'feige_monitor'@'172.16.0.0/255.240.0.0'
        IDENTIFIED BY '${MYSQL_MONITOR_PASSWORD}' WITH MAX_USER_CONNECTIONS 3;

    -- 最小权限:
    -- PROCESS / REPLICATION CLIENT: mysqld-exporter 基础采集（不读取业务数据）
    -- SELECT 收敛为 performance_schema.*（连接/内存/慢查询指标），
    -- 不再授予 SELECT ON *.*（原配置可读取全部库表，含用户/支付数据）
    GRANT PROCESS, REPLICATION CLIENT ON *.* TO 'feige_monitor'@'172.16.0.0/255.240.0.0';
    GRANT SELECT ON performance_schema.* TO 'feige_monitor'@'172.16.0.0/255.240.0.0';

    FLUSH PRIVILEGES;
EOSQL

echo "feige_monitor user created (host restricted to 172.16.0.0/12)."
