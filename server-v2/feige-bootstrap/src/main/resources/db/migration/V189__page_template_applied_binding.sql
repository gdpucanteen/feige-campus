-- 低代码"应用中的页面"绑定唯一性（2026-11-28 审查 P2-1）。
-- 现状：idx_page_key_applied 只是普通索引，同一租户同一 page_key 若因并发发布残留两条
-- PUBLISHED 方案，运行时 findAppliedByPageKey 取到哪条取决于执行计划——用户会看到不同页面。
-- MySQL 没有部分索引，沿用本仓库 V16/V131 的 STORED 生成列写法表达"仅已应用行参与唯一约束"：
-- 非 PUBLISHED 或没有线上修订的行落 NULL，不占唯一位，历史/归档方案不受影响。
--
-- 上线前预检（有结果就先人工收敛，迁移会 fail-closed 中止，不会带着重复数据硬建索引）：
--   SELECT tenant_id, page_key, COUNT(*) AS live_rows
--     FROM page_template
--    WHERE state = 'PUBLISHED' AND published_revision IS NOT NULL
--    GROUP BY tenant_id, page_key HAVING COUNT(*) > 1;
ALTER TABLE page_template
    ADD COLUMN applied_binding VARCHAR(128)
        GENERATED ALWAYS AS (
            IF(state = 'PUBLISHED' AND published_revision IS NOT NULL,
               CONCAT(tenant_id, '|', page_key),
               NULL)
        ) STORED COMMENT '已应用绑定唯一键载体：同租户同 page_key 只允许一份 PUBLISHED 方案；归档/未发布行落 NULL';

CREATE UNIQUE INDEX uk_page_key_applied
    ON page_template (applied_binding);
