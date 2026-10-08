-- =====================================================================================
-- V46 私信通知逐消息化（论坛 P1-3，PM 拍板口径：逐消息通知，对齐 Reddit/Discourse）
--
-- 起因：DM 通知的幂等键 dedupe_key = recipient:actor:DIRECT_MESSAGE:conversationId——
-- 同一会话第二条起的所有消息全部命中同一键被静默吞掉，通知中心未读数不涨（论坛 P1-3）。
-- 拍板（2026-09-30）：采用逐消息通知（每条消息一条通知事实，导航仍指向会话）。
--
-- 实现：dedupe 键追加消息维度（":<messageId>"），targetId 保持 conversationId 供跳转。
-- 键长从 ~126 涨到 ~163 字符，超出 V1 的 VARCHAR(160)——本迁移放宽到 191
-- （照 V13 对 direct_message.client_message_id 的同款先例：utf8mb4 等值键安全宽度）。
--
-- 无损性：键是派生值不是业务事实，放宽列宽不改任何已存行；新键只影响 V46 之后
-- 落库的 DM 通知。历史会话级通知行保留原样（用户可见已读态不受影响）。
-- =====================================================================================

ALTER TABLE notification
    MODIFY COLUMN dedupe_key VARCHAR(191) NOT NULL COMMENT 'recipient+actor+action+target(+消息维度) 幂等键，不同操作者不得被合并';
