-- U193：回退邀约逐轮历史。执行会删除 V193 新增及回填的审计事实；仅用于恢复到迁移前结构。
DELETE FROM schema_catalog WHERE table_name = 'errand_rider_invite_event';
DROP TABLE IF EXISTS `errand_rider_invite_event`;
