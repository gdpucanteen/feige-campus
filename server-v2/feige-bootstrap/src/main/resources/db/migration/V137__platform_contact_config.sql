-- V137: 平台客服联系方式（GLOBAL 单行）——管理后台上传微信客服二维码 + 可选客服公告，
-- 小程序帮助页「微信客服」入口读此配置弹二维码，引导用户长按识别添加并描述问题。
--
-- 参照 V107 nav_config 的全局单行范式：id 是固定哨兵值
-- （UNHEX('00000000000000000000000000000001')，15 个 0x00 + 最低位 0x01，
-- 与 JooqPlatformContactConfigRepository 的常量同值），乐观锁 version +
-- updated_by/updated_at 行内留最近变更事实。管理端首次保存才落行（CAS 0 行路径建行），
-- 未建行时读方按「缺省空配置 version=0」处理，不在迁移里播种。
--
-- service_qr_media_id 只存媒体对象 UUID（PublicId，BINARY(16) 大端），绝不落短时效
-- 签名 URL（与 V107 nav_config 头注同口径）：签名 URL 分钟级过期，由端上经
-- POST /api/v2/media/download-urls 按需换签。未配置（无行或两列 NULL）时 C 端
-- 两字段原样回 null，端上 fail-closed 隐藏客服入口，不渲染空卡片。
CREATE TABLE platform_contact_config (
    id                  BINARY(16)   NOT NULL COMMENT '单行哨兵主键 UNHEX(00…01)，与仓储常量同值',
    service_qr_media_id BINARY(16)   NULL COMMENT '微信客服二维码媒体对象（PublicId UUIDv7 字节）；NULL=未配置',
    announcement        VARCHAR(500) NULL COMMENT '客服公告（服务时间/响应预期等，≤500 字）；NULL=未配置',
    version             BIGINT       NOT NULL COMMENT '乐观锁版本；无行时读方按 0 处理',
    updated_by          BINARY(16)   NULL COMMENT '最近一次变更操作者 PublicId；从未变更时 NULL',
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT 'GLOBAL 平台客服联系方式（单行，微信客服二维码 mediaId + 公告）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('platform_contact_config', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级单行设置，无学校归属', 'platform', 'V137__platform_contact_config.sql');
