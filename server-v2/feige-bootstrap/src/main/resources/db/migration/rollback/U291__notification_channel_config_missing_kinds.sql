-- U291：回滚 V291 的通知渠道种子行，并恢复被清理的历史占位路由模板。
-- 若运维在 V291 之后自定义过模板/路由，本回滚不会覆盖非空路由；模板 ID 的运维改动
-- 随行删除（与 U176 同理：数据迁移回滚会带走该行后续的运维配置）。

DELETE FROM notification_channel_config
 WHERE kind IN (
   'CONTENT_REVIEW', 'CONTENT_MODERATION', 'SCHOOL_USER_SANCTION', 'RIDER_CERT',
   'SOCIAL', 'secondhand.price.drop.subscribed', 'secondhand.sale.restock',
   'secondhand.campaign.started', 'REMINDER_APPROVAL'
 );

UPDATE notification_channel_config
   SET route_template = '/pages/secondhand/order-detail/index?id={id}',
       updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
 WHERE kind = 'TRADE_ORDER' AND route_template = '';
UPDATE notification_channel_config
   SET route_template = '/pages/errand/order-detail/index?id={id}',
       updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
 WHERE kind = 'ERRAND_ACCEPTED' AND route_template = '';
UPDATE notification_channel_config
   SET route_template = '/pages/content-detail/index?id={id}',
       updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
 WHERE kind IN ('SOCIAL_COMMENT', 'SOCIAL_REPORT') AND route_template = '';
UPDATE notification_channel_config
   SET route_template = '/pages/announcement/detail/index?id={id}',
       updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
 WHERE kind = 'SYSTEM_ANNOUNCEMENT' AND route_template = '';
UPDATE notification_channel_config
   SET route_template = '/pages/security/login-logs/index',
       updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
 WHERE kind = 'SECURITY_ALERT' AND route_template = '/v2/pages-trade/security/index';
