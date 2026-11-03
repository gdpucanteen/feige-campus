-- =====================================================================================
-- V140 邀请排行榜聚合索引（GET /api/v2/invites/leaderboard）
--
-- 榜单的三条读是同一个形状：
--   WHERE tenant_id = ? AND created_at >= ? GROUP BY inviter_id            （前 20 名）
--   同上 AND inviter_id = ?                                                （我的成绩）
--   同上 GROUP BY inviter_id 之后数"成绩严格大于我"的组数                    （我的名次）
--
-- 既有索引里只有 idx_invite_redemption_inviter (tenant_id, inviter_id, id) 沾得上边：
-- 它能按 (本校, 某邀请人) 定位，但 created_at 不在索引里，窗口过滤必须逐行回表；
-- 而"全校分组"那两条根本没有 inviter_id 等值，等于整表回表一遍再丢弃。
-- 补一条 (tenant_id, inviter_id, created_at)：先按租户收敛，再按邀请人分组（索引序天然
-- 满足 GROUP BY，不 filesort），组内用 created_at 收敛窗口——三列全在索引上，不回表。
--
-- 不顺手删 idx_invite_redemption_inviter：它与新索引同前缀、理论上被覆盖，但删一条现役索引
-- 要拿真实库的执行计划来判，不是一张排行榜卡的份内事。本轮只加不减。
-- =====================================================================================

ALTER TABLE invite_redemption
    ADD INDEX idx_invite_redemption_rank (tenant_id, inviter_id, created_at);
