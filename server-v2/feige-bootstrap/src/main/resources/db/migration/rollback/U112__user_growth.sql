-- U112: 回滚 V112 用户成长体系
--
-- 回滚意味着积分/信用/签到能力整体下线：四张表连同已写入的流水与签到记录一并丢弃。
-- 代码与表同时回退，不存在"只回退一半"的合法状态；schema_catalog 登记同步删除。

DELETE FROM schema_catalog WHERE table_name IN
    ('user_points', 'user_points_log', 'user_credit', 'sign_in_record');

DROP TABLE IF EXISTS `sign_in_record`;
DROP TABLE IF EXISTS `user_credit`;
DROP TABLE IF EXISTS `user_points_log`;
DROP TABLE IF EXISTS `user_points`;
