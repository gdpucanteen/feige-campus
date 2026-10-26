-- =====================================================================================
-- V112 用户成长体系：积分 / 积分流水 / 信用分 / 每日签到
--
-- 设计口径：
--   * 四张表全部 USER_OWNED（account_id 归属，全局一行，不按学校分表）。积分与信用分是
--     账号级事实：用户跨校切换时等级与信用分跟随账号，而不是每个学校各算一份。
--   * user_points 是"当前累计积分"汇总行（读路径直读，等级按 total_points 划档）；
--     user_points_log 是 append-only 流水（每次积分变动一行，delta 可正可负），
--     二者必须在同一事务里写：汇总行只由流水驱动，禁止旁路直接 UPDATE total_points。
--   * user_credit 初始 100 分；扣分下限由应用层兜底（不允许负分的硬约束放在服务层，
--     这里只存事实）。信用变动原因走服务层 reason 枚举，不单独建日志表——审计由
--     operation_audit 承担，本迁移保持最小落点。
--   * sign_in_record 一个账号一天最多一行：uk_signin_account_date 唯一约束兜底
--     "今天已签不能再签"，并发双击由数据库唯一键判定，不靠应用层先查再插。
--     streak_days 是签到当日落库时计算出的连续天数（断签即重置为 1）。
--
-- 不做的事：
--   * 不建等级字典表——Lv1~Lv10 的分档阈值是产品策略，硬编码在服务层
--     （GrowthLevel），后续要调档改代码即可，不需要运营配置表。
--   * 不给 user_points_log 加 ref_id 外键列——积分来源类型（CONTENT_POST/COMMENT/
--     LIKE/ERRAND_COMPLETE/SECONDHAND_DEAL/SIGN_IN）足够审计，不跨表建物理外键。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 积分汇总（每账号一行）
CREATE TABLE user_points (
    account_id   BINARY(16)   NOT NULL,
    total_points BIGINT      NOT NULL DEFAULT 0 COMMENT '累计积分（等级按此划档）；只由流水驱动',
    updated_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：用户积分当前汇总行；流水见 user_points_log';

-- ---------------------------------------------------------------- B. 积分流水（append-only）
CREATE TABLE user_points_log (
    id          BINARY(16)    NOT NULL,
    account_id  BINARY(16)    NOT NULL,
    delta       INT           NOT NULL COMMENT '本次积分变动：正为获得，负为扣回',
    reason      VARCHAR(32)   NOT NULL COMMENT 'POST/COMMENT/LIKE_RECEIVED/LIKE_GIVEN/ERRAND_COMPLETE/SECONDHAND_DEAL/SIGN_IN/ADMIN_ADJUST',
    ref_type    VARCHAR(32)   NULL COMMENT '来源类型（content/comment/errand_order/secondhand_order）',
    created_at  DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_points_log_account (account_id, created_at)
) ENGINE = InnoDB COMMENT 'USER_OWNED：积分变动流水（append-only，不允许 UPDATE/DELETE）';

-- ---------------------------------------------------------------- C. 信用分（每账号一行，初始 100）
CREATE TABLE user_credit (
    account_id    BINARY(16)  NOT NULL,
    credit_score  INT         NOT NULL DEFAULT 100 COMMENT '信用分：初始100；优秀>=95/良好>=80/一般>=60/待提升<60',
    updated_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：用户信用分当前值；变动原因由服务层审计';

-- ---------------------------------------------------------------- D. 每日签到（每账号每天一行）
CREATE TABLE sign_in_record (
    id            BINARY(16) NOT NULL,
    account_id    BINARY(16) NOT NULL,
    sign_date     DATE       NOT NULL COMMENT '签到自然日（服务端时区 Asia/Shanghai）',
    streak_days   INT        NOT NULL DEFAULT 1 COMMENT '截至当日的连续签到天数；断签重置为 1',
    points_earned INT        NOT NULL DEFAULT 3 COMMENT '本次签到获得积分（连续递增，封顶 10）',
    created_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_signin_account_date (account_id, sign_date),
    KEY idx_signin_account (account_id, sign_date)
) ENGINE = InnoDB COMMENT 'USER_OWNED：每日签到记录（append-only）；uk 兜底重复签到';

-- ---------------------------------------------------------------- E. schema_catalog 登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('user_points',     'USER_OWNED', NULL, 'account_id', 0, NULL,
     NULL, '积分是账号级事实，跨校跟随账号，不按学校分表', 'identity', 'V112__user_growth.sql'),
    ('user_points_log', 'USER_OWNED', NULL, 'account_id', 1, NULL,
     NULL, '积分流水是账号级事实，跨校跟随账号', 'identity', 'V112__user_growth.sql'),
    ('user_credit',     'USER_OWNED', NULL, 'account_id', 0, NULL,
     NULL, '信用分是账号级事实，跨校跟随账号', 'identity', 'V112__user_growth.sql'),
    ('sign_in_record',  'USER_OWNED', NULL, 'account_id', 1, NULL,
     NULL, '签到记录是账号级事实，跨校跟随账号', 'identity', 'V112__user_growth.sql');
