-- V59: Account.phone 聚合改造（2026-10-06）——删除 wechat_binding.phone 明文冗余列。
--
-- 事实链：微信手机号授权解出的号码自 V56 起就走既有注册链路（register → Account.
-- phone_ciphertext/phone_hmac_index，与口令注册同密级），wechat_binding.phone 从上线起
-- 就是零读方的明文冗余副本。账号聚合是手机号的唯一事实源，绑定表只表达 openid ↔ 账号归属。
-- 应用层（端口/仓储/用例）已同步去掉 phone 参数。
--
-- 数据：现网该列仅 staging E2E 数据，随列删除；无保留义务（账号聚合持有同事实的密文形态）。

ALTER TABLE wechat_binding DROP COLUMN phone;
