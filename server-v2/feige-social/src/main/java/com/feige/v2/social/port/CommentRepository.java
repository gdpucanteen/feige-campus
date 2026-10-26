package com.feige.v2.social.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Comment;

/**
 * 评论仓储端口。
 *
 * <p>分页必须按 (created_at, id) 复合游标稳定排序；实现方<b>不得</b>按 offset 翻页，
 * 否则并发插入会让楼中楼出现重复或漏读。列表返回的是未脱敏候选，脱敏在应用层完成。
 */
public interface CommentRepository {

    void insert(Comment comment);

    /** CAS 更新：expectedLockVersion 不匹配时抛 {@code OPTIMISTIC_LOCK_CONFLICT}。 */
    void update(Comment comment, long expectedLockVersion);

    Optional<Comment> findById(PublicId commentId);

    /**
     * 顶层评论（parentId 为 null）。{@code hottest} 时按回复数降序、id 降序收尾（热度平局新在前）；
     * 游标恒为末位评论 id——热评随回复数变化可能轻微重排，消费方按 id 去重兜底。
     */
    CursorPage<Comment> topLevelOf(PublicId contentId, String cursor, int limit, boolean hottest);

    /** 楼中楼回复。 */
    CursorPage<Comment> repliesOf(PublicId rootCommentId, String cursor, int limit);

    /**
     * 批量取多个根评论下的最新回复（楼中楼预览用）：一次 IN 查询取回，调用方按 root_id 分组，
     * 避免每条顶层评论一次小查询的 N+1。每个根按 id 倒序最多取 {@code perRootLimit} 条
     * （含已删/折叠行——应用层按可读口径过滤尾巴，与单根 {@link #repliesOf} 的 +buffer 语义一致）。
     *
     * @return rootId → 该根下按 id 倒序排列的最新回复（未命中的根不出现在 Map 里）
     */
    java.util.Map<PublicId, List<Comment>> recentRepliesByRootIds(java.util.Collection<PublicId> rootIds,
                                                                 int perRootLimit);

    CursorPage<Comment> byAuthor(PublicId authorId, long tenantId, String cursor, int limit);

    long countOf(PublicId contentId);

    /**
     * 按内容批量取评论 ID，供内容删除/策略重算时清理读模型。
     *
     * <p>实现方必须限制批次大小，不能全表扫描。
     */
    List<Comment> recentOf(PublicId contentId, int limit);

    // ------------------------------------------------------------------ 防注水与治理视角（2026-10-24）

    /**
     * 该作者在本校最近一次发表评论/回复的时刻（含已删行：删评不能洗掉冷却计时，
     * 否则"发一条删一条"就能绕过间隔闸）。从未发表过返回 empty。
     */
    Optional<java.time.Instant> lastAuthoredAt(long tenantId, PublicId authorId);

    /**
     * 该作者在本校自 {@code since}（含）以来发表的评论+回复总数（含已删/被折叠行：
     * 每日上限防的是"产出量"，被治理回收的产出同样是注水产出）。
     */
    long countAuthoredSince(long tenantId, PublicId authorId, java.time.Instant since);

    /**
     * 治理视角（管理端）按内容取评论：<b>不过滤状态</b>——已删/被举报折叠的楼层对管理员
     * 同样可见（治理不重演读者视角）。实现方必须带 tenant 谓词，游标按 id 倒序。
     */
    CursorPage<Comment> adminPageOfContent(long tenantId, PublicId contentId, String cursor, int limit);
}
