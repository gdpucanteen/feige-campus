-- V56: 收货地址簿（二手交易快递/闪送配送用）
-- 校园场景简化地址模型：姓名+电话+宿舍楼/房间号，无需省市区三级。
CREATE TABLE IF NOT EXISTS `bbs_user_address` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '所属用户ID',
    `contact_name` VARCHAR(30) NOT NULL COMMENT '收件人姓名',
    `contact_phone` VARCHAR(20) NOT NULL COMMENT '联系电话',
    `address` VARCHAR(200) NOT NULL COMMENT '地址（宿舍楼/房间号）',
    `is_default` TINYINT NOT NULL DEFAULT 0 COMMENT '默认地址(1=默认)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除(0正常/1删除)',
    PRIMARY KEY (`id`),
    KEY `idx_user_address_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户收货地址表';
