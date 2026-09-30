-- U42__comment_root_index.sql (rollback of V42)
-- 纯索引回滚，无损：root_id 列与其上的数据不受影响，
-- 仅失去楼中楼读路径（repliesOf / reply_count 子查询）的索引加速，查询退回扫描。

ALTER TABLE content_comment
    DROP KEY idx_comment_root;
