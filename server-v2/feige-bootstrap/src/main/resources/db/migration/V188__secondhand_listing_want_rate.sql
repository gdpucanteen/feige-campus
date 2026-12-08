-- 想要频控的原子租约行：同一 (租户,用户,UTC日) 由 SELECT ... FOR UPDATE 串行化，
-- 冷却/日额度判定与 want 事实插入同事务，禁止应用层 count 后 insert 的竞态。
CREATE TABLE `secondhand_listing_want_rate` (
    `tenant_id` BIGINT NOT NULL,
    `user_id` BINARY(16) NOT NULL,
    `day_start` DATE NOT NULL,
    `used_count` INT NOT NULL DEFAULT 0,
    `last_want_at` DATETIME(6) NULL,
    PRIMARY KEY (`tenant_id`, `user_id`, `day_start`),
    KEY `idx_sh_want_rate_day` (`day_start`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO schema_catalog
(table_name, classification, tenant_column, owner_column, append_only, pii_columns,
 retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('secondhand_listing_want_rate', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
        NULL, NULL, 'commerce', 'V188__secondhand_listing_want_rate.sql');
