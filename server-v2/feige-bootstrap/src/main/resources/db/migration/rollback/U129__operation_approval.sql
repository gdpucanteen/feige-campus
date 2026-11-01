-- U129 回滚：删除管理端审批中心两张表（V129）。
-- 先删决策事实再删审批单：审批单一旦回滚，决策行失去寻址主键。
DROP TABLE IF EXISTS `operation_approval_decision`;
DROP TABLE IF EXISTS `operation_approval`;
