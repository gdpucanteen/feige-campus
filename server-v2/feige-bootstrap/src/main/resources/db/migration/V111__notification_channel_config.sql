-- =====================================================================================
-- V111 通知渠道按 kind 的配置表（notification_channel_config）+ notification.route 列
--
-- 设计口径：
--   * 平台级单行多档表（GLOBAL）：所有学校共享同一套"每个通知 kind 走哪些渠道、
--     用哪个微信模板、跳哪个小程序页面"的配置；kind 作主键，不挂 tenant_id。
--   * 三路渠道开关（channel_flags JSON）：subscribe=小程序订阅消息、official=服务号
--     模板消息、inApp=站内信（站内信恒为 true，留列是为了将来按 kind 关闭站内投递）。
--     任一外部渠道开关关闭 = 该 kind 在投递时由渠道适配器静默放行（非重试降级站内信），
--     不发微信。模板 ID 为空同样视为该渠道未配置，投递时 fail-closed 降级。
--   * subscribe_template_id / official_template_id 必须由运维在微信公众平台申请对应模板后
--     填入：空字符串 = 未配置，适配器抛非重试 ChannelException，降级为仅站内信。
--   * route_template 是带 {id} 占位符的小程序页面路径模板；事件处理器已经把具体 route
--     拼好（delivery.route），这里的 route_template 是兜底/覆盖：delivery.route 为空时
--     用配置渲染，{id} 取通知目标 ID。
--   * field_mapping JSON：模板 data 字段名映射，默认 {"title":"thing1","body":"thing2"}。
--     微信公众平台每个模板的字段名（thing1/phrase2/amount3...）由申请到的模板决定，
--     运维按实际模板改这里，适配器按映射组装 data。
--   * updated_by 记管理员账号（actorId 字符串），配合 operation_audit 双轨追溯。
--
-- notification.route 列：站内推送（WS）负载与微信渠道跳转共用的小程序页面路径
-- （含查询串）。历史行 NULL = 前端按 targetType/targetId 自行推导跳转。
--
-- 种子：6 个 kind 的默认行（模板 ID 全部为空 = 全部 fail-closed 降级站内信），
-- 标注"需要微信后台申请模板 ID"。上线前由管理员在管理端或直接 SQL 填入真实模板 ID。
-- =====================================================================================

CREATE TABLE notification_channel_config (
    kind                  VARCHAR(64)  NOT NULL,
    subscribe_template_id VARCHAR(128) NULL COMMENT '微信小程序订阅消息模板 ID；空=未配置，投递 fail-closed 降级站内信',
    official_template_id  VARCHAR(128) NULL COMMENT '微信服务号模板消息 ID（cgi-bin/message/template/send）；空=未配置',
    route_template        VARCHAR(255) NULL COMMENT '小程序跳转路由模板，{id} 占位符；delivery.route 为空时兜底',
    channel_flags         VARCHAR(255) NOT NULL DEFAULT '{"subscribe":true,"official":false,"inApp":true}'
                                   COMMENT 'JSON：三路渠道开关 {subscribe,official,inApp}',
    field_mapping         VARCHAR(512) NOT NULL DEFAULT '{"title":"thing1","body":"thing2"}'
                                   COMMENT 'JSON：微信模板 data 字段名映射',
    updated_by            VARCHAR(64)  NULL,
    updated_at            DATETIME(6)  NOT NULL,
    created_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (kind)
) ENGINE = InnoDB COMMENT '通知渠道按 kind 的模板/路由/开关配置（GLOBAL；kind 主键）';

-- notification.route：站内推送负载与微信跳转共用的小程序页面路径（含查询串）。
ALTER TABLE notification
    ADD COLUMN route VARCHAR(255) NULL COMMENT '小程序跳转路由（含查询串），WS 负载与微信渠道共用；历史行 NULL=前端按 targetType 推导' AFTER target_id;

-- schema_catalog 登记：GLOBAL 表，无租户列、无用户归属列、不追加写（行级 update），
-- 不含 PII（模板 ID / 路由路径是运维配置）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('notification_channel_config', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级通知渠道配置，所有学校共享，无学校归属', 'platform', 'V111__notification_channel_config.sql');

-- -------------------------------------------------------------------------------------
-- 种子数据：6 个 kind 的默认行。模板 ID 全部为空字符串 = 未配置，投递时 fail-closed
-- 降级为仅站内信。上线前需在微信公众平台申请订阅消息/服务号模板后填入真实模板 ID。
-- -------------------------------------------------------------------------------------

INSERT INTO notification_channel_config
    (kind, subscribe_template_id, official_template_id, route_template, channel_flags,
     field_mapping, updated_by, updated_at, created_at) VALUES
('TRADE_ORDER', '', '',
 '/pages/secondhand/order-detail/index?id={id}',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('ERRAND_ACCEPTED', '', '',
 '/pages/errand/order-detail/index?id={id}',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SOCIAL_COMMENT', '', '',
 '/pages/content-detail/index?id={id}',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SOCIAL_REPORT', '', '',
 '/pages/content-detail/index?id={id}',
 '{"subscribe":true,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SYSTEM_ANNOUNCEMENT', '', '',
 '/pages/announcement/detail/index?id={id}',
 '{"subscribe":false,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('SECURITY_ALERT', '', '',
 '/pages/security/login-logs/index',
 '{"subscribe":false,"official":false,"inApp":true}',
 '{"title":"thing1","body":"thing2"}',
 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
