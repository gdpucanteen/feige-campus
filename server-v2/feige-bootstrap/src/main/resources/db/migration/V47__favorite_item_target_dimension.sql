-- 论坛审查 2026-10-01 P1-N4③：收藏评论"写得进读不出"。
-- favorite_item 只登记 CONTENT（registerFavoriteItem 显式跳过非 CONTENT），评论收藏写成功后
-- 条目列表永远看不到。条目表补目标维度，评论收藏以同一条目模型成为一等公民；
-- 主键随维度扩展，存量行默认 CONTENT 语义不变。
ALTER TABLE favorite_item
    ADD COLUMN target_type VARCHAR(16) NOT NULL DEFAULT 'CONTENT' COMMENT '收藏目标类型：条目维度（评论收藏同样是夹成员）' AFTER content_id;

ALTER TABLE favorite_item
    DROP PRIMARY KEY,
    ADD PRIMARY KEY (folder_id, target_type, content_id);
