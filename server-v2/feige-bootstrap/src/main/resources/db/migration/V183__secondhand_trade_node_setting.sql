-- V183：二手交易节点时限后台可配（owner 2026-11-12："节点什么都可以自己设置，你帮我补就好了"）。
--
-- 到账期（V173 secondhand_payout_hold_settings）、议价时限（V182 secondhand_trade_timing）已经可配，
-- 二手流程里只剩两个时间点写死在代码里：
--   ① 买家确认收货后、放款未成功时兜底再放一次的等待——原固定 7 天
--      （SecondhandListingReadService / SecondhandOrderService 的 AUTO_RELEASE 分支）；
--   ② 仲裁立案后必须提交凭证的举证窗——原固定 2 天（CommerceConfiguration 静态默认的
--      OrderTimeoutPolicy.evidenceWindow，ArbitrationCase.file 用它算出 evidenceDeadline）。
-- 这两处都是"节点"，运营应当能按校区节奏自己调，而不是每次发版改常量。
--
-- 与售后冻结/议价时限同一做法：一个租户一行，没配过 = 默认 7 天 / 48 小时，
-- 改配置只影响之后到期的判定（已经落库的 receivedAt / filedAt 时间戳不回改）。

CREATE TABLE secondhand_trade_node_setting (
    tenant_id                 BIGINT      NOT NULL COMMENT '租户',
    auto_release_grace_days   INT         NOT NULL DEFAULT 7 COMMENT '确认收货后兜底放款等待（天，1~30）',
    evidence_hours            INT         NOT NULL DEFAULT 48 COMMENT '仲裁立案后举证时限（小时，1~168）',
    revision                  INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at                DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by                BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手闲置交易节点时限（运营自助配置）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_trade_node_setting', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V183__secondhand_trade_node_setting.sql');
