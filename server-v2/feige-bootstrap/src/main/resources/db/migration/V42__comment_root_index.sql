-- =====================================================================================
-- V41 楼中楼 root_id 索引（论坛 P0 止血：GET /comments/{id}/replies 接通前的性能前置）
--
-- 起因：content_comment 自 V1 起只有 idx_comment_content(content_id, parent_id, id) 与
-- idx_comment_tenant(tenant_id, id)。楼中楼的两条读路径都按 root_id 过滤——
--   1) JooqCommentRepository.repliesOf：WHERE root_id = ? AND parent_id IS NOT NULL
--   2) 顶层评论列表每行的 reply_count 相关子查询：WHERE reply.root_id = ?
-- 两者在 V1~V40 期间都是全表扫描；顶层评论 20 条/页意味着每次列表 20 次扫描。
-- GET /comments/{id}/replies（listCommentReplies，同日契约 +167 棘轮）接通后
-- 回复分页同样依赖该谓词，评论量上来前必须先落索引。
--
-- 只加索引不改列：无 schema_catalog 登记（无新表/新列），照 V13 先例。
-- 回滚：rollback/U42__comment_root_index.sql。
-- =====================================================================================

ALTER TABLE content_comment
    ADD KEY idx_comment_root (root_id);
