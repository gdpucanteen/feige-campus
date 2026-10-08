-- Rollback V56：移除微信绑定表与 schema_catalog 登记。
-- 注意：删表会解除全部微信绑定，已发放令牌仍有效至过期（令牌不依赖本表）。
DROP TABLE IF EXISTS `wechat_binding`;

DELETE FROM schema_catalog WHERE table_name = 'wechat_binding';
