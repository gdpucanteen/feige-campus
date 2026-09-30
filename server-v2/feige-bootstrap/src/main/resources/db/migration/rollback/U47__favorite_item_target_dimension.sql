-- U47 回滚 V47：去掉条目目标维度，恢复 (folder_id, content_id) 主键。
-- 有损说明：非 CONTENT 条目（评论收藏）无法在旧模型下表达，回滚前先清理；
-- 评论收藏的反应事实行不受影响（content_reaction 不动），仅条目清单不再含评论。
DELETE FROM favorite_item WHERE target_type <> 'CONTENT';

ALTER TABLE favorite_item
    DROP PRIMARY KEY,
    ADD PRIMARY KEY (folder_id, content_id);

ALTER TABLE favorite_item
    DROP COLUMN target_type;
