-- =====================================================================================
-- V19 个人隐私设置落点：契约 GET/PUT /api/v2/profile-privacy 的六项设置在库里一个列都没有
--
-- 起因与 V14~V18 同源：交付面按契约建模，V1 的表按"看起来够用的列"建。
-- {@code ProfilePrivacySettingsPort} 建好之后没有任何适配器可以实现它——不是"适配器难写"，
-- 而是六项事实在 V1~V18 里全部没有落点。没有落点时的两种错误做法都在这条路上等着：
--   * 把 direct_message_policy 折进 V1 的 user_profile_privacy：那张表只有
--     show_homepage_to / show_online_status / show_history_to，语义是"别人能不能看我的主页/历史"，
--     与"谁能给我发私信"没有一项同名或同义；折进去等于让一次私信设置的 PUT 重写主页可见性；
--   * 把设置存在客户端：隐私开关一旦由客户端自证，"只允许认证同学私信"就成了一个可被
--     抓包改掉的展示文案，而私信准入是按它判定的。
--
-- 为什么是新表而不是给 user_profile_privacy 加列：那张表的主键是 account_id 单列，
-- 即"一个账号全局一行"；本设置必须是"一个账号在每个学校一行"。理由有两条，都是可验证的：
--   1) 判定时机带租户——私信准入发生在某个学校的会话里，读者与被读者同校与否由学校决定；
--   2) V1 那张表的 tenant_id 只记录了建行时的学校，账号在第二个学校改设置会写进同一行，
--      两个学校的设置互相覆盖，且没有任何一列能回答"这条设置属于哪个学校"。
-- 把新语义压进旧主键，等于用一次 ALTER 制造一个静默串校的设置存储。
--
-- 组成：
--   A. 新表 profile_privacy_setting（PK = account_id + tenant_id，全量 upsert 的落点）；
--   B. schema_catalog 登记 A。
--
-- 刻意不做的事：
--   * 不给 V1 的 user_profile_privacy 动任何一列——它承载的三项判定输入有各自的读路径，
--     本表不替代它，两张表在 {@code UserProfilePrivacyPort} 与 {@code ProfilePrivacySettingsPort}
--     两个端口下各写各的；
--   * 不建"设置变更历史"表——隐私设置是可覆写的偏好而非资金/审核事实，
--     历史由 {@code operation_audit} 承担；本表只保留当前值 + version（CAS 载体）。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 个人隐私设置
-- 六列全部 NOT NULL 且带默认值：读路径因此不需要区分"没设过"和"设成了 false"——
-- 无行 = 未设置 = 由应用层给 {@code ProfilePrivacySettings.defaults()}，有行 = 六项俱全。
-- 若允许 NULL，"未设置"就有两种表示法，而默认值会在端口层和应用层各写一份并迟早漂移。
-- 默认值与 defaults() 逐项对齐，唯一"偏保守"的是 show_favorites_list = 0：
-- 收藏行为本身是隐私，默认公开等于把"谁收藏了受闸门内容"的清单交给读者之外的人。
-- allow_search_indexing 是本人对"我的内容是否进搜索镜像"的意愿位，本表只存事实；
-- 它在读侧的执行点在搜索镜像的策略谓词，不在这里。
-- 时间列用 DATETIME(6)（全库统一 UTC 微秒），version 是 CAS 载体而非乐观锁装饰：
-- 全量 upsert 与并发 PUT 相撞时必须有一方看到版本号不匹配并重来，否则后写静默覆盖前写。
CREATE TABLE profile_privacy_setting (
    account_id            BINARY(16)  NOT NULL,
    tenant_id             BIGINT      NOT NULL,
    direct_message_policy VARCHAR(24) NOT NULL DEFAULT 'EVERYONE' COMMENT 'EVERYONE/VERIFIED_ONLY/FOLLOWERS_ONLY/NONE',
    show_following_list   TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '关注列表对谁可见；默认公开',
    show_favorites_list   TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '收藏清单对谁可见；默认不公开（收藏本身是隐私）',
    show_wallet_entry     TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '个人主页是否展示钱包入口',
    allow_search_indexing TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '本人内容是否允许进搜索镜像',
    show_campus_badge     TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否展示校园标识（年级/学院徽章）',
    updated_at            DATETIME(6) NOT NULL,
    version               BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (account_id, tenant_id),
    KEY idx_profile_privacy_tenant (tenant_id, account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：本人隐私设置当前值，每校一行；变更历史走 operation_audit';

-- ---------------------------------------------------------------- B. 目录登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('profile_privacy_setting', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'social', 'V19__profile_privacy_settings.sql');
