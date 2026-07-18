-- V6: 课程评价专属特性 + 基础设施补充
-- 1. RatingLike表增加 is_dislike 字段（课程评价点踩功能）
-- 2. 补充 bbs_popupnoremind 表索引（进群弹窗查询优化）

-- 课程评价: 点赞记录表增加 is_dislike 字段
-- is_dislike=0 表示点赞, is_dislike=1 表示点踩
ALTER TABLE bbs_ratinglike ADD COLUMN is_dislike TINYINT DEFAULT 0 COMMENT '0=点赞 1=点踩';

-- 进群弹窗: 为 popupnoremind 查询添加联合索引
CREATE INDEX idx_popupnoremind_user_type_school ON bbs_popupnoremind(user_id, popup_type, school_id);
