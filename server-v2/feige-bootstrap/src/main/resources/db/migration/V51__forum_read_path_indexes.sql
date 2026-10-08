-- V51: 论坛读路径索引（论坛执行计划 B2）——engagement/tally 的 content_fact 点查此前
-- 全表扫：该表唯一含 content_id 的索引前导列是 tenant_id（idx_content_fact_tally），而
-- 查询谓词只有 content_id + kind；content_fact 是全库增长最快的事实表（每用户每秒一条
-- VIEW），镜像批量重算 2500 行 × 全表扫会拖垮写事务。
-- 另：详情楼中楼计数按 parent_id 汇聚同样无前导索引——两层模型下 root_id == parent_id
-- 恒成立，改按 root_id 复用 V42 的 idx_comment_root，代码侧收口、无需新索引。
--
-- 只加索引不改列：无 schema_catalog 登记（无新表/新列），照 V42 先例。
-- 回滚：rollback/U51__forum_read_path_indexes.sql。

ALTER TABLE content_fact
    ADD KEY idx_content_fact_content_kind (content_id, kind);
