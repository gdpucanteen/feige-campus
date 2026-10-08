-- Rollback V57：移除投票两张事实表与 schema_catalog 登记。
-- 投票是可逆低危事实：删表只损失计票分布与选项，内容正文/回复不受影响。
DROP TABLE IF EXISTS `content_poll_vote`;
DROP TABLE IF EXISTS `content_poll_option`;

DELETE FROM schema_catalog WHERE table_name IN ('content_poll_option', 'content_poll_vote');
