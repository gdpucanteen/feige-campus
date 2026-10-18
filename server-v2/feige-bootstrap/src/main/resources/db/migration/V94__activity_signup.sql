-- =====================================================================================
-- V94 活动报名事实表 + 活动占座计数列：把 CT-A1（活动报名/名额/签到/候补链路完全未装配）落地。
--
-- 为什么这张表一度不存在：V7 里它曾被建出来，随后在"孤儿表清零"（2026-09-22）时被移除——
-- 当时 activity_signup / lottery_draw / party_group / party_member / clock_in_record / score_entry
-- 六张表自建成起零读写方（无领域类、无路由），而未交付功能不得先占生产 schema。
-- 本迁移按当时的约定把表、catalog 登记与读写路径**一起**交付，不再是先建表后补实现。
--
-- 两条必须写清的口径：
--
-- 1) capacity = 0 表示"不限名额"，不是"0 个座位"。建单入口 capacity 缺省为 0，
--    若把 0 读成"零座位"，则任何未填名额的活动都无人可报——那不是校验，是故障。
--    因此"是否满员"必须写成 capacity > 0 AND signed_up_count >= capacity，
--    不能简化成 signed_up_count >= capacity（后者会把不限名额的活动判成永远满员）。
--
-- 2) signed_up_count 是"占座数"，不是"报名数"：候补（WAITLISTED）不占座，不计入。
--    它存在的唯一理由是防超卖——名额裁决必须落在单行条件 UPDATE 上
--    （UPDATE activity SET signed_up_count = signed_up_count + 1 WHERE id=? AND 占座数 < capacity），
--    由 InnoDB 行锁保证原子。反过来，"应用层先 COUNT(*) 再 INSERT"在默认隔离级别下是
--    TOCTOU：两个事务可以各自读到"还剩 1 个座位"然后都插入，名额被击穿。
--    计数与报名行必须在同一事务内一增一插（UnitOfWork），取消时一减一改，防止两者漂移。
--
-- 3) 候补顺序不另开排序列：id 是 UUIDv7，按 id 升序即报名先后，与全域游标分页同口径。
-- -------------------------------------------------------------------------------------
-- 只做 SIGNUP（报名型）活动的报名。PARTY/BOUNTY/CLOCK_IN/LOTTERY 各有专属事实
-- （组局成员/赏金/打卡规则/抽奖轮次），不混进这张表。
-- =====================================================================================

CREATE TABLE activity_signup (
    id             BINARY(16)   NOT NULL COMMENT '行 ID（UUIDv7，时间序；候补递补按此升序 = 报名先后）',
    tenant_id      BIGINT       NOT NULL COMMENT '归属学校（与 activity 同租户，写入时以活动行为准，不取请求参数）',
    activity_id    BINARY(16)   NOT NULL COMMENT '活动 ID',
    account_id     BINARY(16)   NOT NULL COMMENT '报名人账号 ID',
    state          VARCHAR(16)  NOT NULL COMMENT 'SIGNED_UP 已占座 / WAITLISTED 候补 / CANCELLED 已取消 / CHECKED_IN 已签到',
    checked_in_at  DATETIME(6)  NULL     COMMENT '签到时刻（UTC）；仅 CHECKED_IN 有值',
    created_at     DATETIME(6)  NOT NULL COMMENT '首次报名时刻（UTC）',
    updated_at     DATETIME(6)  NOT NULL COMMENT '最后一次状态变更时刻（UTC）',
    version        BIGINT       NOT NULL DEFAULT 1 COMMENT '乐观锁版本号',
    PRIMARY KEY (id),
    UNIQUE KEY uk_activity_signup (activity_id, account_id),
    KEY idx_signup_activity_state (activity_id, state, id),
    KEY idx_signup_account (tenant_id, account_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：活动报名事实（一人一活动一行，取消后原行复用）';

-- 占座计数：条件 UPDATE 的裁决列。NOT NULL DEFAULT 0 不是编造性回填——
-- 本迁移执行前 activity_signup 表根本不存在，任何活动的真实占座数就是 0。
-- 位置：AFTER waitlist_capacity，与"容量"事实相邻。
ALTER TABLE activity
    ADD COLUMN signed_up_count INT NOT NULL DEFAULT 0
        COMMENT '已占座数（不含候补、不含取消）；capacity>0 时与 capacity 比较裁决满员'
        AFTER waitlist_capacity;

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('activity_signup', 'TENANT_OWNED', 'tenant_id', 'account_id', 0, NULL, NULL,
        NULL, 'platform',
        'V94__activity_signup.sql');
