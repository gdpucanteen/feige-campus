-- V157（设置真实性 P1，2026-11-08）：注册活动取消通知类型。
--
-- 活动取消（V159）会作废报名并退款，但通知渠道配置表里没有 ACTIVITY_CANCELLED 行，
-- 管理端“通知渠道”页看不到、也配不了这个类型的模板与路由；用户只能自己刷新列表发现活动没了。
--
-- 默认只开站内信 + 小程序订阅：订阅模板 ID 留空 = 未配置，适配器 fail-closed 降级站内信；
-- 管理员在“通知渠道”页填入微信后台申请到的模板 ID 后才真正发订阅消息。
-- 路由固定校园页：活动已取消，打开详情没有可操作内容。
INSERT INTO notification_channel_config
    (kind, subscribe_template_id, official_template_id, route_template,
     channel_flags, field_mapping, updated_by, updated_at, created_at)
VALUES
    ('ACTIVITY_CANCELLED', '', '', '/v2/pages-trade/campus/index',
     '{"subscribe":true,"official":false,"inApp":true}',
     '{"title":"thing1","body":"thing2"}',
     'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
