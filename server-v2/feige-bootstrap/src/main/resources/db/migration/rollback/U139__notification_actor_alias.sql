-- U139：回滚 V139 通知昵称列（昵称仅是展示快照，删列后渲染回落「同学+前8位」历史口径，无数据损失）。
ALTER TABLE notification DROP COLUMN actor_alias;
