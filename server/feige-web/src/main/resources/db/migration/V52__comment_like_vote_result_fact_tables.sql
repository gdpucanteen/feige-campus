-- V52: DIMC-01 / DIMC-04 修复 — 评论点赞与投票防重 Redis-only 落库
--      (audit-findings/dim-consistency.md A-2/C-1 与 A-8/C-2 根因项)
--
-- 背景:
--   ① 评论点赞: 谁赞过评论只存在 Redis Set `feige:comment:like:{commentId}`（30 天 TTL），
--      DB 仅有聚合列 bbs_comment.upNum。键过期/丢失后可重复点赞、upNum 按人头虚增，
--      且无任何重建数据源（与帖子点赞不同，连回源表都没有）；
--   ② 投票防重: `feige:vote:{voteId}` / `feige:vote:content:{contentId}` 是唯一防重事实源，
--      bbs_voteresult 表此前从未在任何迁移中创建（VoteResult 实体为死代码）。
--      Redis 键丢失后可重复投票、ticketNum 虚高且无对账基准。
--
-- 内容:
--   1) 新表 bbs_comment_like: 评论点赞事实源，uk(comment_id,user_id) 幂等，
--      对齐 bbs_like_record(V14) 模式（snake_case 列 + ASSIGN_UUID 主键）；
--   2) 新表 bbs_voteresult: 投票明细事实源，uk(vote_id,user_id) 幂等。
--      注: bbs_vote 每行即一个选项（optionText），因此"投了哪个选项"由 vote_id 表达，
--      冗余 content_id 列用于单选投票的跨选项 DB 侧防重判定（isMultiple=0 时
--      同一 user 在同一 content 下最多一条明细）；
--   3) upNum / ticketNum 历史虚增对账 SQL（见文件底部注释块）。
--
-- 幂等性: CREATE TABLE IF NOT EXISTS（V14/V42 同款），重复执行无副作用。
-- 回滚:   rollback/U52__rollback_comment_like_vote_result_fact_tables.sql（DROP 两张新表）。
-- 代码侧: CommentServiceImpl.likeComment 改为 INSERT/DELETE bbs_comment_like（DuplicateKey 幂等），
--         VoteServiceImpl.vote 改为 INSERT bbs_voteresult（DuplicateKey 幂等）+ 单选 DB 守卫；
--         Redis 键格式与 TTL 不变，仅降级为加速层（丢失后读路径回源 DB 重建）。

-- ===== 1) 评论点赞事实源表（对齐 CommentLike.java / bbs_like_record 风格） =====
CREATE TABLE IF NOT EXISTS `bbs_comment_like` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `comment_id` VARCHAR(32) NOT NULL COMMENT '评论ID(bbs_comment.commentId)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '点赞用户ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_comment_like_comment_user` (`comment_id`, `user_id`),
    INDEX `idx_comment_like_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评论点赞记录表（事实源，Redis feige:comment:like:* 仅作加速层）';

-- ===== 2) 投票明细事实源表（接线 VoteResult.java；每行 = 用户对某一选项 voteId 投一票） =====
CREATE TABLE IF NOT EXISTS `bbs_voteresult` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `vote_id` VARCHAR(32) NOT NULL COMMENT '投票项ID(bbs_vote.voteId，每行即一个选项)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '投票用户ID',
    `content_id` VARCHAR(32) NOT NULL COMMENT '关联帖子ID(bbs_vote.contentId，冗余，用于单选跨选项防重)',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '投票时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_voteresult_vote_user` (`vote_id`, `user_id`),
    INDEX `idx_voteresult_user_content` (`user_id`, `content_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='投票明细记录表（事实源，Redis feige:vote:* 仅作加速层）';

-- ===== 3) 历史计数对账 SQL（勿在迁移窗口直接执行！必须先完成 Redis 存量回填） =====
-- 两张新表初始为空，而 Redis 集合仍持有存活的点赞/投票人（30 天 TTL 内）。
-- 若跳过回填直接执行下方 UPDATE，会把 upNum/ticketNum 全量清零。
--
-- 回填步骤（运维窗口执行，redis-cli 示例）:
--   ① 遍历 feige:comment:like:* 集合，对每个成员向 bbs_comment_like 插入
--      (id=UUID(), comment_id=<键名后缀>, user_id=<成员>, create_time=NOW())，
--      INSERT IGNORE 跳过已存在行；
--   ② 遍历 feige:vote:* 集合（排除 feige:vote:content:*），对每个成员:
--      先查 bbs_vote 取 contentId，再向 bbs_voteresult 插入
--      (id=UUID(), vote_id=<键名后缀>, user_id=<成员>, content_id=<查得的contentId>)，
--      INSERT IGNORE 跳过已存在行；
--   ③ 回填完成后执行:
--
-- ③-1 评论 upNum 对账（事实源 = bbs_comment_like 行数，修复 A-2 历史虚增/虚减）:
-- UPDATE `bbs_comment` c
-- LEFT JOIN (
--     SELECT `comment_id`, COUNT(*) AS like_cnt
--     FROM `bbs_comment_like`
--     GROUP BY `comment_id`
-- ) t ON t.`comment_id` = c.`commentId`
-- SET c.`upNum` = COALESCE(t.like_cnt, 0)
-- WHERE c.`upNum` <> COALESCE(t.like_cnt, 0);
--
-- ③-2 投票 ticketNum 对账（事实源 = bbs_voteresult 行数，修复 A-8 历史虚增）:
-- UPDATE `bbs_vote` v
-- LEFT JOIN (
--     SELECT `vote_id`, COUNT(*) AS ticket_cnt
--     FROM `bbs_voteresult`
--     GROUP BY `vote_id`
-- ) t ON t.`vote_id` = v.`voteId`
-- SET v.`ticketNum` = COALESCE(t.ticket_cnt, 0)
-- WHERE v.`ticketNum` <> COALESCE(t.ticket_cnt, 0);
--
-- 注: 对账为一次性数据修复，可重复执行（仅更新不一致行，V50 like_count 对账同款口径）。
--     若运维无法在 TTL 内回填（键已过期），执行对账将把计数收敛到"新事实源起点"，
--     属可接受的有损收敛（audit A-2: 原状为"连重建的数据源都不存在"）。
