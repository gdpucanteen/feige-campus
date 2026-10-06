-- Rollback V63：移除话题名唯一约束。
ALTER TABLE topic DROP KEY uk_topic_tenant_name;
