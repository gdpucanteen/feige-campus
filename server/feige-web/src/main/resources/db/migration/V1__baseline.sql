-- ============================================
-- Flyway V1 Baseline Migration — 核心建表 DDL
-- ============================================
-- P3-5修复: 原先 V1 仅有 SELECT 1 占位，新环境无法创建表
-- 现补充全部核心表的 CREATE TABLE IF NOT EXISTS DDL
-- 对于已有数据库: baseline-on-migrate=true 会跳过 V1（baseline-version=0）
-- 对于新数据库: V1 创建全部核心表，V2+ 增量变更
-- 所有语句均使用 IF NOT EXISTS 确保幂等
-- 表名和列名严格对齐 Java 实体 @TableName / @TableField 注解
-- 注意: 不同实体可能使用 camelCase 或 snake_case 列名，以 @TableField 注解为准
-- ============================================

-- ===== 用户域 =====
-- 对齐 User.java: @TableName("bbs_user")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_user` (
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID(UUID去横线)',
    `phone` VARCHAR(255) DEFAULT NULL COMMENT '手机号(RSA加密密文)',
    `phoneHash` VARCHAR(128) DEFAULT NULL COMMENT '手机号HMAC-SHA256哈希(用于查询)',
    `password` VARCHAR(255) DEFAULT NULL COMMENT '密码(BCrypt)',
    `inviter` VARCHAR(32) DEFAULT NULL COMMENT '邀请人ID',
    `stuNum` VARCHAR(50) DEFAULT NULL COMMENT '学号',
    `sex` INT DEFAULT 0 COMMENT '性别: 0=未知 1=男 2=女',
    `city` VARCHAR(100) DEFAULT NULL COMMENT '城市',
    `email` VARCHAR(100) DEFAULT NULL COMMENT '邮箱',
    `idCardUrl` VARCHAR(512) DEFAULT NULL COMMENT '身份证图片URL',
    `nickName` VARCHAR(50) DEFAULT NULL COMMENT '昵称',
    `headimgUrl` VARCHAR(512) DEFAULT NULL COMMENT '头像URL',
    `plateNum` INT DEFAULT 0 COMMENT '发帖数',
    `scores` INT DEFAULT 0 COMMENT '积分',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `openId` VARCHAR(64) DEFAULT NULL COMMENT '微信openId',
    `unionId` VARCHAR(64) DEFAULT NULL COMMENT '微信unionId',
    `userType` INT DEFAULT 0 COMMENT '用户类型: 0=普通 9=管理员',
    `userState` INT DEFAULT 0 COMMENT '用户状态: 0=正常 1=禁言 2=封禁',
    `lastIp` VARCHAR(45) DEFAULT NULL COMMENT '最后登录IP',
    `lastLoginTime` DATETIME DEFAULT NULL COMMENT '最后登录时间',
    `introduction` VARCHAR(500) DEFAULT NULL COMMENT '个人简介',
    `homepageView` INT DEFAULT 0 COMMENT '主页浏览量',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`userId`),
    KEY `idx_openId` (`openId`),
    KEY `idx_phoneHash` (`phoneHash`),
    KEY `idx_schoolId` (`schoolId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- 对齐 School.java: @TableName("bbs_school")
CREATE TABLE IF NOT EXISTS `bbs_school` (
    `schoolId` INT NOT NULL AUTO_INCREMENT COMMENT '学校ID',
    `schoolName` VARCHAR(100) NOT NULL COMMENT '学校名称',
    `appId` VARCHAR(64) DEFAULT NULL COMMENT '微信AppID',
    `appSecret` VARCHAR(128) DEFAULT NULL COMMENT '微信AppSecret',
    `state` INT DEFAULT 0 COMMENT '状态: 0=正常 1=禁用',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`schoolId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学校表';

-- 对齐 LoginRecord.java: @TableName("bbs_loginrecord")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_loginrecord` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `login_type` INT DEFAULT NULL COMMENT '登录类型: 1=微信 2=手机号 3=管理员',
    `login_ip` VARCHAR(45) DEFAULT NULL COMMENT '登录IP',
    `device_info` VARCHAR(200) DEFAULT NULL COMMENT '登录设备信息',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录记录表';

-- 对齐 Sign.java: @TableName("bbs_sign")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_sign` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `sign_time` DATETIME NOT NULL COMMENT '签到时间',
    `consecutive_days` INT DEFAULT 1 COMMENT '连续签到天数',
    `reward_score` INT DEFAULT 0 COMMENT '奖励积分',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_id_sign_time` (`user_id`, `sign_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='签到表';

-- 对齐 Vip.java: @TableName("bbs_vip")，列名 camelCase
CREATE TABLE IF NOT EXISTS `bbs_vip` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `vipLevel` INT DEFAULT 0 COMMENT 'VIP等级',
    `expireTime` DATETIME DEFAULT NULL COMMENT '到期时间',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='VIP表';

-- 对齐 Focus.java: @TableName("bbs_focus")，列名: uid/tid/create_time/update_time (snake_case)
CREATE TABLE IF NOT EXISTS `bbs_focus` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `uid` VARCHAR(32) NOT NULL COMMENT '关注者ID',
    `tid` VARCHAR(32) NOT NULL COMMENT '被关注者ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_uid` (`uid`),
    KEY `idx_tid` (`tid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='关注表';

-- ===== 内容域 =====
-- 对齐 Content.java: @TableName("bbs_content")，列名 camelCase（原始表结构）
-- 包含 BUG-P2-21 新增的 mediaUrls/mediaType 字段
CREATE TABLE IF NOT EXISTS `bbs_content` (
    `contentId` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `userId` VARCHAR(32) NOT NULL COMMENT '发布者ID',
    `plateId` VARCHAR(32) DEFAULT NULL COMMENT '板块ID',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `title` VARCHAR(200) DEFAULT NULL COMMENT '标题',
    `contentText` TEXT COMMENT '内容',
    `contentUrl` VARCHAR(512) DEFAULT NULL COMMENT '内容图片URL',
    `mediaUrls` TEXT COMMENT '结构化媒体URL(JSON数组)',
    `mediaType` INT DEFAULT 0 COMMENT '媒体类型: 0=无 1=图片 2=视频',
    `place` VARCHAR(200) DEFAULT NULL COMMENT '位置',
    `readNum` INT DEFAULT 0 COMMENT '阅读量(显示)',
    `realReadNum` INT DEFAULT 0 COMMENT '真实阅读量',
    `upNum` INT DEFAULT 0 COMMENT '点赞数',
    `downNum` INT DEFAULT 0 COMMENT '踩数',
    `commentNum` INT DEFAULT 0 COMMENT '评论数',
    `forwardNum` INT DEFAULT 0 COMMENT '转发数',
    `informNum` INT DEFAULT 0 COMMENT '举报数',
    `isSpecial` INT DEFAULT 0 COMMENT '是否置顶/精华',
    `visibleRange` INT DEFAULT 0 COMMENT '可见范围',
    `contentState` INT DEFAULT 0 COMMENT '状态: 0=正常 1=折叠 2=下架 3=待审',
    `contentType` INT DEFAULT 0 COMMENT '内容类型',
    `noComment` INT DEFAULT 0 COMMENT '禁止评论',
    `alumniOnly` INT DEFAULT 0 COMMENT '仅校友可见',
    `haveReward` INT DEFAULT 0 COMMENT '有悬赏',
    `voteId` VARCHAR(32) DEFAULT NULL COMMENT '投票ID',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`contentId`),
    KEY `idx_userId` (`userId`),
    KEY `idx_plateId` (`plateId`),
    KEY `idx_schoolId` (`schoolId`),
    KEY `idx_createTime` (`createTime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='帖子表';

-- 对齐 Comment.java: @TableName("bbs_comment")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_comment` (
    `commentId` VARCHAR(32) NOT NULL COMMENT '评论ID',
    `userId` VARCHAR(32) NOT NULL COMMENT '评论者ID',
    `contentId` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `replyCommentId` VARCHAR(32) DEFAULT NULL COMMENT '回复的评论ID',
    `isReply` INT DEFAULT 0 COMMENT '是否回复: 0=否 1=是',
    `replyNickName` VARCHAR(50) DEFAULT NULL COMMENT '被回复昵称',
    `replyUserId` VARCHAR(32) DEFAULT NULL COMMENT '被回复用户ID',
    `isMain` INT DEFAULT 1 COMMENT '是否主评论: 1=是 0=否',
    `commentText` TEXT COMMENT '评论内容',
    `commentUrl` VARCHAR(512) DEFAULT NULL COMMENT '评论图片URL',
    `childrenNum` INT DEFAULT 0 COMMENT '子评论数',
    `upNum` INT DEFAULT 0 COMMENT '点赞数',
    `downNum` INT DEFAULT 0 COMMENT '踩数',
    `informNum` INT DEFAULT 0 COMMENT '举报数',
    `commentState` INT DEFAULT 0 COMMENT '评论状态',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`commentId`),
    KEY `idx_contentId` (`contentId`),
    KEY `idx_userId` (`userId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评论表';

-- 对齐 Plate.java: @TableName("bbs_plate")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_plate` (
    `plateId` VARCHAR(32) NOT NULL COMMENT '板块ID',
    `cateId` INT DEFAULT 0 COMMENT '分类ID',
    `userId` VARCHAR(32) DEFAULT NULL COMMENT '创建者ID',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `name` VARCHAR(100) DEFAULT NULL COMMENT '板块名称',
    `introduction` VARCHAR(500) DEFAULT NULL COMMENT '板块简介',
    `portraitUrl` VARCHAR(512) DEFAULT NULL COMMENT '头像URL',
    `backImgUrl` VARCHAR(512) DEFAULT NULL COMMENT '背景图URL',
    `contentNum` INT DEFAULT 0 COMMENT '帖子数',
    `userNum` INT DEFAULT 0 COMMENT '用户数',
    `upNum` INT DEFAULT 0 COMMENT '点赞数',
    `downNum` INT DEFAULT 0 COMMENT '踩数',
    `plateState` INT DEFAULT 0 COMMENT '板块状态',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`plateId`),
    KEY `idx_schoolId` (`schoolId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='板块表';

-- 对齐 BbsConfig.java: @TableName("bbs_bbsconfig")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_bbsconfig` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `school_id` BIGINT DEFAULT 0 COMMENT '学校ID(0=全站通用)',
    `config_key` VARCHAR(100) NOT NULL COMMENT '配置键',
    `config_value` TEXT COMMENT '配置值(JSON格式)',
    `description` VARCHAR(500) DEFAULT NULL COMMENT '配置描述',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_school_id_config_key` (`school_id`, `config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统配置表';

-- 对齐 Admire.java: @TableName("bbs_admire")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_admire` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `targetId` VARCHAR(32) NOT NULL COMMENT '目标ID(帖子ID或评论ID)',
    `isLike` INT DEFAULT 1 COMMENT '1=点赞 0=取消赞 2=点踩 3=取消踩',
    `isContent` INT DEFAULT 1 COMMENT '1=帖子 0=评论',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`),
    KEY `idx_targetId` (`targetId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='点赞表';

-- 对齐 BlockRecord.java: @TableName("bbs_block_record")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_block_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '拉黑发起者ID',
    `target_id` VARCHAR(32) NOT NULL COMMENT '被拉黑用户ID',
    `target_state` INT DEFAULT 0 COMMENT '拉黑状态',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_target_id` (`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='拉黑记录表';

-- ===== 社交域 =====
-- 对齐 Chat.java: @TableName("bbs_chat")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_chat` (
    `id` VARCHAR(32) NOT NULL COMMENT '消息ID',
    `senderId` VARCHAR(32) NOT NULL COMMENT '发送者ID',
    `receiverId` VARCHAR(32) NOT NULL COMMENT '接收者ID',
    `userId` VARCHAR(32) DEFAULT NULL COMMENT '用户ID(会话一方)',
    `chaterId` VARCHAR(32) DEFAULT NULL COMMENT '聊天对方ID',
    `messageType` INT DEFAULT 1 COMMENT '消息类型: 1=普通 2=系统',
    `messageContent` TEXT COMMENT '消息内容',
    `state` INT DEFAULT 1 COMMENT '状态: 1=未读 2=已读',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_senderId` (`senderId`),
    KEY `idx_receiverId` (`receiverId`),
    KEY `idx_userId` (`userId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='私信表';

-- ===== 跑腿域 =====
-- 对齐 ErrandOrder.java: @TableName("bbs_errand_order")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_errand_order` (
    `id` VARCHAR(32) NOT NULL COMMENT '订单ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `school_area_name` VARCHAR(100) DEFAULT NULL COMMENT '校区名称',
    `real_read_num` INT DEFAULT 0 COMMENT '真实阅读量',
    `read_num` INT DEFAULT 0 COMMENT '显示阅读量',
    `impression` INT DEFAULT 0 COMMENT '曝光量',
    `publisher_id` VARCHAR(32) NOT NULL COMMENT '发布者ID',
    `order_pay_number` VARCHAR(64) DEFAULT NULL COMMENT '支付订单号',
    `order_kind` VARCHAR(50) DEFAULT NULL COMMENT '订单类型',
    `order_state` INT DEFAULT 0 COMMENT '订单状态: 0=待接单 1=已接单 2=进行中 3=已完成 4=已取消 5=超时取消',
    `is_public` INT DEFAULT 1 COMMENT '是否公开',
    `order_title` VARCHAR(200) NOT NULL COMMENT '订单标题',
    `order_content` TEXT COMMENT '订单内容',
    `order_start_place` VARCHAR(200) DEFAULT NULL COMMENT '取件地点',
    `order_end_place` VARCHAR(200) DEFAULT NULL COMMENT '送达地点',
    `order_code` VARCHAR(64) DEFAULT NULL COMMENT '订单编码',
    `order_contact` VARCHAR(50) DEFAULT NULL COMMENT '联系人',
    `order_img` VARCHAR(512) DEFAULT NULL COMMENT '订单图片',
    `order_remark` VARCHAR(500) DEFAULT NULL COMMENT '订单备注',
    `order_cost` DECIMAL(10,2) DEFAULT 0.00 COMMENT '订单费用',
    `rider_income` DECIMAL(10,2) DEFAULT 0.00 COMMENT '骑手收入',
    `commission_amount` DECIMAL(10,2) DEFAULT 0.00 COMMENT '佣金',
    `applicant_id` VARCHAR(32) DEFAULT NULL COMMENT '骑手ID(接单者)',
    `applicant_img` VARCHAR(512) DEFAULT NULL COMMENT '骑手头像',
    `applicant_qualification` VARCHAR(512) DEFAULT NULL COMMENT '骑手资质',
    `order_deadline` DATETIME DEFAULT NULL COMMENT '订单截止时间',
    `appeal_reason` VARCHAR(500) DEFAULT NULL COMMENT '申诉理由',
    `appeal_time` DATETIME DEFAULT NULL COMMENT '申诉时间',
    `start_time` DATETIME DEFAULT NULL COMMENT '开始时间',
    `confirm_time` DATETIME DEFAULT NULL COMMENT '确认时间',
    `finish_time` DATETIME DEFAULT NULL COMMENT '完成时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`),
    KEY `idx_publisher_id` (`publisher_id`),
    KEY `idx_applicant_id` (`applicant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='跑腿订单表';

-- 对齐 ErrandRider.java: @TableName("bbs_errand_rider")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_errand_rider` (
    `id` VARCHAR(32) NOT NULL COMMENT '骑手ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `real_name` VARCHAR(50) DEFAULT NULL COMMENT '真实姓名',
    `id_card` VARCHAR(50) DEFAULT NULL COMMENT '身份证号',
    `student_id` VARCHAR(50) DEFAULT NULL COMMENT '学号',
    `qualification_img` VARCHAR(512) DEFAULT NULL COMMENT '资质图片',
    `audit_state` INT DEFAULT 0 COMMENT '审核状态: 0=待审核 1=已通过 2=已拒绝',
    `balance` DECIMAL(10,2) DEFAULT 0.00 COMMENT '可用余额',
    `total_income` DECIMAL(10,2) DEFAULT 0.00 COMMENT '累计收入',
    `total_orders` INT DEFAULT 0 COMMENT '累计完成订单数',
    `rating` DOUBLE DEFAULT 5.0 COMMENT '骑手评分',
    `is_banned` INT DEFAULT 0 COMMENT '封禁状态: 0=正常 1=已封禁',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='跑腿骑手表';

-- ===== 支付域 =====
-- 对齐 PayRecord.java: @TableName("bbs_pay_record")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_pay_record` (
    `id` BIGINT NOT NULL COMMENT '支付ID(ASSIGN_ID)',
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `orderNum` VARCHAR(64) DEFAULT NULL COMMENT '订单号',
    `amount` DECIMAL(10,2) DEFAULT 0.00 COMMENT '金额',
    `payType` VARCHAR(20) DEFAULT NULL COMMENT '支付方式',
    `payState` INT DEFAULT 0 COMMENT '支付状态: 0=待支付 1=已支付 2=已退款',
    `payKind` VARCHAR(50) DEFAULT NULL COMMENT '支付种类',
    `orderType` VARCHAR(50) DEFAULT NULL COMMENT '订单类型: ORDER/SIGNUP/VIP/RECHARGE/SEVEN_DAY',
    `relatedId` VARCHAR(32) DEFAULT NULL COMMENT '关联ID',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `transactionId` VARCHAR(64) DEFAULT NULL COMMENT '微信交易号',
    `refundAmount` DECIMAL(10,2) DEFAULT 0.00 COMMENT '退款金额',
    `refundNum` VARCHAR(64) DEFAULT NULL COMMENT '退款单号',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`),
    KEY `idx_orderNum` (`orderNum`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='支付记录表';

-- ===== 二手交易域 =====
-- 对齐 Secondhand.java: @TableName("bbs_second_hand_order")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_second_hand_order` (
    `id` VARCHAR(32) NOT NULL COMMENT '商品ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `school_area_name` VARCHAR(100) DEFAULT NULL COMMENT '校区名称',
    `real_read_num` INT DEFAULT 0 COMMENT '真实浏览量',
    `read_num` INT DEFAULT 0 COMMENT '显示浏览量',
    `publisher_id` VARCHAR(32) NOT NULL COMMENT '卖家ID',
    `order_pay_number` VARCHAR(64) DEFAULT NULL COMMENT '支付订单号',
    `order_kind` VARCHAR(50) DEFAULT NULL COMMENT '商品类型',
    `order_state` INT DEFAULT 0 COMMENT '状态: 0=在售 1=已预订 2=已售出 3=已下架',
    `state_before_refund` INT DEFAULT NULL COMMENT '退款前状态',
    `order_title` VARCHAR(200) NOT NULL COMMENT '商品标题',
    `order_content` TEXT COMMENT '商品描述',
    `order_start_place` VARCHAR(200) DEFAULT NULL COMMENT '交易地点',
    `order_end_place` VARCHAR(200) DEFAULT NULL COMMENT '送达地点',
    `order_code` VARCHAR(64) DEFAULT NULL COMMENT '商品编码',
    `order_contact` VARCHAR(50) DEFAULT NULL COMMENT '联系人',
    `order_img` VARCHAR(512) DEFAULT NULL COMMENT '商品图片',
    `order_remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `order_cost` DECIMAL(10,2) DEFAULT 0.00 COMMENT '价格',
    `applicant_id` VARCHAR(32) DEFAULT NULL COMMENT '买家ID',
    `applicant_qualification` VARCHAR(512) DEFAULT NULL COMMENT '买家资质',
    `order_deadline` DATETIME DEFAULT NULL COMMENT '截止时间',
    `appeal_reason` VARCHAR(500) DEFAULT NULL COMMENT '申诉理由',
    `appeal_time` DATETIME DEFAULT NULL COMMENT '申诉时间',
    `start_time` DATETIME DEFAULT NULL COMMENT '开始时间',
    `confirm_time` DATETIME DEFAULT NULL COMMENT '确认时间',
    `finish_time` DATETIME DEFAULT NULL COMMENT '完成时间',
    `escrow_state` INT DEFAULT 0 COMMENT '担保状态: 0=待确认 1=已确认 2=已退款',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`),
    KEY `idx_publisher_id` (`publisher_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手商品表';

-- ===== 组局/社交活动域 =====
-- 对齐 Party.java: @TableName("bbs_party")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_party` (
    `id` INT NOT NULL AUTO_INCREMENT COMMENT '活动ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '发起人ID',
    `title` VARCHAR(200) NOT NULL COMMENT '活动标题',
    `kind_id` INT DEFAULT 0 COMMENT '活动类型ID',
    `detail` TEXT COMMENT '活动详情',
    `time` DATETIME DEFAULT NULL COMMENT '活动时间',
    `is_official` INT DEFAULT 0 COMMENT '是否官方',
    `num` INT DEFAULT 0 COMMENT '人数上限(0=不限)',
    `num_join` INT DEFAULT 0 COMMENT '已参与人数',
    `man_num` INT DEFAULT 0 COMMENT '男性人数',
    `woman_num` INT DEFAULT 0 COMMENT '女性人数',
    `address` VARCHAR(200) DEFAULT NULL COMMENT '地点',
    `lat` VARCHAR(20) DEFAULT NULL COMMENT '纬度',
    `lng` VARCHAR(20) DEFAULT NULL COMMENT '经度',
    `sex_id` INT DEFAULT 0 COMMENT '性别限制: 0=不限 1=男 2=女',
    `sex_type` VARCHAR(20) DEFAULT NULL COMMENT '性别限制类型',
    `price` DECIMAL(10,2) DEFAULT 0.00 COMMENT '费用',
    `pay_type` VARCHAR(20) DEFAULT NULL COMMENT '支付类型',
    `status` INT DEFAULT 0 COMMENT '状态: 0=待开始 1=进行中 2=已结束 3=已取消',
    `images` TEXT COMMENT '图片(JSON数组)',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组局表';

-- 对齐 PartyJoin.java: @TableName("bbs_party_join")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_party_join` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `party_id` VARCHAR(32) NOT NULL COMMENT '活动ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '参与者ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `join_time` DATETIME DEFAULT NULL COMMENT '参与时间',
    `state` INT DEFAULT 0 COMMENT '参与状态',
    PRIMARY KEY (`id`),
    KEY `idx_party_id` (`party_id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组局参与表';

-- ===== AI 域 =====
-- 对齐 AIToken.java: @TableName("bbs_ai_token")，列名 camelCase（原始表结构）
CREATE TABLE IF NOT EXISTS `bbs_ai_token` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID',
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `tokenNum` INT DEFAULT 0 COMMENT 'Token数量',
    `totalRecharge` DECIMAL(10,2) DEFAULT 0.00 COMMENT '累计充值',
    `totalConsume` DECIMAL(10,2) DEFAULT 0.00 COMMENT '累计消费',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI Token表';
