-- Rollback V72：移除自定义角色、角色权限集与账号指派表。
-- 写侧自 V72 起依赖这三张表（角色 CRUD、权限解析、指派），回滚后管理端拦截器
-- 的自定义角色分支会查不到表，须先回退对应版本的应用。
DROP TABLE IF EXISTS `admin_account_role`;
DROP TABLE IF EXISTS `admin_role_permission`;
DROP TABLE IF EXISTS `admin_role`;
