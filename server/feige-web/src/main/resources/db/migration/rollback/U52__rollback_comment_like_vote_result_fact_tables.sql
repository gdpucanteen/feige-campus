-- U52: 回滚 V52（DIMC-01/DIMC-04 评论点赞与投票明细落库）— 删除两张新事实源表
--
-- 回滚内容:
--   1) DROP bbs_comment_like;
--   2) DROP bbs_voteresult。
--
-- 不可逆项与影响:
--   - 两表内已落库的点赞/投票明细随之丢失。回滚后系统退回 V52 前"Redis-only"形态:
--     防重与展示态仅依赖 feige:comment:like:* / feige:vote:*（30 天 TTL），
--     键过期后恢复可重复点赞/投票风险（即 audit A-2/A-8 原状）。
--   - Redis 键从未在 V52 中变更格式，无需还原。
--
-- 幂等性: DROP TABLE IF EXISTS，重复执行无副作用。

DROP TABLE IF EXISTS `bbs_voteresult`;
DROP TABLE IF EXISTS `bbs_comment_like`;
