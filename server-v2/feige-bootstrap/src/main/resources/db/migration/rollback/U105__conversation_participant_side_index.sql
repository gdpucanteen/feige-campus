-- Rollback V105：移除会话列表双侧参与索引。
-- 纯性能索引，无列/语义变更：回滚只损失 participant_b 侧的索引路径（查询仍正确，退回全表扫），
-- 不需要回退应用版本。
ALTER TABLE conversation
    DROP KEY idx_conversation_side_a,
    DROP KEY idx_conversation_side_b;
