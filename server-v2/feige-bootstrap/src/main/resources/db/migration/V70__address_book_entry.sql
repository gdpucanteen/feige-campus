-- V70: 用户地址簿（收发件地址选择器的事实表）+ 二手订单自取地点落库补口。
--
-- 背景：跑腿发单的取/送地点与二手下单的自取地点此前都是纯文本快照（errand_order 的
-- pickup_point/deliver_to_point，secondhand_order 的 pickupAddress 契约收下但不落库），
-- 用户每次发单都要重打一遍地址。本迁移补上"地址簿"事实：每账号自己的常用地址条目，
-- 发单/下单时从地址簿选择后把文本快照写进订单（订单不引用地址簿 ID，地址簿条目
-- 删除/改名不影响历史订单——快照语义与美团跑腿一致）。
--
-- 建模口径：
--   * (tenant_id, account_id) 私有：只有本人可读写，跨账号同租户也按不存在答（404）；
--   * 联系人电话是 PII：与 account.phone_ciphertext 同一套 AES-GCM 字段级加密，
--     AAD 绑定行身份（address:<id>:phone），响应里只出服务端脱敏形态，明文永不出门；
--   * is_default = 置顶（同账号同时至多一条，置顶/取消由应用服务以两条写保证）；
--   * last_used_at = 最近一次随单使用时刻，列表按"默认在前 + 最近使用在前"排序；
--   * 每账号上限 50 条（应用服务判定，QUOTA_EXCEEDED），列表一次拉全、无需游标分页；
--   * 软删除（deleted_at）：地址簿是用户资产，误删可由 DBA 按行恢复，读路径恒过滤。

CREATE TABLE address_book_entry (
    id               BINARY(16)      NOT NULL,
    tenant_id        BIGINT          NOT NULL,
    account_id       BINARY(16)      NOT NULL,
    point_name       VARCHAR(120)    NOT NULL COMMENT '地点名称，如：海伦堡·青云台8栋 / 一号宿舍楼菜鸟驿站',
    door_detail      VARCHAR(120)    NULL COMMENT '门牌详情：单元、楼层、门牌号等，可空',
    contact_name     VARCHAR(32)     NULL COMMENT '联系人姓名，可空（空 = 只存地点不存联系人）',
    phone_ciphertext VARBINARY(512)  NULL COMMENT '联系人电话 AES-GCM 密文（AAD address:<id>:phone），与 account.phone 同一套密钥体系',
    is_default       TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '默认/置顶地址；同账号同租户至多一条',
    last_used_at     DATETIME(6)     NULL COMMENT '最近一次随单使用时刻（选择器选中即触达）',
    version          BIGINT          NOT NULL DEFAULT 1,
    created_at       DATETIME(6)     NOT NULL,
    updated_at       DATETIME(6)     NOT NULL,
    deleted_at       DATETIME(6)     NULL,
    PRIMARY KEY (id),
    KEY idx_addr_book_owner (tenant_id, account_id, deleted_at, is_default, last_used_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：用户地址簿（跑腿取送/二手自取的地址选择器事实）';

-- 二手订单补落自取地点：契约 SecondhandOrderCreateRequest.pickupAddress 此前被
-- 接受但不落库（V2SecondhandOrderController javadoc 明记的缺口）。长度与契约一致（200）。
ALTER TABLE secondhand_order
    ADD COLUMN pickup_address VARCHAR(200) NULL COMMENT '买家自取地点快照（下单时随单冻结，选自地址簿或手填）' AFTER item_title;

-- schema_catalog 登记：TENANT_OWNED、非 append_only（可编辑可软删）、密文列 phone_ciphertext。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('address_book_entry', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'phone_ciphertext',
     NULL, NULL, 'commerce', 'V70__address_book_entry.sql');
