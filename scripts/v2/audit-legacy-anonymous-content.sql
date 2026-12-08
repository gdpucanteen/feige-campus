-- Feige Campus V2 历史匿名内容盘点（只读）。
-- 在目标 MySQL 8.4 上执行；按学校/内容类型/状态输出聚合数，不返回作者、内容 ID 或正文。
-- 该查询不修改数据，也不证明 Elasticsearch、Redis、对象存储或备份中的副本已清理。
--
-- `notice_count` 匹配按序号幂等的全部提醒记录，序号范围与策略上限（1~10）一致。

SELECT tenant_id,
       content_type,
       content_state,
       is_deleted,
       COUNT(*) AS anonymous_record_count,
       SUM(notice_count = 0) AS records_without_notice,
       SUM(notice_count > 0) AS records_with_notice,
       SUM(notice_count) AS persisted_notice_count
FROM (
    SELECT l.tenant_id,
           'SECONDHAND_LISTING' AS content_type,
           l.state AS content_state,
           (l.deleted_at IS NOT NULL) AS is_deleted,
           (SELECT COUNT(*)
              FROM notification n
             WHERE n.recipient_id = l.seller_id
               AND (n.dedupe_key = CONCAT('secondhand.legacy.listing:legacy_listing:', UPPER(HEX(l.id))
                    ) OR n.dedupe_key LIKE CONCAT(
                   'secondhand.legacy.listing:legacy_listing:', UPPER(HEX(l.id)), ':reminder:%'))) AS notice_count
      FROM secondhand_listing l
     WHERE l.anonymous = 1

    UNION ALL

    SELECT c.tenant_id,
           'SECONDHAND_LISTING_COMMENT' AS content_type,
           c.state AS content_state,
           (c.deleted_at IS NOT NULL OR c.state = 'DELETED') AS is_deleted,
           (SELECT COUNT(*)
              FROM notification n
             WHERE n.recipient_id = c.author_id
               AND (n.dedupe_key = CONCAT('secondhand.legacy.comment:legacy_comment:', UPPER(HEX(c.id))
                    ) OR n.dedupe_key LIKE CONCAT(
                   'secondhand.legacy.comment:legacy_comment:', UPPER(HEX(c.id)), ':reminder:%'))) AS notice_count
      FROM secondhand_listing_comment c
     WHERE c.anonymous = 1

    UNION ALL

    SELECT c.tenant_id,
           'FORUM_COMMENT_OR_REPLY' AS content_type,
           c.state AS content_state,
           (c.deleted_at IS NOT NULL OR c.state = 'DELETED') AS is_deleted,
           (SELECT COUNT(*)
              FROM notification n
             WHERE n.recipient_id = c.author_id
               AND (n.dedupe_key = CONCAT('forum.legacy.comment:legacy_forum_comment:', UPPER(HEX(c.id))
                    ) OR n.dedupe_key LIKE CONCAT(
                   'forum.legacy.comment:legacy_forum_comment:', UPPER(HEX(c.id)), ':reminder:%'))) AS notice_count
      FROM content_comment c
     WHERE c.anonymous = 1
) legacy
GROUP BY tenant_id, content_type, content_state, is_deleted
ORDER BY tenant_id, content_type, content_state, is_deleted;
