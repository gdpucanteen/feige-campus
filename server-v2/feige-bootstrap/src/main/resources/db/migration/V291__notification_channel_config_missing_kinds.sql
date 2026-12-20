-- V291（2026-12-20）：补齐通知渠道配置缺口，并清掉历史路由模板占位符。
--
-- 1) V111 播种的 route_template 含 {id}，而 2026-11-07 起保存曾直接拒绝带占位符的路由；
--    运维点编辑只改开关也会被拒绝，导致「开关保存不了」。投递时事件自带 route 优先，
--    这里把无法再保存的历史占位模板清空，让配置可正常保存（无事件 route 时适配器回退默认页）。
-- 2) 后续新增的若干通知 kind 只发了通知、没有 notification_channel_config 行：页面上
--    看不到开关/模板落点，适配器也读不到管理端的开关（订阅渠道尤其会绕过开关）。
--    这里补齐实际生产者在用、但缺行的 kind；模板 ID 留空保持 fail-closed。
--    - 发送给普通用户（学生/买方/卖方/作者/骑手）的 kind；
--    - 发送给管理人员（审批复核人）的 REMINDER_APPROVAL（默认只站内，需显式打开才外发）。
--
-- 可回滚：U291 删除本迁移插入的行，并恢复被清理的 5 条历史占位路由。

UPDATE notification_channel_config
   SET route_template = '',
       updated_by = 'system',
       updated_at = UTC_TIMESTAMP(6)
 WHERE route_template LIKE '%{%' OR route_template LIKE '%}%';

-- V2 安全中心已迁到 pages-trade 分包；旧固定页路径一并改为当前真实页，避免无事件 route 时跳错。
UPDATE notification_channel_config
   SET route_template = '/v2/pages-trade/security/index',
       updated_by = 'system',
       updated_at = UTC_TIMESTAMP(6)
 WHERE kind = 'SECURITY_ALERT'
   AND route_template = '/pages/security/login-logs/index';

INSERT IGNORE INTO notification_channel_config
    (kind, subscribe_template_id, official_template_id, route_template, channel_flags,
     field_mapping, updated_by, updated_at, created_at) VALUES
-- 用户通知（内容作者/被处分学生/骑手/社交互动）
('CONTENT_REVIEW', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('CONTENT_MODERATION', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SCHOOL_USER_SANCTION', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('RIDER_CERT', '', '', '/v2/pages-trade/rider-onboarding/index',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SOCIAL', '', '', '',
 '{"subscribe":false,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
-- 二手可订阅提醒（价格下降/恢复在售/校园专题开始），使用各自 templateKey 作为 kind
('secondhand.price.drop.subscribed', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('secondhand.sale.restock', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('secondhand.campaign.started', '', '', '',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
-- 管理人员通知（审批复核提醒；默认只站内，运营显式打开订阅/服务号并填模板后才外发）
('REMINDER_APPROVAL', '', '', '',
 '{"subscribe":false,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
