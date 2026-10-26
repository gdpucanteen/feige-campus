-- V119：支付渠道凭据保险柜（管理后台可上传/保存/启停）。
--
-- 背景：此前渠道凭据（微信商户私钥/APIv3 密钥、天阙 PaaS 私钥/平台公钥）只能从部署
-- 环境变量注入（.env），后台支付设置页只读。运营诉求是后台自助上传并随时启停。
-- 安全底线不变：本表只存 AES-256-GCM 密文（密钥从部署密钥域分离派生，AAD 绑定渠道名），
-- 任何读路径都不回明文；明文仅在保存校验与网关构造的服务端内存中短暂存在。
--
-- 优先级语义：DB 行存在且 enabled=1 时覆盖环境变量装配；enabled=0 时该渠道收款入口
-- 一律 503（kill switch，不影响退款/查询链路）。解密失败按"无 DB 配置"回退环境装配
-- 并在状态页明示（fail-closed 到部署基线，不 fail-open）。
CREATE TABLE payment_channel_config
(
    channel            VARCHAR(16)  NOT NULL COMMENT '渠道（WECHAT / TIANQUE）',
    enabled            TINYINT      NOT NULL DEFAULT 0 COMMENT '启停（1=启用收款；0=停用，入口 503）',
    bundle_ciphertext  VARBINARY(8192) NOT NULL COMMENT '凭据束 AES-256-GCM 密文（AAD=渠道名）',
    version            BIGINT       NOT NULL DEFAULT 0 COMMENT '乐观锁版本（每次保存 +1）',
    updated_by         VARCHAR(64)  NOT NULL COMMENT '最后变更人（管理员标识）',
    created_at         DATETIME     NOT NULL,
    updated_at         DATETIME     NOT NULL,
    PRIMARY KEY (channel),
    CONSTRAINT ck_payment_channel_config_channel CHECK (channel IN ('WECHAT', 'TIANQUE'))
) ENGINE = InnoDB COMMENT '支付渠道凭据保险柜（GLOBAL；密文存储，明文不出服务端）';

-- schema_catalog 登记：GLOBAL 表，无租户列（渠道凭据是平台级资源）；行级 update 不是
-- append-only；pii_columns 标记凭据束（密文形态存储，任何读路径不回明文）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('payment_channel_config', 'GLOBAL', NULL, NULL, 0, 'bundle_ciphertext',
     NULL, '平台级支付渠道凭据（密文），所有学校共享收单通道配置', 'platform',
     'V119__payment_channel_config_vault.sql');
