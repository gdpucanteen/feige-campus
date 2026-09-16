-- V55: V3-R1-6 长期方案 — bbs_user 平台超管显式标记 isPlatformAdmin
--      (docs/operations/KNOWN-ISSUES-AND-OPS.md 登记簿 V3-R1-6)
--
-- 背景:
--   SecurityUtils.isSuperAdmin 原以 `schoolId=0` 哨兵推断平台超管（ROLE_ADMIN 且
--   JWT schoolId=0），哨兵是唯一判定来源。本迁移引入显式列 isPlatformAdmin，
--   AuthController 管理员登录时按 `isPlatformAdmin 优先、schoolId=0/null 哨兵兜底`
--   解析 JWT role（super_admin / admin），哨兵保留为兜底但不再是唯一判定。
--
-- 内容:
--   1) bbs_user 守卫补列 isPlatformAdmin（TINYINT NOT NULL DEFAULT 0；
--      列名对齐本表 camelCase 惯例: userId/schoolId/userType，见 V1 baseline）；
--   2) 存量回填: 白名单/内置管理员口径中 school_id 为平台哨兵值（0/NULL）的账号
--      回填 isPlatformAdmin=1 — UPDATE 带 isPlatformAdmin=0 守卫，重复执行零副作用
--      （与 AuthController 登录时"哨兵命中但标记缺失→补写"的自愈回填同口径）。
--
-- 幂等性: DDL 经 information_schema 守卫 + PREPARE/EXECUTE（V38~V54 同款模式），
--          回填 UPDATE 带状态守卫，重复执行无副作用。
-- 回滚:    rollback/U55__rollback_platform_admin_flag.sql（守卫删列；标记派生自
--          userType/schoolId 哨兵口径，回滚无数据丢失风险）。
-- 代码侧:  User.java 新增 @TableField("isPlatformAdmin") Boolean isPlatformAdmin；
--          AuthController.generateAndReturnTokens 按显式标记+哨兵解析 JWT role，
--          并对"哨兵命中但标记缺失"的管理员补写标记（登录链路不因写回失败而失败）。

-- ===== 1) bbs_user: 守卫补列 isPlatformAdmin =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'isPlatformAdmin');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `isPlatformAdmin` TINYINT NOT NULL DEFAULT 0 COMMENT ''平台超管显式标记: 1=平台级超管(跨校), 0=普通/校级(V3-R1-6)''',
    'SELECT ''bbs_user.isPlatformAdmin already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 2) 存量回填: 管理员(userType>=3)且 schoolId 为平台哨兵值(0/NULL) → 显式标记 =====
-- 守卫: 仅 isPlatformAdmin=0 的行需要回填（重复执行零副作用）
UPDATE `bbs_user` SET `isPlatformAdmin` = 1
    WHERE `userType` >= 3
      AND (`schoolId` = 0 OR `schoolId` IS NULL)
      AND `isPlatformAdmin` = 0;
