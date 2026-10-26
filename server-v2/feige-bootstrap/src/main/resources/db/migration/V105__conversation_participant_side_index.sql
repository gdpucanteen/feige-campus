-- V105: 会话列表双侧参与索引（IM 打磨 2026-10-24 P2-9）。
--
-- 背景：conversation 的会话列表谓词是 (tenant_id = ? AND (participant_a = ? OR participant_b = ?))
-- ORDER BY id DESC。uk_conversation_pair 只有 participant_a 前缀——participant_b 侧的用户
-- 每次拉会话列表都是全表扫 + filesort。加两条 (参与列, tenant_id, id) 复合索引后，
-- 仓储以 UNION 双分支各走各的索引有序扫（JooqConversationRepository.pageOf 同批改写），
-- 语义（三视角过滤/游标/排序）与单查询版逐字一致。
ALTER TABLE conversation
    ADD KEY idx_conversation_side_a (participant_a, tenant_id, id),
    ADD KEY idx_conversation_side_b (participant_b, tenant_id, id);
