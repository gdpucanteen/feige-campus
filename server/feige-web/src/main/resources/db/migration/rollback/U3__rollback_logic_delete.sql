-- U3: 回滚 V3__add_logic_delete_and_comment_school_id.sql
-- 回滚: 移除各表的 deleted 列和 school_id 列
-- 注意: 移除 deleted 列前需确认无业务依赖

ALTER TABLE bbs_content DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_comment DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_comment DROP COLUMN IF EXISTS school_id;
ALTER TABLE bbs_plate DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_inform DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_errand_order DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_task_order DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_task_order_applicant DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_secondhand DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_secondhand_chat DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_party DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_party_join DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_party_kind DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_lottery_activity DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_lottery_prize DROP COLUMN IF EXISTS deleted;
ALTER TABLE bbs_lottery_participant DROP COLUMN IF EXISTS deleted;
