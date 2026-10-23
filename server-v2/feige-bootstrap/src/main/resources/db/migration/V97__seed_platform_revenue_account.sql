-- V97: 平台收入户播种（佣金/平台分成的对手科目）
--
-- 背景：ledger_account 此前没有任何脚本或迁移为平台科目开户，平台收入户是空集；
-- SettlementLegPlanner.requireRevenue() 拿到 null 直接 RESOURCE_NOT_FOUND，
-- 平台应收的那一截只能停在担保持有户上，永远结不进收入科目。
--
-- 为什么按学校各播一行、而不是一行 GLOBAL(tenant_id NULL)：
-- 读取侧 LedgerAccount.tenantId 是基元 long，JooqLedgerRepository.mapAccount 对 NULL
-- 按"缺列"处理，列注释里那种 GLOBAL 行今天根本读不出来；只有租户级行才真的可用。
--
-- id 形状：PublicId 只接受 UUIDv7（版本位必须是 7、变体位必须是 10xx），因此这里手工拼一个
-- 合法的 v7：48 位时间戳段置零 + 版本位 7 + rand_a 置零 + 变体位 8 + 低 15 位十六进制放学校 id。
-- 时间戳段置零是有意的——账户 id 不参与按时间的游标排序，确定性优先，U97 才能从 tenant_id
-- 精确反推出同一个 id、只删自己播下的行（学校 id 远小于 2^60，15 位十六进制足够）。
--
-- 幂等：唯一键 uk_ledger_account(kind, owner_id, currency) 因 owner_id 为 NULL 不生效
-- （MySQL 唯一索引不约束 NULL），因此用 NOT EXISTS 守住重复播种。
INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, account_nature,
                            balance_minor, frozen_minor, version, frozen, opened_at)
SELECT UNHEX(CONCAT('000000000000', '7', '000', '8', LPAD(HEX(s.id), 15, '0'))),
       s.id, 'PLATFORM_REVENUE', NULL, 'CNY', 'REVENUE', 0, 0, 1, 0, UTC_TIMESTAMP(6)
  FROM school s
 WHERE s.deleted_at IS NULL
   AND NOT EXISTS (SELECT 1 FROM ledger_account a
                    WHERE a.tenant_id = s.id
                      AND a.kind = 'PLATFORM_REVENUE'
                      AND a.currency = 'CNY');
