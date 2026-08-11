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
-- 此处仅授权，如果用户已存在则直接授权
GRANT ALL PRIVILEGES ON feige_user.*       TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_content.*    TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_social.*     TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_trade.*      TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_errand.*     TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_payment.*    TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_operation.*  TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_course.*     TO 'feige_app'@'%';
FLUSH PRIVILEGES;
