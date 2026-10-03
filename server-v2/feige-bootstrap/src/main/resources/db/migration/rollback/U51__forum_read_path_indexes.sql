-- Rollback V51：移除论坛读路径索引（论坛执行计划 B2）。
ALTER TABLE content_fact
    DROP KEY idx_content_fact_content_kind;
