-- =====================================================================================
-- V118 二手发布类目 / 成色字典
--
-- 设计口径：
--   * listing_category / listing_condition 是 GLOBAL 字典（不按学校分表）：类目与成色
--     口径全校统一，由运营在管理端维护启停，发布页只回 enabled=1 的项。
--   * code 是业务主键（如 DIGITAL / BOOKS / BRAND_NEW / LIKE_NEW），不是自增 ID——
--     商品行存 code 字符串，管理端改名/排序不影响历史商品的展示关联。
--   * sort 控制发布页下拉顺序；enabled=0 的项不出现新发布里（历史商品仍按 code 展示，
--     不因停用而变成未知类目）。
--   * 种子数据：类目=数码/图书/服饰/生活用品/运动/其他；成色=全新/几乎全新/轻微使用/明显使用。
--
-- 不做的事：
--   * 不建多学校类目差异化表——校园二手类目统一是产品决策。
--   * 不做级联删除保护：被商品引用的 code 仍可 DELETE（外键不建物理约束），但管理端
--     应用服务应在删除前校验"是否有商品在用"；本迁移只建表与种子。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 类目字典
CREATE TABLE listing_category (
    code       VARCHAR(32)  NOT NULL,
    name       VARCHAR(64)  NOT NULL,
    sort_order INT          NOT NULL DEFAULT 0 COMMENT '发布页下拉排序，小在前',
    enabled    TINYINT(1)   NOT NULL DEFAULT 1,
    created_at DATETIME(6)  NOT NULL,
    updated_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (code)
) ENGINE = InnoDB COMMENT 'GLOBAL：二手发布类目字典；发布页只回 enabled=1';

-- ---------------------------------------------------------------- B. 成色字典
CREATE TABLE listing_condition (
    code       VARCHAR(32)  NOT NULL,
    name       VARCHAR(64)  NOT NULL,
    sort_order INT          NOT NULL DEFAULT 0 COMMENT '发布页下拉排序，小在前',
    enabled    TINYINT(1)   NOT NULL DEFAULT 1,
    created_at DATETIME(6)  NOT NULL,
    updated_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (code)
) ENGINE = InnoDB COMMENT 'GLOBAL：二手成色字典；发布页只回 enabled=1';

-- ---------------------------------------------------------------- C. 种子数据
INSERT INTO listing_category (code, name, sort_order, enabled, created_at, updated_at) VALUES
    ('DIGITAL',        '数码',     10, 1, NOW(6), NOW(6)),
    ('BOOKS',         '图书',     20, 1, NOW(6), NOW(6)),
    ('CLOTHING',      '服饰',     30, 1, NOW(6), NOW(6)),
    ('DAILY_USE',     '生活用品', 40, 1, NOW(6), NOW(6)),
    ('SPORTS',        '运动',     50, 1, NOW(6), NOW(6)),
    ('OTHER',         '其他',     99, 1, NOW(6), NOW(6));

INSERT INTO listing_condition (code, name, sort_order, enabled, created_at, updated_at) VALUES
    ('BRAND_NEW',     '全新',       10, 1, NOW(6), NOW(6)),
    ('LIKE_NEW',      '几乎全新',   20, 1, NOW(6), NOW(6)),
    ('SLIGHT_WORN',   '轻微使用',   30, 1, NOW(6), NOW(6)),
    ('CLEARLY_WORN',  '明显使用',   40, 1, NOW(6), NOW(6));

-- ---------------------------------------------------------------- D. schema_catalog 登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('listing_category', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V118__secondhand_category_condition.sql'),
    ('listing_condition', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V118__secondhand_category_condition.sql');
