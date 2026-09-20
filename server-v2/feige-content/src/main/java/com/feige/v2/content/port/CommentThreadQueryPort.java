package com.feige.v2.content.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 评论线查询端口：内容侧只需要评论的"展示素材"，不拥有评论事实。
 *
 * <p>返回的是<b>未脱敏</b>的原始素材（跨上下文只经端口，且端口定义在 content 侧），
 * 脱敏由 {@code ContentOutletService} 用与正文完全相同的 {@code AccessDecision} 执行，
 * 因此评论不可能出现"正文被挡、评论漏出"。
 */
public interface CommentThreadQueryPort {

    /** 顶层评论（游标分页）。 */
    CursorPage<RawComment> topLevelOf(PublicId contentId, String cursor, int limit);

    /** 楼中楼回复（游标分页）。 */
    CursorPage<RawComment> repliesOf(PublicId rootCommentId, String cursor, int limit);

    long countOf(PublicId contentId);

    /**
     * @param authorId       真实作者 ID，仅在服务端使用；匿名评论必须同时给出 pseudonymId
     * @param anonymous      作者是否匿名发布该评论
     * @param pseudonymId    匿名时的稳定别名 ID
     * @param reportedHidden 是否已被举报联动折叠
     */
    record RawComment(PublicId commentId, PublicId contentId, PublicId authorId, String authorHandle,
                      boolean anonymous, PublicId pseudonymId, PublicId parentId, String body,
                      int replyCount, Instant createdAt, boolean reportedHidden,
                      VerificationStatus authorVerification) {

        public RawComment {
            if (authorId == null) {
                throw new IllegalArgumentException("评论必须可追溯到服务端签发的作者标识");
            }
            if (anonymous && pseudonymId == null) {
                throw new IllegalArgumentException("匿名评论必须携带稳定别名 ID");
            }
            body = body == null ? "" : body;
        }

        /** 对外可见的作者标识：匿名评论绝不返回真实 userId。 */
        public PublicId exposedAuthorId() {
            return anonymous ? pseudonymId : authorId;
        }

        public Optional<PublicId> parent() {
            return Optional.ofNullable(parentId);
        }
    }
}
