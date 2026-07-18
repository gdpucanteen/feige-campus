#!/bin/bash
# ============================================
# I2修复: 创建专用应用用户 (最小权限原则)
# 在 MySQL 初始化后执行，使用环境变量设置密码
# ============================================

echo "Creating feige_app user with limited privileges..."

mysql -u root -p"${MYSQL_ROOT_PASSWORD}" <<EOSQL
    CREATE USER IF NOT EXISTS 'feige_app'@'%' IDENTIFIED BY '${FEIGE_APP_PASSWORD}';
    
    -- 仅授予 bbs_feige 库的数据操作权限
    GRANT SELECT, INSERT, UPDATE, DELETE ON bbs_feige.* TO 'feige_app'@'%';
    
    -- Flyway 需要建表/改表权限（仅限 bbs_feige 库）
    GRANT CREATE, ALTER, DROP, INDEX, REFERENCES ON bbs_feige.* TO 'feige_app'@'%';
    
    -- 不授予: SUPER, RELOAD, SHUTDOWN, PROCESS, FILE 等全局权限
    -- 不授予: GRANT OPTION (不能给其他用户授权)
    
    FLUSH PRIVILEGES;
EOSQL

echo "feige_app user created successfully."
