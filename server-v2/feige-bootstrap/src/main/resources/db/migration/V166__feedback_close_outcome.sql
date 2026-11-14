-- =====================================================================================
-- V166 feedback_ticket 结单结论：
--
-- 起因：契约 FeedbackReplyRequest.state 声明了 RESOLVED / REJECTED 两个结单动作，但
-- FeedbackTicket 只有 CLOSED 一个状态，closeFeedback 对两者走同一分支——管理员选"驳回"
-- 与选"已解决"，落库后完全同一行，用户侧也只能看到"已关闭"，无法知道是被解决还是被驳回。
--
-- 口径：state 仍是状态机（OPEN → HANDLING → CLOSED），outcome 是结单结论：
--   * RESOLVED：问题已解决 / 建议已采纳；
--   * REJECTED：不予处理 / 申诉驳回。
--   只有 CLOSED 行有值；OPEN / HANDLING 行为 NULL（结单前没有结论）。
--   历史 CLOSED 行保持 NULL（V166 之前没有这个事实，不臆造"已解决"）。
-- =====================================================================================

ALTER TABLE feedback_ticket
    ADD COLUMN outcome VARCHAR(16) NULL
        COMMENT '结单结论：RESOLVED / REJECTED；仅 CLOSED 行有值' AFTER state;
