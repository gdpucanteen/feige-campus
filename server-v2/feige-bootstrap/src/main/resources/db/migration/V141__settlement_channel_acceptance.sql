-- =====================================================================================
-- V141 出款渠道受理事实落库（P0-04）
--
-- 背景：渠道异步受理（ACCEPTED_ASYNC）后结算单仍停在 PENDING，受理事实只存在于内存；
-- 重启/对账/人工裁决都无从区分"只是提现申请"与"渠道已经接单"。于是驳回与超时对账都会
-- 解冻余额——渠道已打款、本地钱又回到可用，用户可再提一次（双出）。
--
-- 口径：
--   * channel_accepted_at 非空 = 渠道已接单（受理可能已发生真实打款），此后只允许
--     渠道确认失败/人工确认失败才解冻；渠道确认成功走 SETTLED。
--   * channel_ref 保存渠道受理单号/批次号，供对账与客服追溯；仅受理后非空。
--   * 状态列宽 24 足够承载 PAYOUT_ACCEPTED / STUCK，无需改类型；settlement_record
--     已在 schema_catalog 登记，本迁移只加列。
-- =====================================================================================
ALTER TABLE settlement_record
    ADD COLUMN channel_ref VARCHAR(160) NULL
        COMMENT '出款渠道受理单号/批次号；渠道受理后非空'
        AFTER failure_reason,
    ADD COLUMN channel_accepted_at DATETIME(6) NULL
        COMMENT '渠道受理时刻；非空表示渠道已接单，禁止自动/人工解冻（只有渠道确认失败才释放）'
        AFTER channel_ref;
