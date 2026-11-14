-- V182：二手议价时限后台可配（owner 2026-11-12："还有什么可以自定义设置的地方，帮我加上"）。
--
-- 口径：V131 上线以来"还价 24 小时过期、卖家接受后 2 小时内必须下单"写死在领域常量里；
-- 这两个窗口会随客单价/校园作息变化（寒暑假、毕业季），运营应当能自己调，而不是每次发版改代码。
-- 与售后冻结同一做法：一个租户一行，没配过 = 默认 24/2（见 SecondhandTradeTiming.DEFAULTS），
-- 改配置只影响之后发出的报价（已发出/已接受的按入单时算死的 expires_at 走完）。

CREATE TABLE secondhand_trade_timing (
    tenant_id            BIGINT      NOT NULL COMMENT '租户',
    offer_ttl_hours      INT         NOT NULL DEFAULT 24 COMMENT '还价有效期（小时，1~72）',
    accepted_ttl_hours   INT         NOT NULL DEFAULT 2 COMMENT '卖家接受后买家必须下单的窗口（小时，1~24）',
    revision             INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at           DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by           BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手闲置议价时限（运营自助配置）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_trade_timing', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V182__secondhand_trade_timing.sql');

