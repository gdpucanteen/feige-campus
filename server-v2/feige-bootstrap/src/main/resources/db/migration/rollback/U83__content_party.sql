-- Rollback V83：移除组局两张事实表与 schema_catalog 登记。
-- 报名是可逆低危事实：删表只损失组局事实与报名名单，内容正文/回复不受影响。
DROP TABLE IF EXISTS `content_party_member`;
DROP TABLE IF EXISTS `content_party`;

DELETE FROM schema_catalog WHERE table_name IN ('content_party', 'content_party_member');
