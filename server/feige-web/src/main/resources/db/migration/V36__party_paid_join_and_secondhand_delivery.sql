-- =====================================================
-- V36: PM 报告 P1 功能 — 组局付费真代收 + 二手发货单号
-- 对应: audit-findings/pm-social-errand.md(P0-5 中期/组局付费报名) +
--       audit-findings/pm-secondhand.md(P1-2 发货填运单号, 实体补运单字段)
-- 内容:
--   ① bbs_second_hand_order 幂等补列 (information_schema 检查, V32/V33/V34 同款模式):
--        delivery_no    VARCHAR(64) — 卖家填写的发货/运单号
--        delivered_time DATETIME    — 标记发货时间
--      说明: 二手详情/订单接口直接返回 Secondhand 实体，补列后字段自动透出，
--            无需额外 VO 变更。
--   ② 组局付费真代收无 DDL:
--      - 付费组局金额沿用 bbs_party.price（语义=每人费用，PartyCreateDTO/实体已有该列）；
--      - 支付状态以 bbs_pay_record(orderType='PARTY', relatedId=party_id, payState=1) 为事实源，
--        对齐 SIGNUP 报名付费模式（SignUpServiceImpl.hasPaidRecord），不引入占位报名行，
--        故 bbs_party_join 无需补 pay_state 列。
-- 幂等性: 补列经 information_schema 检查后用 PREPARE/EXECUTE 执行，可重复执行。
-- =====================================================

-- ===== ①-1 bbs_second_hand_order.delivery_no — 卖家发货单号 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'delivery_no');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `delivery_no` VARCHAR(64) DEFAULT NULL COMMENT ''卖家填写的发货/运单号'' AFTER `escrow_state`',
    'SELECT ''delivery_no column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ①-2 bbs_second_hand_order.delivered_time — 标记发货时间 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'delivered_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `delivered_time` DATETIME DEFAULT NULL COMMENT ''卖家标记发货时间'' AFTER `delivery_no`',
    'SELECT ''delivered_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. 组局付费报名链路（无 DDL）:
--    下单 POST /v1/payment/create (bizType=PARTY, bizId=partyId)，金额服务端取
--    bbs_party.price；支付成功回调 PaymentServiceImpl.fulfillBusinessOrder 的 PARTY
--    分支调用 PartyService.joinParty 真正占名额（先支付后占位，与 SIGNUP 对称）；
--    joinParty 对 price>0 的组局校验 hasPaidRecord(userId,'PARTY',partyId)。
--    名额并发防护复用既有 CAS(num_join < num) + uk_party_user 唯一键（V7 已建）。
-- 2. 存量数据: delivery_no/delivered_time 均可空，历史订单按"未发货"处理；
--    bbs_party_join 既有记录不回填（付费组局为新增能力，存量组局 price 默认 0/NULL 走免费逻辑）。
-- =====================================================
