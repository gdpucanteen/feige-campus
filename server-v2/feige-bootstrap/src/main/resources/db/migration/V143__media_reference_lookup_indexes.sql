-- =====================================================================================
-- V143 媒体引用面的 media_id 前导索引（PMX-P1-13 删帖级联的读侧代价收口）
--
-- 删帖时 JooqMediaObjectRepository.hasLiveReferences 用一条九面 OR 的 EXISTS 问
-- "这张图还有别人在用吗"：媒体是内容寻址的，同一张图可被多面复用，任何一面还在引用
-- 就不能退休。命中面会因 LIMIT 1 短路，但"无人引用"这一支必须把九面全判完——
-- 判错的代价是误删在用图，所以宁可判全。
--
-- 九面里此前只有 content_media / comment_media 的谓词列上有可用索引，其余五面只能全表扫：
-- 用户删一次帖 = 最多五次全表扫，而 direct_message / errand_* / course_material 都是
-- 随业务量增长的表，不是配置表。
--
-- 索引形状一律 (media_id) 单列，不跟仓里"tenant_id 前导"的惯例走：hasLiveReferences 的
-- 谓词就是 media_id 等值、不带租户条件——媒体 ID 是 UUIDv7（全局唯一），租户判定在调用方
-- （先确认这条内容归属本校，再问引用面）。把 tenant_id 放进前导列，这条 EXISTS 反而用不上索引。
--
-- errand_evidence 已有的 uk_errand_evidence_media (order_id, media_id) 帮不上忙：
-- 最左前缀是 order_id，对 media_id 等值没有任何定位能力，因此另建一条普通索引，
-- 不动既有唯一键（唯一键承担的"同一订单同一图不重复落库"是另一件事）。
--
-- 两面本轮明确不补，理由不一样：
--   * platform_contact_config：GLOBAL 单行表（主键是哨兵 UNHEX(00..01)），"全表扫"只有一行。
--   * secondhand_listing.media_ids 是 CSV，谓词用 FIND_IN_SET 按元素匹配（V18:41 就写明
--     不为此建关联表）：B-tree 索引对 FIND_IN_SET 不起作用，补索引是假动作。真要消掉这次
--     扫描得加关联表，那是独立的迁移与契约变更，不在本卡预算内——登记在台账 §104。
--
-- ADD INDEX 在 MySQL 8.4 走 INPLACE、允许并发 DML；staging 为单副本，本轮不加 ALGORITHM 子句，
-- 与既有索引类迁移（V140）保持同一种写法。
-- =====================================================================================

ALTER TABLE direct_message
    ADD INDEX idx_message_media (media_id);

ALTER TABLE errand_rider_document
    ADD INDEX idx_rider_document_media (media_id);

ALTER TABLE errand_evidence
    ADD INDEX idx_errand_evidence_media_ref (media_id);

ALTER TABLE errand_handoff
    ADD INDEX idx_handoff_evidence_media (evidence_media_id);

ALTER TABLE course_material
    ADD INDEX idx_material_media (media_id);
