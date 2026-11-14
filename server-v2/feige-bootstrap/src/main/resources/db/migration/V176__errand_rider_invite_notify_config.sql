-- V176（定向邀约通知渠道配置，2026-11-11）：给 kind=ERRAND_RIDER_INVITE 一张默认渠道配置行。
--
-- 为什么需要这一行：
--   1. 邀约触达现在走"领域事件 → TradeOrderNotificationHandler → NotificationApplicationService"
--      的单一出口（与 errand.accepted 同口径），kind 用 ERRAND_RIDER_INVITE。
--   2. 微信订阅消息/服务号模板按 kind 从 notification_channel_config 取模板 ID；表里没有该 kind
--      时适配器只会去 legacy yml 兜底，运维日后想给"点名邀约"单独申请模板就没有落点。
--   3. 模板 ID 留空 = 未配置，渠道 fail-closed 降级为仅站内信（含 WS 实时推送）——
--      与 V111 六条种子行同一约定，不伪装成"已接通微信"。
--
-- route_template 指向骑手待办页（app.config.ts 已注册 'rider-invites/index'）；
-- 事件处理器已把具体 route 拼进 delivery，这里只是兜底。

INSERT INTO notification_channel_config
    (kind, subscribe_template_id, official_template_id, route_template, channel_flags,
     field_mapping, updated_by, updated_at, created_at)
VALUES
('ERRAND_RIDER_INVITE', '', '',
 '/v2/pages-trade/rider-invites/index',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
