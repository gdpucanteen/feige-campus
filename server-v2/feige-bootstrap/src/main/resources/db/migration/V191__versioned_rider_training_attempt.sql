-- 骑手培训考试改为服务端按版本化逐题答案判分。
-- 旧 training_passed_at 记录继续作为有效通过事实，历史题目版本与分数保持未知。
ALTER TABLE errand_rider_profile
    ADD COLUMN training_exam_version VARCHAR(64) NULL COMMENT '最近一次作答版本；通过后固化为首次通过版本' AFTER training_passed_at,
    ADD COLUMN training_exam_score SMALLINT NULL COMMENT '最近一次服务端核算分数；通过后固化为首次通过分数' AFTER training_exam_version,
    ADD COLUMN training_exam_answers_json JSON NULL COMMENT '最近一次作答快照；通过后固化为首次通过答案' AFTER training_exam_score,
    ADD COLUMN training_exam_attempted_at DATETIME(6) NULL COMMENT '最近一次作答时刻；通过后固定于首次通过时刻（UTC）' AFTER training_exam_answers_json;
