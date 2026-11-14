-- V181：拆除平台风险准备金（owner 2026-11-12：*"风险准备金、历史欠款兜底，根本就不需要这东西"*）。
--
-- 为什么现在可以删：
--   V179 对齐行业后，确认收货 → 钱到卖家账户但冻结 → 到账期满才可提现；
--   到账期内可原路退款，期满后平台只调解、不再强制扣款，因此**不会再产生卖家欠款**。
--   既然不会有欠款，"卖家钱包付不出 → 平台先垫 → 再向卖家追偿"这条第三层兜底链就没有存在前提。
--   代码面（domain/policy、两个端口、两个适配器、SellerDebtService 的 reserve 分支、
--   后台 GET/PUT /risk-reserve、管理端权限规则、前端卡片与 API、契约两条 schema、四语文案）
--   与本次迁移同批删除。
--
-- 保留什么：`secondhand_seller_debt` 台账本身不删（改造前可能已有历史行，删表等于删数据），
--   它的冲销与提现/发布两道闸门继续对历史行生效；但不再写入新行，也不再需要"补偿工单号"列。
--
-- 顺序：先减 schema 目录登记，再删表（目录门禁核对"登记行残留但表已不存在"）。
DELETE FROM schema_catalog WHERE table_name = 'secondhand_risk_reserve_settings';

DROP TABLE IF EXISTS `secondhand_risk_reserve_settings`;

-- 补偿工单号：V181 起不再开单，列随功能一起退场（历史行里的旧值一并消失，已无读取方）。
ALTER TABLE `secondhand_seller_debt` DROP COLUMN `reserve_case_id`;