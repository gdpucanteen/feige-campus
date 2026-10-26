-- =====================================================================================
-- V115 下线用户信用分体系 + 评价表落"好评/差评"标记
--
-- 背景：V112 的 user_credit（初始 100 分、按时 +1 / 超时 -2 / 纠纷判责 -5 / 放鸽子 -5、
-- 优秀/良好/一般/待提升四档）产品上太难定义，整体下线，改用"好评率"
-- （收到的好评数 / 收到的评价总数）作为用户信誉口径。
--
-- 本迁移做三件事：
--   1. DROP TABLE user_credit（最干净；U115 恢复建表）。积分/签到表（user_points /
--      user_points_log / sign_in_record）保留不动。
--   2. errand_rating（V101 跑腿双向评价）与 secondhand_transaction_rating（V49 二手评价）
--      各加 is_positive TINYINT(1)：好评=1 / 差评=0。两表原本只有数值分（跑腿 stars 1-5、
--      二手 score 0-100），没有显式好评/差评布尔，这里补一列并按既有分数阈值回填：
--        * 跑腿 stars >= 4 视为好评（4、5 星 = 满意，与 Meituan/ele.me 好评档一致）；
--        * 二手 score >= 60 视为好评（百分制及格即满意）。
--      写入侧由应用服务在落评价行时按同一阈值显式写入 is_positive，本表不再依赖运行期重算。
--   3. schema_catalog 摘掉 user_credit 登记（表已删，登记与事实必须同步）。
--
-- 不做的事：
--   * 不动 secondhand_credit / secondhand_credit_event（二手交易事件信用分，另一套独立设计，
--     100 分制 +2/-10，无档位），本迁移只下线 user_credit。
--   * 不回填历史评价的 is_positive 之外的任何业务数据；两表 append-only，回填一次即可。
-- =====================================================================================

-- ---------------------------------------------------------------- 1. 下线用户信用分
DELETE FROM schema_catalog WHERE table_name = 'user_credit';

DROP TABLE IF EXISTS user_credit;

-- ---------------------------------------------------------------- 2. 跑腿评价加好评/差评标记
ALTER TABLE errand_rating
    ADD COLUMN is_positive TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '好评=1 / 差评=0；stars>=4 判好评，写入时由应用服务按阈值落库'
        AFTER comment;

UPDATE errand_rating SET is_positive = IF(stars >= 4, 1, 0);

-- ---------------------------------------------------------------- 3. 二手评价加好评/差评标记
ALTER TABLE secondhand_transaction_rating
    ADD COLUMN is_positive TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '好评=1 / 差评=0；score>=60 判好评，写入时由应用服务按阈值落库'
        AFTER comment_ciphertext;

UPDATE secondhand_transaction_rating SET is_positive = IF(score >= 60, 1, 0);
