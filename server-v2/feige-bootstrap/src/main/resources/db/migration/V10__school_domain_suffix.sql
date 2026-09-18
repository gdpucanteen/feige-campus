-- =====================================================================================
-- V10 学校邮箱域名后缀落点（身份竖切片真库验证暴露）
--
-- School 聚合持有 encryptedDomainSuffix（学生邮箱自动认证按域名判定归属学校），
-- 但 V1/V9 都没给它列。仓储在缺列时直接抛错而不是静默丢弃——这是刻意的：
-- 域名后缀一旦丢了，EDU_EMAIL_AUTO 认证就会把学生归到错误的学校，
-- 而"认证到别的学校"是租户隔离事故，不是可以事后补的数据缺口。
--
-- 与 phone/student_number 同一套路：密文列 + 不进契约、不进日志。
-- 唯一索引刻意不加：同域名可能对应多个学校（同名大学的分校区），去重是业务规则而不是存储约束。
-- =====================================================================================

ALTER TABLE school
    ADD COLUMN domain_suffix_ciphertext VARBINARY(512) NULL COMMENT 'AES-256-GCM 加密的邮箱域名后缀，AAD 绑 school_id' AFTER access_policy_mode;

UPDATE schema_catalog SET pii_columns = 'domain_suffix_ciphertext' WHERE table_name = 'school';
