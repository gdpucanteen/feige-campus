-- Rollback for V18__commerce_listing_and_rider_self_service.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：先删依赖行（材料表整表），再按逆序删列。
-- 删列后商品发布/浏览与骑手自助档案立即失去载体——成色、类目、图片、联系策略、
-- 浏览数、服务区域、出行方式、在线开关、条款版本都没有落点，对应路由必须退回 503。

DROP TABLE IF EXISTS `errand_rider_document`;

ALTER TABLE errand_rider_profile
    DROP COLUMN self_updated_at,
    DROP COLUMN terms_version,
    DROP COLUMN online,
    DROP COLUMN vehicle_type,
    DROP COLUMN service_areas;

ALTER TABLE secondhand_listing
    DROP KEY idx_listing_seller_page;

ALTER TABLE secondhand_listing
    DROP COLUMN view_count,
    DROP COLUMN contact_policy,
    DROP COLUMN media_ids,
    DROP COLUMN category,
    DROP COLUMN condition_level,
    MODIFY COLUMN state VARCHAR(24) NOT NULL COMMENT 'DRAFT/LISTED/RESERVED/SOLD/REMOVED';

DELETE FROM schema_catalog WHERE table_name = 'errand_rider_document'
   AND created_by_migration = 'V18__commerce_listing_and_rider_self_service.sql';
