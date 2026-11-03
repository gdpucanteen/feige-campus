-- Rollback for V143__media_reference_lookup_indexes.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 五条都是纯读侧索引，回滚不触碰任何数据行；DROP INDEX 同样走 INPLACE。
ALTER TABLE direct_message
    DROP INDEX idx_message_media;

ALTER TABLE errand_rider_document
    DROP INDEX idx_rider_document_media;

ALTER TABLE errand_evidence
    DROP INDEX idx_errand_evidence_media_ref;

ALTER TABLE errand_handoff
    DROP INDEX idx_handoff_evidence_media;

ALTER TABLE course_material
    DROP INDEX idx_material_media;
