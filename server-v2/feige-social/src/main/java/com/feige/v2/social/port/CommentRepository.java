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

    CursorPage<Comment> byAuthor(PublicId authorId, long tenantId, String cursor, int limit);

    long countOf(PublicId contentId);

    /**
     * 按内容批量取评论 ID，供内容删除/策略重算时清理读模型。
     *
     * <p>实现方必须限制批次大小，不能全表扫描。
     */
    List<Comment> recentOf(PublicId contentId, int limit);
}
