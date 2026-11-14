-- V155（设置真实性 P1，2026-11-07）：活动「地点」从"契约有、表没有"补成真字段。
-- 契约 ActivityCreateRequest / Activity 都声明了 location（maxLength 200），用户侧此前刻意不声明；
-- 但 activity 表从未有列，服务层对非空 location 响亮 400，管理端表单干脆不提供输入框——
-- 结果是"活动在哪办"这个最基本的字段在后台无法设置，用户侧也看不到。
-- 列可空而不是 NOT NULL DEFAULT ''：没填地点与"地点是空字符串"是两件事，前者渲染为「—」，后者会露出空标签。
ALTER TABLE activity
    ADD COLUMN location VARCHAR(200) NULL COMMENT '活动地点（线下场地/线上链接文字）；NULL=未填'
        AFTER body_ciphertext;
