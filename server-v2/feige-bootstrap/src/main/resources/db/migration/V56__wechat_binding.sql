-- V56: 微信无感登陆（v1）——wechat_binding 绑定表。
-- 流程（产品口径）：weapp 端 wx.login(code) → POST /api/v2/auth/wechat/session；
--   老客（openid 已绑定）→ 直接签发令牌（无感登陆）；
--   新客（未绑定）→ 409 AUTH_WECHAT_NEED_PHONE，客户端拉起微信手机号授权按钮，
--   携 phoneCode 重发：引用微信手机号授权接口解出真实手机号，走既有注册链路建号
--   （identifier=wx_{openid}，随机口令不可知，手机号事实落本表 phone 列）并绑定 openid。
-- 内容 feed 侧的账号手机号聚合改造（Account.phone）不在本批：本表 phone 先承载
-- "手机号来源=微信授权"的事实，二期再升级账号聚合。
-- 换 openid 场景（用户换微信号）走客服/管理端，本表不做历史追加（解除=删行）。

CREATE TABLE wechat_binding (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    account_id  BINARY(16)  NOT NULL,
    openid      VARCHAR(128) NOT NULL,
    phone       VARCHAR(32)  NULL COMMENT '微信手机号授权接口解出的手机号（E.164 去符号）；未授权为 NULL',
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_wechat_openid (openid),
    UNIQUE KEY uk_wechat_account (account_id),
    KEY idx_wechat_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：微信 openid ↔ 账号绑定（无感登陆）；解除=删行';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('wechat_binding', 'USER_OWNED', NULL, 'account_id', 0, 'phone',
     NULL, 'tenant_id 表达注册归属，查询一律按 account_id/openid 收窄', 'identity',
     'V56__wechat_binding.sql');
