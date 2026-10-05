-- Rollback V59：恢复 wechat_binding.phone 列（V56 原形状）。
-- 历史明文号码不可恢复（列删即失）：回滚后该列对既有行为 NULL，新绑定继续不写
-- （应用层已不携带 phone 参数）——如需回滚到"绑定表存明文"的 V56 形态，须连应用层一起回退。
ALTER TABLE wechat_binding ADD COLUMN phone VARCHAR(32) NULL
    COMMENT '微信手机号授权接口解出的手机号（E.164 去符号）；V59 起停止写入，账号聚合为唯一事实源';
