-- =====================================================
-- V42: 实体表基线补齐（C-8 类问题根治）— "实体有 @TableName 但任何 DDL 路径都无 CREATE TABLE"
-- 背景:
--   C-8 审计（audit C-8 / v7-r1 V7-R1-1 同根因）: 全库 120 个 @TableName 实体中，
--   有 26 个"活跃实体"（存在 Mapper/Service 引用链，运行期会真实下发 SQL）的表
--   在 V1~V41、sharding、docker/mysql/init 全部 DDL 路径中均无 CREATE TABLE：
--   全新空库经 Flyway 安装后这些表必然缺失，相关 Mapper 一经调用即
--   Table doesn't exist（与 V38 补 bbs_remind/bbs_score_record、V39 补
--   bbs_lottery_participant 列同根因，本次一次性收口）。
--   本迁移与既有迁移协同，互不冲突:
--   - bbs_lottery_participant: V13 建表 + V39 补列，不在本迁移范围；
--   - bbs_remind / bbs_score_record: V38 已建基线，不在本迁移范围；
--   - 全部语句 CREATE TABLE IF NOT EXISTS 幂等（V38/V41 同款风格），
--     已存在表（含历史手工建的表）原样跳过，由既有 V3/V39 等列守卫迁移补列。
-- 列定义口径: 逐字段对照实体 @TableId/@TableField（含 camelCase 列名实体，
--   如 bbs_inform/bbs_activityowner/bbs_userschool/bbs_second_hand_chat/bbs_vote），
--   类型映射 Long→BIGINT / Integer·int→INT / BigDecimal→DECIMAL(10,2) /
--   Double→DOUBLE / LocalDateTime→DATETIME / String→VARCHAR(按字段语义定长)，
--   @TableLogic deleted 列统一 TINYINT NOT NULL DEFAULT 0（V39 先例）。
--   不加实体未声明的列；时间列 DEFAULT 与 V1/V38 基线一致。
-- 覆盖表（26，按域分组）:
--   用户域:  bbs_info_card, bbs_userschool
--   内容域:  bbs_inform, bbs_vote
--   社交域:  bbs_activityowner, bbs_check_record, bbs_clock_in_activity,
--            bbs_clock_in_record, bbs_invite_lottery, bbs_invite_participant,
--            bbs_lottery_activity, bbs_lottery_prize, bbs_party_kind,
--            bbs_subscription_count, bbs_user_rating
--   运营域:  bbs_adv, bbs_operation_record, bbs_popupnoremind
--   评分域:  bbs_rating_category, bbs_rating_object, bbs_ratinglike
--   交易域:  bbs_second_hand_chat
--   跑腿域:  task_order, task_order_applicant
--   其他:    sign_up_activity（报名活动，SignUpInfoMapper 原生 SQL 直改此表）,
--            template（代码模板示例实体，TemplateMapper 引用；MapperScan 包外，
--            当前不会被注册为 Bean，属保守兜底建表）
-- 索引口径: 仅 PK + 实体查询/并发兜底直接依赖的索引（如
--   bbs_invite_participant 的 uk(lottery_id,user_id) 是 Bug#77
--   DuplicateKeyException 兜底的前提；bbs_lottery_prize 的
--   current_winner_count CAS 按 lottery_id 定位行），不做过度设计。
-- 哨兵: V42EntityTableBaselineTest 断言本迁移覆盖上表全集 + 逐实体列核对，
--   并维护"死代码候选"白名单（35 个零引用实体，只报告不建表，见测试注释）。
-- 已知残留（本次不改 Java，仅登记 docs/operations/KNOWN-ISSUES-AND-OPS.md）:
--   - 多租户 TenantLineInnerInterceptor 的 IGNORE_TABLES 静态清单漂移:
--     bbs_inform / bbs_activityowner / bbs_userschool 列名为 camelCase(schoolId)、
--     bbs_second_hand_chat / bbs_subscription_count 无 school_id 列，均不在
--     IGNORE_TABLES（且清单中 "bbs_secondhand_chat" 为错误表名，实际表为
--     bbs_second_hand_chat）——这些表被真实查询时拦截器注入不存在的 school_id
--     会报 Unknown column。该漂移在本迁移之前同样存在（缺表时是 Table
--     doesn't exist），修复需改 MybatisPlusConfig，超出本迁移"只补 DDL"范围。
--   - V13 建的 bbs_lottery / bbs_clock_in 为无实体引用的孤儿表，本迁移不删。
-- 回滚: rollback/U42__rollback_entity_table_baseline.sql
--   （基线表不自动 DROP——可能已承载数据，对齐 U38 先例，需人工处理）
-- =====================================================

-- ===== 用户域 =====

-- 对齐 InfoCard.java: @TableName("bbs_info_card")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_info_card` (
    `id` INT NOT NULL AUTO_INCREMENT COMMENT '主键ID(自增)',
    `kind` INT DEFAULT 0 COMMENT '卡片类型',
    `school_id` INT DEFAULT 0 COMMENT '学校ID(0=全站)',
    `content` VARCHAR(500) DEFAULT NULL COMMENT '卡片文案',
    `image_url` VARCHAR(512) DEFAULT NULL COMMENT '卡片图片URL',
    `mini_app_id` VARCHAR(64) DEFAULT NULL COMMENT '小程序AppID',
    `mini_app_path` VARCHAR(256) DEFAULT NULL COMMENT '小程序页面路径',
    `web_url` VARCHAR(512) DEFAULT NULL COMMENT '跳转H5地址',
    `title` VARCHAR(100) DEFAULT NULL COMMENT '卡片标题',
    `show_position` VARCHAR(50) DEFAULT NULL COMMENT '展示位置',
    `is_show` INT DEFAULT 1 COMMENT '是否展示: 0=隐藏 1=展示',
    `sort_order` INT DEFAULT 0 COMMENT '排序值',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='信息卡片表';

-- 对齐 UserSchool.java: @TableName("bbs_userschool")（camelCase 业务列 + snake_case 时间列）
CREATE TABLE IF NOT EXISTS `bbs_userschool` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `userId` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `schoolId` INT DEFAULT NULL COMMENT '学校ID',
    `stuNum` VARCHAR(50) DEFAULT NULL COMMENT '学号',
    `realName` VARCHAR(50) DEFAULT NULL COMMENT '真实姓名',
    `idCardUrl` VARCHAR(512) DEFAULT NULL COMMENT '身份证图片URL',
    `state` INT DEFAULT 0 COMMENT '审核状态: 0=待审核 1=已通过 2=已拒绝',
    `rejectReason` VARCHAR(200) DEFAULT NULL COMMENT '拒绝原因',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`),
    KEY `idx_schoolId` (`schoolId`),
    KEY `idx_state` (`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='校友认证表';

-- ===== 内容域 =====

-- 对齐 Inform.java: @TableName("bbs_inform")（camelCase 列名）
CREATE TABLE IF NOT EXISTS `bbs_inform` (
    `informId` VARCHAR(32) NOT NULL COMMENT '举报ID(UUID)',
    `userId` VARCHAR(32) NOT NULL COMMENT '举报人ID',
    `schoolId` INT NOT NULL DEFAULT 0 COMMENT '学校ID',
    `informedUserId` VARCHAR(32) DEFAULT NULL COMMENT '被举报人ID',
    `contentId` VARCHAR(32) DEFAULT NULL COMMENT '关联内容ID',
    `targetId` VARCHAR(32) DEFAULT NULL COMMENT '举报目标ID',
    `targetText` TEXT COMMENT '举报目标文本快照',
    `informInfo` VARCHAR(500) DEFAULT NULL COMMENT '举报说明',
    `informUrl` VARCHAR(512) DEFAULT NULL COMMENT '举报截图URL',
    `isContent` INT NOT NULL DEFAULT 0 COMMENT '目标类型: 1=帖子 0=评论',
    `state` INT NOT NULL DEFAULT 0 COMMENT '处理状态: 0=待处理',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`informId`),
    KEY `idx_userId` (`userId`),
    KEY `idx_contentId` (`contentId`),
    KEY `idx_informedUserId` (`informedUserId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='举报记录表';

-- 对齐 Vote.java: @TableName("bbs_vote")（camelCase 列名）
CREATE TABLE IF NOT EXISTS `bbs_vote` (
    `voteId` VARCHAR(32) NOT NULL COMMENT '投票ID(UUID)',
    `contentId` VARCHAR(32) NOT NULL COMMENT '关联帖子ID',
    `isMultiple` INT NOT NULL DEFAULT 0 COMMENT '是否多选: 0=单选 1=多选',
    `ticketNum` INT NOT NULL DEFAULT 0 COMMENT '票数',
    `optionText` TEXT COMMENT '投票项文本',
    `deadline` DATETIME DEFAULT NULL COMMENT '截止时间',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`voteId`),
    KEY `idx_contentId` (`contentId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='投票表';

-- ===== 社交域 =====

-- 对齐 ActivityOwner.java: @TableName("bbs_activityowner")（camelCase 业务列 + snake_case 时间列）
CREATE TABLE IF NOT EXISTS `bbs_activityowner` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `userId` VARCHAR(32) NOT NULL COMMENT '关联用户ID',
    `ownerName` VARCHAR(100) DEFAULT NULL COMMENT '主办方名称',
    `ownerType` INT DEFAULT 1 COMMENT '类型: 1=个人 2=社团 3=官方',
    `contactInfo` VARCHAR(100) DEFAULT NULL COMMENT '联系方式',
    `schoolId` INT DEFAULT 0 COMMENT '学校ID',
    `state` INT DEFAULT 0 COMMENT '审核状态: 0=待审核 1=已通过 2=已拒绝',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_userId` (`userId`),
    KEY `idx_schoolId` (`schoolId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='活动主办方表';

-- 对齐 CheckRecord.java: @TableName("bbs_check_record")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_check_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '审核人ID',
    `content_id` VARCHAR(32) DEFAULT NULL COMMENT '审核内容ID',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID',
    `check_state` INT NOT NULL DEFAULT 0 COMMENT '审核结果',
    `check_text` VARCHAR(500) DEFAULT NULL COMMENT '审核说明',
    `break_rule_state` INT NOT NULL DEFAULT 0 COMMENT '违规标记',
    `break_rule_reason` VARCHAR(500) DEFAULT NULL COMMENT '违规原因',
    `check_time` DATETIME DEFAULT NULL COMMENT '审核时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_content_id` (`content_id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_school_state` (`school_id`, `check_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='内容审核记录表';

-- 对齐 ClockInActivity.java: @TableName("bbs_clock_in_activity")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_clock_in_activity` (
    `id` VARCHAR(32) NOT NULL COMMENT '活动ID(雪花)',
    `activity_name` VARCHAR(100) DEFAULT NULL COMMENT '活动名称',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `fee` DECIMAL(10,2) DEFAULT 0.00 COMMENT '打卡费用(元)',
    `total_days` INT DEFAULT NULL COMMENT '需打卡总天数',
    `reward_amount` DECIMAL(10,2) DEFAULT 0.00 COMMENT '完成全部打卡奖励金额',
    `state` INT DEFAULT 0 COMMENT '状态: 0=未开始 1=进行中 2=已结束',
    `creator_id` VARCHAR(32) DEFAULT NULL COMMENT '创建人ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_school_state` (`school_id`, `state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='打卡活动表';

-- 对齐 ClockInRecord.java: @TableName("bbs_clock_in_record")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_clock_in_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '记录ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `activity_id` VARCHAR(32) NOT NULL COMMENT '打卡活动ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `clock_date` DATETIME DEFAULT NULL COMMENT '打卡时间',
    `day_index` INT DEFAULT NULL COMMENT '第几天打卡(1-based)',
    `pay_order_num` VARCHAR(64) DEFAULT NULL COMMENT '支付订单号(关联bbs_pay_record)',
    `state` INT DEFAULT 0 COMMENT '状态: 0=待支付 1=已支付已打卡 2=已完成全部打卡',
    `reward_status` INT DEFAULT 0 COMMENT '奖励发放: 0=未发放 1=已发放(CAS防重复)',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_activity` (`user_id`, `activity_id`),
    KEY `idx_activity` (`activity_id`),
    KEY `idx_pay_order_num` (`pay_order_num`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='打卡记录表';

-- 对齐 InviteCodeLottery.java: @TableName("bbs_invite_lottery")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_invite_lottery` (
    `id` VARCHAR(32) NOT NULL COMMENT '抽奖ID(雪花)',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `title` VARCHAR(200) DEFAULT NULL COMMENT '抽奖标题',
    `description` VARCHAR(500) DEFAULT NULL COMMENT '抽奖说明',
    `state` INT DEFAULT 1 COMMENT '状态: 1=进行中 0=已结束',
    `draw_time` DATETIME DEFAULT NULL COMMENT '开奖时间',
    `creator_id` VARCHAR(32) DEFAULT NULL COMMENT '创建人ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_school_state` (`school_id`, `state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='邀请码抽奖表';

-- 对齐 InviteCodeParticipant.java: @TableName("bbs_invite_participant")（snake_case 列名）
-- uk(lottery_id, user_id): SocialFeatureServiceImpl Bug#77 并发创建以
-- DuplicateKeyException 兜底，依赖本唯一索引；(lottery_id, invitation_code)
-- 支持邀请码查重循环。缺任一索引则并发兜底/查重失效。
CREATE TABLE IF NOT EXISTS `bbs_invite_participant` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `lottery_id` VARCHAR(32) NOT NULL COMMENT '抽奖ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '参与者ID',
    `invitation_code` VARCHAR(32) DEFAULT NULL COMMENT '专属邀请码',
    `have_invited` TINYINT DEFAULT 0 COMMENT '是否已输入他人邀请码: 0=否 1=是',
    `inviter_user_id` VARCHAR(32) DEFAULT NULL COMMENT '邀请人用户ID',
    `token_count` INT DEFAULT 1 COMMENT '拥有抽奖码数量',
    `is_winner` TINYINT DEFAULT 0 COMMENT '是否中奖: 0=未中奖 1=中奖',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_invite_participant_lottery_user` (`lottery_id`, `user_id`),
    KEY `idx_invite_participant_code` (`lottery_id`, `invitation_code`),
    KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='邀请码抽奖参与者表';

-- 对齐 LotteryActivity.java: @TableName("bbs_lottery_activity")（snake_case 列名）
-- 注意: V13 建的 `bbs_lottery` 是无实体引用的孤儿表，本表才是 LotteryActivity 的真实表。
CREATE TABLE IF NOT EXISTS `bbs_lottery_activity` (
    `lottery_id` VARCHAR(32) NOT NULL COMMENT '抽奖ID(UUID)',
    `content_id` VARCHAR(32) DEFAULT NULL COMMENT '关联帖子ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `user_id` VARCHAR(32) DEFAULT NULL COMMENT '发起人ID',
    `title` VARCHAR(200) DEFAULT NULL COMMENT '抽奖标题',
    `description` TEXT COMMENT '抽奖说明',
    `join_condition` VARCHAR(500) DEFAULT NULL COMMENT '参与条件说明',
    `min_participants` INT DEFAULT NULL COMMENT '最少参与人数',
    `deadline` DATETIME DEFAULT NULL COMMENT '参与截止时间',
    `draw_time` DATETIME DEFAULT NULL COMMENT '开奖时间',
    `state` INT DEFAULT 0 COMMENT '状态',
    `current_participants` INT DEFAULT 0 COMMENT '当前参与人数(参与CAS)',
    `total_winner_count` INT DEFAULT 0 COMMENT '中奖总名额',
    `auto_comment_text` VARCHAR(500) DEFAULT NULL COMMENT '开奖自动评论文案',
    `share_popup_text` VARCHAR(500) DEFAULT NULL COMMENT '分享弹窗文案',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`lottery_id`),
    KEY `idx_content_id` (`content_id`),
    KEY `idx_school_state` (`school_id`, `state`),
    KEY `idx_state_draw_time` (`state`, `draw_time`),
    KEY `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽奖活动表';

-- 对齐 LotteryPrize.java: @TableName("bbs_lottery_prize")（snake_case 列名）
-- 此前无任何 DDL（v7-r1 登记）；current_winner_count 由开奖 CAS 递增，
-- 按 lottery_id 定位奖项行。
CREATE TABLE IF NOT EXISTS `bbs_lottery_prize` (
    `prize_id` VARCHAR(32) NOT NULL COMMENT '奖项ID(UUID)',
    `lottery_id` VARCHAR(32) NOT NULL COMMENT '所属抽奖ID',
    `content_id` VARCHAR(32) DEFAULT NULL COMMENT '关联帖子ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `prize_level` INT DEFAULT NULL COMMENT '奖品等级',
    `prize_name` VARCHAR(100) DEFAULT NULL COMMENT '奖品名称',
    `prize_desc` VARCHAR(500) DEFAULT NULL COMMENT '奖品描述',
    `prize_image` VARCHAR(512) DEFAULT NULL COMMENT '奖品图片URL',
    `winner_count` INT DEFAULT 0 COMMENT '该奖项中奖名额',
    `current_winner_count` INT DEFAULT 0 COMMENT '已产生中奖数(开奖CAS递增)',
    `sort_order` INT DEFAULT 0 COMMENT '排序值',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`prize_id`),
    KEY `idx_lottery_id` (`lottery_id`),
    KEY `idx_content_id` (`content_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽奖奖项表';

-- 对齐 PartyKind.java: @TableName("bbs_party_kind")（snake_case 列名，无时间列）
CREATE TABLE IF NOT EXISTS `bbs_party_kind` (
    `kind_id` INT NOT NULL AUTO_INCREMENT COMMENT '类型ID(自增)',
    `kind_name` VARCHAR(50) DEFAULT NULL COMMENT '类型名称',
    `kind_icon` VARCHAR(255) DEFAULT NULL COMMENT '类型图标URL',
    `school_id` INT DEFAULT 0 COMMENT '学校ID(0=通用)',
    `sort_order` INT DEFAULT 0 COMMENT '排序值',
    PRIMARY KEY (`kind_id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组局类型表';

-- 对齐 SubscriptionCount.java: @TableName("bbs_subscription_count")（snake_case 列名）
-- 注: 实体仅被 SubscriptionCountMapper 引用（Mapper 当前无 Service 调用方），
-- 保守建表兜底；表无 school_id 列，若启用查询需同步 MybatisPlusConfig.IGNORE_TABLES。
CREATE TABLE IF NOT EXISTS `bbs_subscription_count` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID(自增)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `template_id` VARCHAR(64) DEFAULT NULL COMMENT '订阅消息模板ID',
    `remaining_count` INT DEFAULT 0 COMMENT '剩余可发送次数',
    `is_banned` TINYINT DEFAULT 0 COMMENT '是否禁用: 0=否 1=是',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='订阅消息计数表';

-- 对齐 UserRating.java: @TableName("bbs_user_rating")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_user_rating` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '评价ID(自增)',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `object_id` BIGINT DEFAULT NULL COMMENT '评分对象ID(bbs_rating_object.id)',
    `user_id` VARCHAR(32) DEFAULT NULL COMMENT '评价人ID',
    `score` DOUBLE DEFAULT NULL COMMENT '评分',
    `comment` TEXT COMMENT '评价内容',
    `like_count` INT DEFAULT 0 COMMENT '点赞数',
    `is_anonymous` TINYINT DEFAULT 0 COMMENT '是否匿名: 0=实名 1=匿名',
    `image` VARCHAR(512) DEFAULT NULL COMMENT '评价图片URL',
    `status` INT DEFAULT 1 COMMENT '状态: 1=可见',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_object_status` (`object_id`, `status`),
    KEY `idx_user` (`user_id`),
    KEY `idx_school` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户评分表';

-- ===== 运营域 =====

-- 对齐 Advertisement.java: @TableName("bbs_adv")（snake_case 列名）
-- linkUrl 为 @TableField(exist=false) 非表字段，不建列。
CREATE TABLE IF NOT EXISTS `bbs_adv` (
    `id` VARCHAR(32) NOT NULL COMMENT '广告ID(UUID)',
    `kind` INT NOT NULL DEFAULT 0 COMMENT '广告类型',
    `adv_state` INT DEFAULT 1 COMMENT '状态: 1=正常/上线 0=下架(C端可见条件)',
    `show_position` VARCHAR(50) DEFAULT NULL COMMENT '展示位置',
    `image_urls` VARCHAR(1024) DEFAULT NULL COMMENT '图片URL(逗号分隔多图)',
    `title` VARCHAR(200) DEFAULT NULL COMMENT '广告标题',
    `content` TEXT COMMENT '广告内容',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID(0=全局)',
    `adv_order` INT DEFAULT 0 COMMENT '排序值',
    `is_show` INT DEFAULT 1 COMMENT '是否展示: 0=隐藏 1=展示',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`),
    KEY `idx_show_position` (`show_position`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='广告表';

-- 对齐 OperationRecord.java: @TableName("bbs_operation_record")（snake_case 列名，无 create_time/update_time 列）
CREATE TABLE IF NOT EXISTS `bbs_operation_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '记录ID(UUID)',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID',
    `record_state` INT NOT NULL DEFAULT 0 COMMENT '记录状态',
    `operator` VARCHAR(32) DEFAULT NULL COMMENT '操作人ID',
    `target_kind` INT NOT NULL DEFAULT 0 COMMENT '目标类型',
    `target_id` VARCHAR(32) DEFAULT NULL COMMENT '目标ID',
    `change_info` TEXT COMMENT '变更内容',
    `note` VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `operate_time` DATETIME DEFAULT NULL COMMENT '操作时间',
    `banned_time` DATETIME DEFAULT NULL COMMENT '封禁时间',
    PRIMARY KEY (`id`),
    KEY `idx_target` (`target_kind`, `target_id`),
    KEY `idx_school_id` (`school_id`),
    KEY `idx_operate_time` (`operate_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='运营操作记录表';

-- 对齐 PopupNoRemind.java: @TableName("bbs_popupnoremind")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_popupnoremind` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `popup_type` VARCHAR(50) NOT NULL COMMENT '弹窗类型',
    `school_id` BIGINT DEFAULT 0 COMMENT '学校ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_type` (`user_id`, `popup_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='弹窗不再提醒表';

-- ===== 评分域 =====

-- 对齐 RatingCategory.java: @TableName("bbs_rating_category")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_rating_category` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '分类ID(自增)',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `category_name` VARCHAR(100) DEFAULT NULL COMMENT '分类名称',
    `category_icon` VARCHAR(255) DEFAULT NULL COMMENT '分类图标URL',
    `sort_order` INT DEFAULT 0 COMMENT '排序值',
    `creator_id` VARCHAR(32) DEFAULT NULL COMMENT '创建人ID',
    `status` INT DEFAULT 1 COMMENT '状态: 1=启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评分分类表';

-- 对齐 RatingObject.java: @TableName("bbs_rating_object")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_rating_object` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '对象ID(自增)',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `category_id` BIGINT DEFAULT NULL COMMENT '所属分类ID',
    `object_name` VARCHAR(100) DEFAULT NULL COMMENT '对象名称',
    `object_image` VARCHAR(512) DEFAULT NULL COMMENT '对象图片URL',
    `description` VARCHAR(500) DEFAULT NULL COMMENT '对象描述',
    `average_score` DOUBLE DEFAULT 0 COMMENT '平均分',
    `rating_count` INT DEFAULT 0 COMMENT '评分人数',
    `view_count` INT DEFAULT 0 COMMENT '浏览量',
    `sort_order` INT DEFAULT 0 COMMENT '排序值',
    `status` INT DEFAULT 1 COMMENT '状态: 1=启用',
    `creator_id` VARCHAR(32) DEFAULT NULL COMMENT '创建人ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_category` (`school_id`, `category_id`),
    KEY `idx_category` (`category_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评分对象表';

-- 对齐 RatingLike.java: @TableName("bbs_ratinglike")（snake_case 列名）
CREATE TABLE IF NOT EXISTS `bbs_ratinglike` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `rating_id` BIGINT NOT NULL COMMENT '评价ID(bbs_user_rating.id)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `is_dislike` TINYINT DEFAULT 0 COMMENT '0=点赞 1=点踩',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_rating_user` (`rating_id`, `user_id`),
    KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评价点赞表';

-- ===== 交易域 =====

-- 对齐 SecondHandChat.java: @TableName("bbs_second_hand_chat")（camelCase 列名）
-- 注: 表无 school_id 列；MybatisPlusConfig.IGNORE_TABLES 中 "bbs_secondhand_chat"
-- 为错误表名未命中本表（已知残留，见头注/KNOWN-ISSUES）。
CREATE TABLE IF NOT EXISTS `bbs_second_hand_chat` (
    `id` VARCHAR(32) NOT NULL COMMENT '消息ID(UUID)',
    `senderId` VARCHAR(32) NOT NULL COMMENT '发送者ID',
    `receiverId` VARCHAR(32) DEFAULT NULL COMMENT '接收者ID',
    `userId` VARCHAR(32) DEFAULT NULL COMMENT '用户ID(会话一方)',
    `chaterId` VARCHAR(32) DEFAULT NULL COMMENT '聊天对方ID',
    `messageType` INT NOT NULL DEFAULT 1 COMMENT '消息类型: 1=普通 2=系统',
    `messageContent` TEXT COMMENT '消息内容',
    `state` INT NOT NULL DEFAULT 1 COMMENT '状态: 1=未读 2=已读',
    `readState` INT NOT NULL DEFAULT 0 COMMENT '已读标记',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_senderId` (`senderId`),
    KEY `idx_receiverId` (`receiverId`),
    KEY `idx_userId` (`userId`),
    KEY `idx_chaterId` (`chaterId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手交易聊天表';

-- ===== 跑腿域 =====

-- 对齐 TaskOrder.java: @TableName("task_order")（snake_case 列名，非 bbs_ 前缀）
CREATE TABLE IF NOT EXISTS `task_order` (
    `order_id` VARCHAR(32) NOT NULL COMMENT '订单ID(UUID)',
    `publisher_id` VARCHAR(32) NOT NULL COMMENT '发布者ID',
    `order_kind` INT NOT NULL DEFAULT 0 COMMENT '订单类型',
    `order_state` INT NOT NULL DEFAULT 0 COMMENT '订单状态',
    `order_content` TEXT COMMENT '订单内容',
    `order_img` VARCHAR(512) DEFAULT NULL COMMENT '订单图片URL',
    `order_start_place` VARCHAR(200) DEFAULT NULL COMMENT '取件地点',
    `order_end_place` VARCHAR(200) DEFAULT NULL COMMENT '送达地点',
    `applicant_major` VARCHAR(100) DEFAULT NULL COMMENT '接单人专业要求',
    `applicant_qualification` VARCHAR(512) DEFAULT NULL COMMENT '接单人资质要求',
    `order_remark` VARCHAR(500) DEFAULT NULL COMMENT '订单备注',
    `order_cost` DECIMAL(10,2) DEFAULT 0.00 COMMENT '订单费用',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID',
    `appeal_reason` VARCHAR(500) DEFAULT NULL COMMENT '申诉理由',
    `appeal_time` DATETIME DEFAULT NULL COMMENT '申诉时间',
    `start_time` DATETIME DEFAULT NULL COMMENT '开始时间',
    `confirm_time` DATETIME DEFAULT NULL COMMENT '确认时间',
    `finish_time` DATETIME DEFAULT NULL COMMENT '完成时间',
    `order_deadline` DATETIME DEFAULT NULL COMMENT '订单截止时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`order_id`),
    KEY `idx_publisher` (`publisher_id`),
    KEY `idx_school_state` (`school_id`, `order_state`),
    KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务订单表';

-- 对齐 TaskOrderApplicant.java: @TableName("task_order_applicant")（snake_case 列名，非 bbs_ 前缀）
CREATE TABLE IF NOT EXISTS `task_order_applicant` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `order_id` VARCHAR(32) NOT NULL COMMENT '订单ID(task_order.order_id)',
    `applicant_id` VARCHAR(32) DEFAULT NULL COMMENT '接取人ID',
    `chat_id` VARCHAR(32) DEFAULT NULL COMMENT '会话ID',
    `applicant_state` INT NOT NULL DEFAULT 0 COMMENT '接取状态',
    `confirm_time` DATETIME DEFAULT NULL COMMENT '确认时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_order` (`order_id`),
    KEY `idx_applicant` (`applicant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务订单接取人表';

-- ===== 报名活动 =====

-- 对齐 SignUpActivity.java: @TableName("sign_up_activity")（snake_case 列名，非 bbs_ 前缀）
-- SignUpInfoMapper 以原生 SQL 直改 current_count（报名/取消计数）。
CREATE TABLE IF NOT EXISTS `sign_up_activity` (
    `id` VARCHAR(32) NOT NULL COMMENT '活动ID(UUID)',
    `image` VARCHAR(512) DEFAULT NULL COMMENT '活动图片URL',
    `content` TEXT COMMENT '活动内容',
    `kind` INT NOT NULL DEFAULT 0 COMMENT '活动类型',
    `state` INT NOT NULL DEFAULT 0 COMMENT '活动状态',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID',
    `owner_id` VARCHAR(32) DEFAULT NULL COMMENT '主办方ID',
    `alumni_only` INT NOT NULL DEFAULT 0 COMMENT '仅校友可见: 0=否 1=是',
    `link` VARCHAR(512) DEFAULT NULL COMMENT '跳转链接',
    `deposit` DECIMAL(10,2) DEFAULT 0.00 COMMENT '押金',
    `quota` INT NOT NULL DEFAULT 0 COMMENT '名额上限',
    `current_count` INT NOT NULL DEFAULT 0 COMMENT '已报名人数(原生SQL计数增减)',
    `deadline` DATETIME DEFAULT NULL COMMENT '报名截止时间',
    `title` VARCHAR(200) DEFAULT NULL COMMENT '活动标题',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_school_state` (`school_id`, `state`),
    KEY `idx_owner` (`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报名活动表';

-- ===== 代码模板示例 =====

-- 对齐 Template.java: @TableName("template")（无 @TableField，MyBatis-Plus 默认
-- camelCase→snake_case 映射）。TemplateMapper 位于 MapperScan 包外当前不会注册
-- 为 Bean，属保守兜底建表（有实体引用即保证表存在）。
CREATE TABLE IF NOT EXISTS `template` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `name` VARCHAR(100) DEFAULT NULL COMMENT '名称',
    `user_id` VARCHAR(32) DEFAULT NULL COMMENT '用户ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='代码模板示例表';

-- =====================================================
-- 说明:
-- 1. 全部 CREATE TABLE IF NOT EXISTS: 已存在表（历史手工建表/遗留环境）原样跳过，
--    不覆盖不改动；缺列场景由既有列守卫迁移（V3/V39 等）或后续迁移负责。
-- 2. 与 V38/V39 协同: bbs_remind/bbs_score_record(V38)、bbs_lottery_participant
--    (V13+V39) 已有基线，本迁移不重复处理。
-- 3. 35 个零 Mapper/Service 引用的"死代码候选"实体（bbs_token/bbs_cate/
--    secondhand_item 等）不在本迁移范围，白名单维护于
--    V42EntityTableBaselineTest——若某实体被接入引用链，须先为其补 DDL 并移出白名单。
-- 4. 回滚见 rollback/U42__rollback_entity_table_baseline.sql（不自动 DROP）。
-- =====================================================
