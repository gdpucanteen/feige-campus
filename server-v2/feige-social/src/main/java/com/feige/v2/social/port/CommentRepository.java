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

    default void storeMentions(PublicId id, List<com.feige.v2.social.domain.CommentMention> mentions) {
        throw new UnsupportedOperationException("mentions unavailable");
    }

    default List<com.feige.v2.social.domain.CommentMention> readMentions(PublicId id) {
        return List.of();
    }

    /** CAS 更新：expectedLockVersion 不匹配时抛 {@code OPTIMISTIC_LOCK_CONFLICT}。 */
    void update(Comment comment, long expectedLockVersion);

    Optional<Comment> findById(PublicId commentId);

    default List<Comment> findByIds(java.util.Collection<PublicId> ids) {
        return ids.stream().distinct().map(this::findById).flatMap(Optional::stream).toList();
    }

    /** Protect target visibility until the new reply commits. */
    default Optional<Comment> findForReply(PublicId id) {
        return findById(id);
    }

    /** Exclusive source-row lock for a one-time legacy anonymous comment republish command. */
    default Optional<Comment> findForLegacyRepublish(PublicId id) {
        return findById(id);
    }

    /** Permanent source-to-public-comment mapping; mappings survive idempotency-record expiry. */
    default Optional<PublicId> legacyRepublishTarget(long tenantId, PublicId authorId, PublicId sourceCommentId) {
        return Optional.empty();
    }

    /** Attach a legacy source to the newly inserted public comment in the caller's transaction. */
    default void linkLegacyRepublish(long tenantId, PublicId authorId, PublicId sourceCommentId,
                                     PublicId publishedCommentId) {
        throw new UnsupportedOperationException("legacy comment republish mapping unavailable");
    }

    /**
     * 顶层评论（parentId 为 null）。{@code hottest} 时按回复数降序、id 降序收尾（热度平局新在前）；
     * 游标恒为末位评论 id——热评随回复数变化可能轻微重排，消费方按 id 去重兜底。
     */
    CursorPage<Comment> topLevelOf(PublicId contentId, String cursor, int limit, boolean hottest);

    /** Order rows nearest the exclusive anchor first. A null anchor starts at that end of the thread. */
    default List<Comment> contextSide(long tenantId, PublicId contentId, PublicId rootId,
                                      PublicId anchor, boolean newer, int limit) {
        throw new UnsupportedOperationException("Comment context query unavailable");
    }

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

    /** 作者自助治理页：只含同校本人仍保留的历史匿名评论/回复，ID 倒序游标分页。 */
    default CursorPage<Comment> legacyAnonymousByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
        return CursorPage.empty();
    }

    /** 扫描仍保留的历史匿名评论/回复作者提醒候选；通知去重键决定重入扫描的跳过口径。 */
    default CursorPage<LegacyAnonymousNotice> findLegacyAnonymousNoticePage(String cursor, int limit) {
        return CursorPage.empty();
    }

    record LegacyAnonymousNotice(long tenantId, PublicId authorId, PublicId commentId) { }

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

    /**
     * 治理视角（管理端，2026-11-08 时间线扩类）按作者取评论：与 adminPageOfContent 同一口径——
     * 不过滤状态（含已删/被折叠行），租户谓词强制，游标按 id 倒序。
     */
    CursorPage<Comment> adminPageByAuthor(long tenantId, PublicId authorId, String cursor, int limit);

    // ------------------------------------------------------------------ 评论匿名 persona（V138，2026-11-01）

    /**
     * 该作者在本帖任意匿名评论行上的 persona（V138）：作者再次匿名评论同一内容时复用——
     * "同 (帖, 人) 恒定"的读侧真源。<b>含已删/被折叠行</b>：删评不能洗掉本帖身份，否则
     * "发一条删一条"就能换脸重投。取最早一行（created_at ASC, id ASC）。
     *
     * <p>实现约定：直读 {@code anon_alias}/{@code anon_avatar_key} 列，列 NULL（存量行）不派生
     * legacy——写路径复用判定只需要真实占用；存量行复用缺口由派生冲突兜底接受。
     */
    java.util.Optional<com.feige.v2.kernel.anon.AnonymousPersona> findAuthorPersonaInThread(PublicId contentId,
                                                                                            PublicId authorId);

    /**
     * 本帖全部匿名评论行（<b>含已删/被折叠</b>——防"删评洗身份"）的 distinct persona 集合：
     * 新身份派生时的"已占用"冲突集（帖主 persona 由调用方并入，帖主行不在本表）。
     *
     * <p>实现约定同 {@link #findAuthorPersonaInThread}：直读列、NULL 列不派生 legacy；
     * 头像 key 不在目录内的残缺行跳过，绝不抛错打断发评论。
     */
    java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> findThreadPersonas(PublicId contentId);
}
