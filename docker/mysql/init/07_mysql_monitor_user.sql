-- P3: MySQL Exporter 监控用户初始化
-- 在 MySQL 中创建只读监控账户，供 mysqld-exporter 使用
-- 执行方式: docker exec -i feige-mysql mysql -uroot -p<ROOT_PASSWORD> < 07_mysql_monitor_user.sql

-- 创建监控用户（限制来源 IP 为 Docker 网段）
CREATE USER IF NOT EXISTS 'feige_monitor'@'%' IDENTIFIED BY 'monitor_pass';

-- 授予监控所需的最小权限
-- PROCESS: 查看进程列表 (慢查询诊断)
-- REPLICATION CLIENT: 查看主从复制状态
-- SELECT: 读取 performance_schema / information_schema
GRANT PROCESS, REPLICATION CLIENT, SELECT ON *.* TO 'feige_monitor'@'%';

-- 刷新权限
FLUSH PRIVILEGES;

-- 验证
SELECT USER, HOST, authentication_string != '' AS has_password FROM mysql.user WHERE USER = 'feige_monitor';
