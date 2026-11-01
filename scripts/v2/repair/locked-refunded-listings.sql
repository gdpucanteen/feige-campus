-- ============================================================================
-- REF-01 历史数据修复：全额退款/取消后商品仍停在 LOCKED
--
-- 背景：2026-10-31 之前退款完成路径只改订单/发通知，不归还库存、不把商品放回
--       ON_SALE；卖家会永久失去一件已退款商品。代码修复已覆盖未来路径，
--       本脚本用于盘点并修复历史行。
--
-- 安全口径：
--   1. 默认只读：所有修复语句在事务里，末尾是 ROLLBACK；人工核对后再改 COMMIT。
--   2. 只处理同时满足下列条件的商品：
--        - listing.state = 'LOCKED' 且未软删
--        - 至少有一条终态订单（CANCELLED/CLOSED 或 payment_state=REFUNDED_FULL）
--        - 没有任何非终态订单（存在在途/已完成订单时一律跳过，交人工判断）
--   3. 预约只归还 ACTIVE/CONSUMED 行；已 RELEASED 的不重复加库存。
--   4. 库存按"即将归还的预约数量"增加；库存行缺失且有应还数量时补建。
--
-- 用法：在目标库的只读副本先跑第 1、2 段，核对数量与明细后，再在维护窗口
--       对主库执行第 3 段（把最后的 ROLLBACK 改成 COMMIT）。
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1) 候选明细（只读）：这些行会被第 3 段修复
-- ---------------------------------------------------------------------------
SELECT BIN_TO_UUID(l.id)                                  AS listing_id,
       l.tenant_id,
       l.state                                            AS listing_state,
       BIN_TO_UUID(o.id)                                  AS order_id,
       o.order_state,
       o.payment_state,
       o.refunded_minor,
       COUNT(r.id)                                        AS reservation_rows,
       COALESCE(SUM(CASE WHEN r.state IN ('ACTIVE', 'CONSUMED') THEN r.quantity ELSE 0 END), 0)
                                                          AS return_quantity
FROM secondhand_listing l
JOIN secondhand_order o
  ON o.listing_id = l.id
LEFT JOIN secondhand_listing_reservation r
  ON r.listing_id = l.id
 AND r.order_id = o.id
WHERE l.state = 'LOCKED'
  AND l.deleted_at IS NULL
  AND (o.order_state IN ('CANCELLED', 'CLOSED') OR o.payment_state = 'REFUNDED_FULL')
  AND NOT EXISTS (
      SELECT 1
      FROM secondhand_order a
      WHERE a.listing_id = l.id
        AND a.order_state NOT IN ('CANCELLED', 'CLOSED')
        AND a.payment_state <> 'REFUNDED_FULL'
  )
GROUP BY l.id, l.tenant_id, l.state, o.id, o.order_state, o.payment_state, o.refunded_minor
ORDER BY l.tenant_id, l.updated_at, l.id;

-- ---------------------------------------------------------------------------
-- 2) 人工核对面（只读）：LOCKED 但没有终态订单的商品 — 本脚本不改，逐条查
-- ---------------------------------------------------------------------------
SELECT BIN_TO_UUID(l.id) AS listing_id, l.tenant_id, l.updated_at,
       (SELECT COUNT(*) FROM secondhand_order o WHERE o.listing_id = l.id) AS order_rows
FROM secondhand_listing l
WHERE l.state = 'LOCKED'
  AND l.deleted_at IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM secondhand_order o
      WHERE o.listing_id = l.id
        AND (o.order_state IN ('CANCELLED', 'CLOSED') OR o.payment_state = 'REFUNDED_FULL')
  )
ORDER BY l.updated_at;

-- ---------------------------------------------------------------------------
-- 3) 修复（事务内执行；默认 ROLLBACK）
-- ---------------------------------------------------------------------------
START TRANSACTION;

CREATE TEMPORARY TABLE ref01_candidates (
    listing_id BINARY(16) NOT NULL PRIMARY KEY,
    tenant_id  BIGINT     NOT NULL
);

INSERT INTO ref01_candidates (listing_id, tenant_id)
SELECT l.id, l.tenant_id
FROM secondhand_listing l
WHERE l.state = 'LOCKED'
  AND l.deleted_at IS NULL
  AND EXISTS (
      SELECT 1 FROM secondhand_order o
      WHERE o.listing_id = l.id
        AND (o.order_state IN ('CANCELLED', 'CLOSED') OR o.payment_state = 'REFUNDED_FULL')
  )
  AND NOT EXISTS (
      SELECT 1 FROM secondhand_order a
      WHERE a.listing_id = l.id
        AND a.order_state NOT IN ('CANCELLED', 'CLOSED')
        AND a.payment_state <> 'REFUNDED_FULL'
  );

-- 先把"本次要还的库存"冻结成快照：必须在状态更新前算，否则 ACTIVE 行已变 RELEASED。
CREATE TEMPORARY TABLE ref01_return_stock (
    listing_id BINARY(16) NOT NULL PRIMARY KEY,
    quantity   INT        NOT NULL
);

INSERT INTO ref01_return_stock (listing_id, quantity)
SELECT r.listing_id, SUM(r.quantity) AS quantity
FROM secondhand_listing_reservation r
JOIN ref01_candidates c ON c.listing_id = r.listing_id
JOIN secondhand_order o ON o.id = r.order_id AND o.listing_id = r.listing_id
WHERE r.state IN ('ACTIVE', 'CONSUMED')
  AND (o.order_state IN ('CANCELLED', 'CLOSED') OR o.payment_state = 'REFUNDED_FULL')
GROUP BY r.listing_id;

-- 归还预约：ACTIVE（未付款）与 CONSUMED（付款后）都落 RELEASED，语义与代码 release/restoreConsumed 一致。
UPDATE secondhand_listing_reservation r
JOIN ref01_candidates c ON c.listing_id = r.listing_id
JOIN secondhand_order o ON o.id = r.order_id AND o.listing_id = r.listing_id
SET r.state = 'RELEASED',
    r.released_at = NOW(6),
    r.release_reason = 'REF-01历史退款修复',
    r.updated_at = NOW(6)
WHERE r.state IN ('ACTIVE', 'CONSUMED')
  AND (o.order_state IN ('CANCELLED', 'CLOSED') OR o.payment_state = 'REFUNDED_FULL');

-- 有库存行的：按归还数量加回去（与 JooqReservationRepository 的 +quantity 同口径）。
UPDATE secondhand_listing_stock s
JOIN ref01_return_stock q ON q.listing_id = s.listing_id
SET s.available = s.available + q.quantity,
    s.version = s.version + 1,
    s.updated_at = NOW(6);

-- 库存行缺失但确有应还数量的：补建（单件模型初值即归还量；已有行不受影响）。
INSERT INTO secondhand_listing_stock (listing_id, tenant_id, available, version, updated_at)
SELECT q.listing_id, c.tenant_id, q.quantity, 0, NOW(6)
FROM ref01_return_stock q
JOIN ref01_candidates c ON c.listing_id = q.listing_id
LEFT JOIN secondhand_listing_stock s ON s.listing_id = q.listing_id
WHERE s.listing_id IS NULL
  AND q.quantity > 0;

-- 商品回到在售；版本自增给并发 CAS 一个明确的新版本。
UPDATE secondhand_listing l
JOIN ref01_candidates c ON c.listing_id = l.id
SET l.state = 'ON_SALE',
    l.version = l.version + 1,
    l.updated_at = NOW(6)
WHERE l.state = 'LOCKED';

-- 事务内回读：candidates 里已无 LOCKED；修复后的商品库存 > 0（无库存行的老数据除外）。
SELECT COUNT(*) AS remaining_locked
FROM secondhand_listing l
JOIN ref01_candidates c ON c.listing_id = l.id
WHERE l.state = 'LOCKED';

SELECT BIN_TO_UUID(l.id) AS listing_id, l.state, s.available
FROM secondhand_listing l
JOIN ref01_candidates c ON c.listing_id = l.id
LEFT JOIN secondhand_listing_stock s ON s.listing_id = l.id
ORDER BY l.id;

-- 核对无误后把下面一行改成 COMMIT；
ROLLBACK;
