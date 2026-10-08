-- V62: wechat_binding 的 pii 登记与实表对账同步（2026-10-06）。
--
-- 事实链：V56 登记 pii_columns='phone'（绑定表当时的明文手机号列）；
-- V59 删除该列（明文冗余副本，账号聚合持有同事实的密文形态）后，
-- schema_catalog 的登记未同步——迁移排演的 pii 对账校验
-- （V2MigrationRehearsalIT#catalogMatchesRealSchema）按登记实查报缺。
--
-- 本迁移把登记清空：wechat_binding 现表（id/tenant_id/account_id/openid/created_at）
-- 无 pii 密文列；openid 的 USER_OWNED 归属语义由 classification 承载，不在 pii_columns 表达。

UPDATE schema_catalog SET pii_columns = NULL WHERE table_name = 'wechat_binding';
