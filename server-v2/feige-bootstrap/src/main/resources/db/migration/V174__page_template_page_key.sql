-- 同逻辑页多方案：page_key 是"这是哪个页面"的稳定逻辑标识，slug 是"哪一套方案"的存储标识。
-- 存量模板的 slug 就是逻辑页 key，回填 page_key = slug 后行为完全不变；
-- 新方案共用同一 page_key、各自独立 slug，同一时刻由 page_key + state=PUBLISHED 唯一指向应用中的一份。
ALTER TABLE page_template
    ADD COLUMN page_key VARCHAR(64) NULL AFTER slug;

UPDATE page_template
SET page_key = slug;

ALTER TABLE page_template
    MODIFY COLUMN page_key VARCHAR(64) NOT NULL COMMENT '逻辑页 key（同一页面多方案的共同标识，等于 schema.pageKey）';

CREATE INDEX idx_page_key_applied
    ON page_template (tenant_id, page_key, state, updated_at);
