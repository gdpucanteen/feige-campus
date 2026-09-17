-- ============================================
-- SHARD-003: 分库分表初始化脚本
-- Docker Compose 部署时自动创建分库
-- 此脚本在 MySQL 容器首次启动时自动执行
-- ============================================

-- ===== 创建 8 个独立数据库（按限界上下文分库）=====
CREATE DATABASE IF NOT EXISTS feige_user       DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_content    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_social     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_trade      DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_errand     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_payment    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_operation  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_course     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- ===== 授权 feige_app 用户访问所有分库 =====
-- 注意: feige_app 用户由 01_create_app_user.sh 创建
-- 安全修复: 遵循最小权限原则，仅授予数据操作权限（不含 DDL）
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_user.*       TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_content.*    TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_social.*     TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_trade.*      TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_errand.*     TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_payment.*    TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_operation.*  TO 'feige_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON feige_course.*     TO 'feige_app'@'%';
-- ShardingSphere 运行期需要 DDL 权限（创建分表）
GRANT CREATE, ALTER, DROP, INDEX ON feige_content.*    TO 'feige_app'@'%';
GRANT CREATE, ALTER, DROP, INDEX ON feige_social.*     TO 'feige_app'@'%';
GRANT CREATE, ALTER, DROP, INDEX ON feige_user.*       TO 'feige_app'@'%';
GRANT CREATE, ALTER, DROP, INDEX ON feige_errand.*     TO 'feige_app'@'%';
GRANT CREATE, ALTER, DROP, INDEX ON feige_payment.*    TO 'feige_app'@'%';
FLUSH PRIVILEGES;
