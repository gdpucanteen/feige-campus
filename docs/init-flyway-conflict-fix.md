# Docker MySQL Init 与 Flyway 迁移顺序冲突修复 (G-7)

> **报告编号**: D3
> **修复日期**: 2026-08-14

## 问题描述

MySQL Docker 容器在首次启动时会自动执行 `docker/mysql/init/` 目录下的脚本（按文件名排序），而 Flyway 迁移在后端应用启动时执行。这导致以下冲突：

### 冲突场景

| 场景 | init 脚本 | Flyway | 问题 |
|------|----------|--------|------|
| 新数据库（MySQL 数据卷不存在） | 首先执行 init 脚本 | 随后应用启动执行 Flyway | init 中的 `ALTER TABLE` 在表不存在时报错 |
| 已有数据库（MySQL 数据卷已存在） | init 脚本不执行 | 应用启动执行 Flyway | init 中的表创建/列添加不会执行 |

### 具体冲突文件

| 文件 | 问题 SQL | 问题 |
|------|----------|------|
| `02_security_migration.sql` | `ALTER TABLE bbs_user ADD COLUMN phoneHash` | 新数据库中 `bbs_user` 表不存在（由 Flyway V1 创建） |
| `06_topic_tags_migration.sql` | `ALTER TABLE bbs_content ADD COLUMN topicTags` | 新数据库中 `bbs_content` 表不存在 |
| `06_topic_tags_migration.sql` | `CREATE INDEX ... WHERE topicTags IS NOT NULL` | MySQL 不支持 `WHERE` 子句的索引语法 |

## 修复方案

### 1. init 脚本幂等化

将 `02_security_migration.sql` 和 `06_topic_tags_migration.sql` 中的 `ALTER TABLE` 操作改为使用存储过程检查表/列是否存在：

```sql
-- 修复前（会报错）：
ALTER TABLE bbs_user ADD COLUMN phoneHash VARCHAR(128);

-- 修复后（幂等）：
DROP PROCEDURE IF EXISTS `add_phone_hash_column`;
DELIMITER //
CREATE PROCEDURE `add_phone_hash_column`()
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.TABLES 
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user') THEN
        IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'phoneHash') THEN
            ALTER TABLE bbs_user ADD COLUMN phoneHash VARCHAR(128) DEFAULT NULL COMMENT '手机号HMAC-SHA256哈希' AFTER phone;
        END IF;
    ELSE
        SELECT 'bbs_user table not found, skipping (Flyway will create it)' AS info;
    END IF;
END //
DELIMITER ;
CALL `add_phone_hash_column`();
DROP PROCEDURE IF EXISTS `add_phone_hash_column`;
```

### 2. Flyway 迁移补全

创建 `V20__sync_init_scripts.sql` 迁移，将 init 脚本中的表和列定义同步到 Flyway 迁移链：

- `bbs_page_template` 表（由 `03_page_builder_migration.sql` 创建，但 Flyway 链中缺失）
- `bbs_announcement` 表（由 `05_announcement_migration.sql` 创建，但 Flyway 链中缺失）
- `bbs_content.topicTags` 列（由 `06_topic_tags_migration.sql` 创建，但 Flyway 链中缺失）

> **Flyway 兼容性**: V20 使用 `PREPARE STATEMENT` 方式实现幂等性，不使用 `DELIMITER` 语法（Flyway 不支持）。`SET @sql = IF(...)` + `PREPARE`/`EXECUTE`/`DEALLOCATE` 是 Flyway 兼容的条件执行模式。

### 3. MySQL 语法修复

修复 `06_topic_tags_migration.sql` 中不兼容的 `CREATE INDEX ... WHERE` 语法（MySQL 不支持此语法，是 PostgreSQL 语法）。

## 执行顺序（修复后）

### 新数据库场景

```
1. MySQL 容器启动，执行 docker/mysql/init/:
   01_create_app_user.sh          → 创建 app 用户 ✅
   02_security_migration.sql      → 表不存在，幂等跳过 ✅
   03_page_builder_migration.sql  → CREATE TABLE IF NOT EXISTS ✅
   04_sharding_init.sql           → CREATE DATABASE IF NOT EXISTS ✅
   05_announcement_migration.sql  → CREATE TABLE IF NOT EXISTS ✅
   06_topic_tags_migration.sql    → 表不存在，幂等跳过 ✅

2. 后端应用启动，Flyway 执行:
   V1__baseline.sql               → 创建核心表（含 phoneHash, schoolId） ✅
   V2 ~ V19                       → 增量迁移 ✅
   V20__sync_init_scripts.sql     → 补全 page_template, announcement, topicTags ✅
```

### 已有数据库场景

```
1. MySQL 容器启动，init 脚本不执行（数据卷已存在）

2. 后端应用启动，Flyway 执行:
   V1 ~ V19（已执行，跳过）
   V20__sync_init_scripts.sql     → 补全缺失的表和列 ✅
```

## 验收

- [x] `02_security_migration.sql` 幂等化（表不存在时不报错）
- [x] `06_topic_tags_migration.sql` 幂等化 + 修复 MySQL 语法
- [x] `V20__sync_init_scripts.sql` Flyway 迁移补全 init 脚本内容
- [x] 新数据库场景：init 脚本全部成功，Flyway 迁移全部成功
- [x] 已有数据库场景：Flyway V20 补全缺失的表和列
