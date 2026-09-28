#!/bin/bash
# ============================================
# V2 库账号初始化（MySQL 首次 initdb 时由 docker-entrypoint 执行）
# 原则：应用账号最小权限 + 备份/对账/复制各用独立账号，
#       便于在 RPO-RTO.md 的恢复路径里按权限回退，而不是共用 root。
# 只作用于独立库 feige_campus_v2；不授予任何跨库权限与 GRANT OPTION。
#
# 两次真实失效（本机 mysql:8.4.11 实测，静态检查看不到）：
#  1) 原来直接 `mysql -u root -p"$MYSQL_ROOT_PASSWORD"`：entrypoint 的 initdb 阶段
#     root@localhost 可能仍是 --initialize-insecure 留下的空密码 ⇒ ERROR 1045，
#     四个 V2 账号一个没建。⇒ 改成"先探认证再决定用哪个密码"。
#  2) 第一版探测器用了 `mysqladmin ping --silent`——**它探测的是"服务器有没有应答"，
#     不是"认证过不过"**：认证被拒时照样 exit 0（本机实测：ping exit=0，
#     同一连接下 `mysql -e 'SELECT 1'` exit=1）。于是选中空密码分支，
#     CREATE USER 全批 1045 失败；脚本非零退出把容器打死，restart: unless-stopped
#     拉起第二次启动，而第二次 datadir 已初始化 ⇒ initdb.d 不再执行 ⇒
#     缺账号这件事从此永久不可见，容器还一路显示 healthy。
# ⇒ 探测必须用真查询；末尾必须回读 mysql.user 断言；健康检查也必须能看出账号缺失
#   （见 docker-compose.yml 里 mysql 服务的 healthcheck）。
# ============================================
set -euo pipefail

: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未注入}"
: "${FEIGE_APP_PASSWORD:?FEIGE_APP_PASSWORD 未注入}"

# 临时服务器只监听 unix socket（--skip-networking），所以显式走 socket；
# 密码经 MYSQL_PWD 传给客户端，不落 argv（与官方 entrypoint 的 passfile 同一个理由）。
CONN=(--protocol=socket --host=localhost --user=root)

# 真探测：认证失败时 mysql 客户端返回非零，这一点 ping 做不到。
can_connect() {
    MYSQL_PWD="$1" mysql "${CONN[@]}" -N -B -e 'SELECT 1' >/dev/null 2>&1
}

if can_connect "${MYSQL_ROOT_PASSWORD}"; then
    ROOT_PW="${MYSQL_ROOT_PASSWORD}"
    echo "root 认证方式：MYSQL_ROOT_PASSWORD（entrypoint 已设过密码）"
elif can_connect ""; then
    ROOT_PW=""
    echo "root 认证方式：空密码（--initialize-insecure 阶段，密码尚未设置）"
else
    echo "FATAL: 临时服务器上以 root 连不上 MySQL（MYSQL_ROOT_PASSWORD 与空密码都被拒），无法初始化 V2 账号" >&2
    exit 1
fi

run_sql() {
    MYSQL_PWD="${ROOT_PW}" mysql "${CONN[@]}" "$@"
}

run_sql <<EOSQL
    -- 应用账号：仅 DML + Flyway 需要的 DDL，限 feige_campus_v2
    CREATE USER IF NOT EXISTS 'feige_v2_app'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT, INSERT, UPDATE, DELETE ON feige_campus_v2.* TO 'feige_v2_app'@'%';
    GRANT CREATE, ALTER, DROP, INDEX, REFERENCES ON feige_campus_v2.* TO 'feige_v2_app'@'%';
    -- CREATE 不含 CREATE TEMPORARY TABLES（MySQL 里是独立库级权限）：V24/V34/V35 等
    -- 迁移用临时表中转去重，缺这条会以 ERROR 1044"对库无权限"炸出来（2026-09-28 本机首启实测）。
    GRANT CREATE TEMPORARY TABLES ON feige_campus_v2.* TO 'feige_v2_app'@'%';
    -- V2 迁移在独立库上从空库建 full schema，需要建存储过程/事件的能力（不授予 SUPER/FILE）
    GRANT CREATE ROUTINE, ALTER ROUTINE, EXECUTE ON feige_campus_v2.* TO 'feige_v2_app'@'%';

    -- 对账/恢复演练只读账号：restore-drill.ps1 与账本校验 SQL 只能用它
    CREATE USER IF NOT EXISTS 'feige_v2_ro'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT ON feige_campus_v2.* TO 'feige_v2_ro'@'%';

    -- 备份账号：mysqldump 全量 + 记录 binlog 位点（PITR 依赖）
    -- --routines/--events 的硬前置是下面这两个权限。三个坑都是 2026-09-21 真跑踩到的：
    --   ① 拼写必须是 SHOW_ROUTINE（带下划线）。写成 `GRANT SHOW ROUTINE …` 会被 8.4 的
    --      GRANT 解析器直接 1064（"SHOW" 在该位置被当成语句开头），而 1064 在 initdb.d 里
    --      意味着整段建号中止 —— 就是本轮副本那个"静默不执行"的形状。
    --   ② 这两个权限都不落在 mysql.user / mysql.db（两处都没有 Show_routine_priv 列），
    --      SHOW_ROUTINE 落在 mysql.global_grants，所以回读要查对表。
    --   ③ 当前 V2 库里 stored procedure/event 数量实测都是 0，"缺权限"今天不会暴露；
    --      但应用账号有 CREATE ROUTINE 权限（V2 迁移要建存储过程），一旦有了就轮到备份静默少对象。
    CREATE USER IF NOT EXISTS 'feige_v2_backup'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    GRANT SELECT, SHOW VIEW, TRIGGER, LOCK TABLES, RELOAD, PROCESS, REPLICATION CLIENT ON *.* TO 'feige_v2_backup'@'%';
    GRANT SHOW_ROUTINE, EVENT ON *.* TO 'feige_v2_backup'@'%';

    FLUSH PRIVILEGES;
EOSQL

# 主从复制账号（仅启用 mysql-ha profile / 生产多副本时需要）
if [ -n "${REPLICATION_PASSWORD:-}" ]; then
    run_sql <<EOSQL
        CREATE USER IF NOT EXISTS 'feige_v2_replicator'@'%' IDENTIFIED BY '${REPLICATION_PASSWORD}';
        GRANT REPLICATION SLAVE ON *.* TO 'feige_v2_replicator'@'%';
        FLUSH PRIVILEGES;
EOSQL
    echo "feige_v2_replicator created."
fi

# 末尾断言：账号建没建上，不能靠"脚本没报错"来推断 —— 那正是上面第 2 次的形状。
# 回读 mysql.user（账号在不在）+ mysql.db（应用账号对 feige_campus_v2 的库级权限在不在；
# 库级 GRANT 落在 mysql.db 的 *_priv 列，不是 mysql.tables_priv），缺一项就非零退出并把原因打到 stderr。
PROBLEM=$(run_sql -N -B <<EOSQL
    SELECT IFNULL(GROUP_CONCAT(missing ORDER BY missing SEPARATOR ','), '')
    FROM (
        SELECT CONCAT('user:', t.u) AS missing
        FROM (SELECT 'feige_v2_app' u UNION SELECT 'feige_v2_ro' UNION SELECT 'feige_v2_backup') t
        WHERE NOT EXISTS (SELECT 1 FROM mysql.user mu WHERE mu.user = t.u)
        UNION ALL
        -- 应用账号真正能写账本库：DML 四项 + Flyway 建表用的 CREATE，五项必须同一条 mysql.db 记录里齐全
        SELECT 'grants:feige_v2_app@feige_campus_v2 缺 Select/Insert/Update/Delete/Create 之一'
        WHERE NOT EXISTS (
            SELECT 1 FROM mysql.db
            WHERE User = 'feige_v2_app' AND Db = 'feige_campus_v2'
              AND Select_priv = 'Y' AND Insert_priv = 'Y' AND Update_priv = 'Y'
              AND Delete_priv = 'Y' AND Create_priv = 'Y'
        )
        UNION ALL
        -- 备份账号：mysqldump --routines --events 的硬前置。两项分别落在两张表 ——
        -- EVENT 是 mysql.user 的列，SHOW_ROUTINE 在 mysql.global_grants（mysql.user/db 都没这列），
        -- 所以各查各的；只回读"账号在不在"不够：账号在、权限缺，备份会静默产出缺对象的快照。
        SELECT 'grants:feige_v2_backup 缺 EVENT'
        WHERE NOT EXISTS (
            SELECT 1 FROM mysql.user WHERE User = 'feige_v2_backup' AND Event_priv = 'Y'
        )
        UNION ALL
        SELECT 'grants:feige_v2_backup 缺 SHOW_ROUTINE'
        WHERE NOT EXISTS (
            SELECT 1 FROM mysql.global_grants WHERE USER = 'feige_v2_backup' AND PRIV = 'SHOW_ROUTINE'
        )
    ) x
EOSQL
)
if [ -n "$PROBLEM" ]; then
    echo "FATAL: V2 账号未就绪：${PROBLEM}" >&2
    exit 1
fi

echo "V2 账号初始化完成: feige_v2_app / feige_v2_ro / feige_v2_backup（已回读 mysql.user 与 mysql.db 确认）"
