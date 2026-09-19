-- =====================================================================================
-- V18 commerce 交付面缺口：二手商品发布/浏览 + 骑手自助档案
--
-- 与 V14/V15/V16/V17 同源的教训：端口与聚合按真实事实建模，而 V1 的表按"看起来够用的列"建。
-- 真正把 jOOQ 适配器接上时，商品成色/类目/图片/联系策略/浏览数、骑手的自助服务区域与
-- 条款接受在表里没有落点——没有落点就不是"报错"，而是要么整个路由无法实现、
-- 要么适配器把事实丢在内存里（下一次读回就是另一个值）。
-- 本迁移只补缺口，不重建任何既有表：全部是 ALTER ADD COLUMN + 一张新表。
--
-- 组成：
--   A. secondhand_listing：补 SecondhandListing 聚合的五个字段；
--   B. errand_rider_profile：补"骑手自助半区"五列（资质半区一列不动，见下）；
--   C. 新表 errand_rider_document：骑手材料提交/撤回的事实载体；
--   D. schema_catalog 登记 C。
--
-- 两处刻意不做的事：
--   * 不给 secondhand_listing 加软删/版本列——V1 建表时已有 deleted_at 与 version，
--     此前"缺软删列"的判断是把聚合字段和列名对不上号当成了缺列；本迁移只补真缺的五列。
--   * 不加"骑手资质等级/审批/停用"的任何列，也不给自助写路径任何触碰它们的机会：
--     那三列是平台侧事实，V1 的越权面正是让客户端把 qualification_level 一起提交上来。
--
-- 词汇表口径（重要）：secondhand_listing.state 存的是 {@code SecondhandListing.State} 的枚举名
-- DRAFT/ON_SALE/LOCKED/SOLD/REMOVED，与 V1 建表注释里的 LISTED/RESERVED 是同一套生命周期、
-- 两套名字。V2 从未有过该表的写入适配器（无一行历史数据），因此这里同步改注释而不是
-- 让适配器再维护一层"LISTED↔ON_SALE"翻译——两层词汇表迟早会漂。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 二手商品
-- condition_level：契约必填的成色枚举，展示口径，不参与资金计算；DEFAULT 'GOOD' 只为
--   兼容"历史上可能存在、当时根本没有该字段"的行取中性值，新写入一律显式提交。
-- category：契约 maxLength 32 的类目标识。V2 没有服务端类目字典表，因此本列只承载
--   客户端提交的展示口径，不参与任何权限或资金判定。
-- media_ids：图片媒体 ID 的 CSV（UUIDv7 字符串，最多 9 张，顺序即展示序）。
--   9 × 37 字符 + 分隔符 = 341，512 足够；与 notification_preference.muted_kinds 同口径，
--   不为此新建一张只有"父 ID + 子 ID + 序号"的关联表。
-- contact_policy：联系方式披露口径（DM_ONLY/DM_OR_VERIFY），是隐私事实而不是展示事实。
-- view_count：详情浏览计数。BIGINT——它是每日批量推进的计数器，INT 会在热门商品上溢出。
ALTER TABLE secondhand_listing
    ADD COLUMN condition_level VARCHAR(16)  NOT NULL DEFAULT 'GOOD' COMMENT '成色：NEW/LIKE_NEW/GOOD/FAIR/BROKEN' AFTER description_ciphertext,
    ADD COLUMN category        VARCHAR(32)  NULL COMMENT '类目标识（展示口径，服务端无类目字典约束）' AFTER condition_level,
    ADD COLUMN media_ids       VARCHAR(512) NULL COMMENT '图片媒体 ID CSV（UUIDv7，最多 9 张，顺序即展示序）' AFTER category,
    ADD COLUMN contact_policy  VARCHAR(16)  NOT NULL DEFAULT 'DM_ONLY' COMMENT '联系方式披露口径：DM_ONLY/DM_OR_VERIFY' AFTER media_ids,
    ADD COLUMN view_count      BIGINT       NOT NULL DEFAULT 0 COMMENT '详情浏览计数，由读路径批量推进，绝不按单次点击写库' AFTER contact_policy,
    MODIFY COLUMN state        VARCHAR(24)  NOT NULL COMMENT 'DRAFT/ON_SALE/LOCKED/SOLD/REMOVED（SecondhandListing.State 枚举名）',
    ADD KEY idx_listing_seller_page (seller_id, id);

-- ---------------------------------------------------------------- B. 骑手自助档案
-- 与既有五列（qualification_level / allowed_zone / active_from / active_to /
-- approved_at / approved_by / suspended_until）分属两个半区：那半区只有平台侧管理动作能写，
-- 本迁移新增的五列只有骑手本人能写。同一个 version 列承担两半区的 CAS——两侧都递增它，
-- 因此自助写与平台审批并发时互相可见，不会后写静默覆盖前写。
-- service_areas：契约最多 20 项、每项 ≤64 字 → 20×64+19=1299，故 VARCHAR(1300)。
-- self_updated_at：应用层每次自助写入显式给值（UTC）。刻意不用 ON UPDATE CURRENT_TIMESTAMP
--   ——那会把"平台管理员改了资质"也刷成骑手的修改时刻，契约的 updatedAt 语义就假了。
ALTER TABLE errand_rider_profile
    ADD COLUMN service_areas    VARCHAR(1300) NULL COMMENT '自助服务区域 CSV，最多 20 项、每项 ≤64 字；NULL = 从未设置' AFTER qualification_level,
    ADD COLUMN vehicle_type     VARCHAR(16)   NULL COMMENT '自助出行方式：ON_FOOT/BICYCLE/ELECTRIC/CAR；NULL = 未选择' AFTER service_areas,
    ADD COLUMN online           TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '骑手自助在线开关；与平台侧 suspended_until 无关' AFTER vehicle_type,
    ADD COLUMN terms_version    VARCHAR(32)   NULL COMMENT '骑手本人接受的跑腿服务条款版本（自助写入，平台侧不改写）' AFTER online,
    ADD COLUMN self_updated_at  DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '自助半区最后一次写入时刻（UTC，应用层显式写入）' AFTER terms_version;

-- ---------------------------------------------------------------- C. 骑手材料
-- 主键 (account_id, doc_type) 就是"同一类型只有一条当前记录"的载体：撤回不删行，
-- 只把 state 由 SUBMITTED 推到 WITHDRAWN 并记 withdrawn_at——材料要求可能再次变化，
-- 留下"曾经提交过什么"的事实才谈得上争议追溯。
-- 本表只存媒体对象 ID 引用，材料图片本体走媒体上下文的独立 ACL，因此没有 *_ciphertext 列，
-- 也不登记进 pii_columns（登记一个不存在的列会让脱敏门禁指向空气）。
CREATE TABLE errand_rider_document (
    account_id    BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    doc_type      VARCHAR(16)  NOT NULL COMMENT 'STUDENT_CARD/ID_CARD/HEALTH_CODE/VEHICLE_LICENSE',
    media_id      BINARY(16)   NOT NULL COMMENT '材料本体的媒体对象 ID；本表只存引用',
    state         VARCHAR(16)  NOT NULL COMMENT 'SUBMITTED/WITHDRAWN',
    submitted_at  DATETIME(6)  NOT NULL,
    withdrawn_at  DATETIME(6)  NULL,
    version       BIGINT       NOT NULL DEFAULT 1,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id, doc_type),
    KEY idx_rider_document_tenant (tenant_id, state, doc_type)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：骑手自助提交的资质材料引用；PK 保证同一类型一条当前记录';

-- ---------------------------------------------------------------- D. 目录登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_rider_document', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     2555, NULL, 'commerce', 'V18__commerce_listing_and_rider_self_service.sql');
