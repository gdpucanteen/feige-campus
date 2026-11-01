-- V139 通知匿名操作者昵称（匿名功能执行文档 D9）：notification 加 actor_alias 列。
-- 匿名评论/回复触发的通知，标题由「同学 xxxxxxxx」改为 persona 昵称（「秋天的木 评论了你…」），
-- 与评论区展示口径一致（关闭 G4 的通知侧缺口）。
-- 昵称是写入时刻的事实快照（随行落库，不回查评论行）：persona 同帖同人恒定，快照与实时一致；
-- NULL = 非匿名动作或 V139 前的历史行，渲染回落历史口径，不做回填。
-- 幂等键 (recipient_id, dedupe_key) 不含昵称：同一事实不会因昵称产生第二条通知。
ALTER TABLE notification
  ADD COLUMN actor_alias VARCHAR(48) NULL COMMENT '匿名操作者展示昵称（评论匿名链写入，D9）；NULL=非匿名或历史行，渲染回落「同学+前8位」';
