package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 评论聚合（含楼中楼）。
 *
 * <p>指向内容时<b>只存 contentId</b>：评论内容属于内容上下文的可见性事实，
 * 社交侧任何"顺手带出正文/作者状态"的写法都会在内容策略变更后读到旧口径。
 * 判定一律通过 {@code ContentAccessQueryPort} 现问现答。
 *
 * <p>安全约束与内容侧一致：不提供裸 {@code body()} getter，正文只能经
 * {@link #visibleBody(AccessDecision)} 输出；持久化走 {@link #persistedBodyForStorage()}。
 *
 * @param authorVerification 写入时固化的作者认证状态，之后作者状态变化不回写（与内容快照同规则）
 * @param rootId             顶层评论 ID（顶层评论指向自身），楼中楼按它分组
 */
public final class Comment {

    /** 状态类占位文案：与"策略拒绝"区分，读者知道这条讨论没了但不披露原文。 */
    public static final String DELETED_PLACEHOLDER = "[评论已删除]";
    public static final String FOLDED_PLACEHOLDER = "[评论因举报暂时折叠]";

    private final PublicId id;
    private final PublicId contentId;
    private final long tenantId;
    private final PublicId authorId;
    private final boolean anonymous;
    private final PublicId pseudonymId;
    private final VerificationStatus authorVerification;
    private final PublicId parentId;
    private final PublicId rootId;
    private final Instant createdAt;

    private String body;
    private CommentStatus status;
    private Instant updatedAt;
    private Instant deletedAt;
    private int replyCount;
    private long lockVersion;

    private Comment(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                    PublicId pseudonymId, VerificationStatus authorVerification, PublicId parentId,
                    PublicId rootId, String body, CommentStatus status, Instant createdAt, Instant updatedAt,
                    Instant deletedAt, int replyCount, long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.contentId = Objects.requireNonNull(contentId, "contentId");
        this.authorId = Objects.requireNonNull(authorId, "authorId");
        this.authorVerification = Objects.requireNonNull(authorVerification, "authorVerification");
        this.parentId = parentId;
        this.rootId = Objects.requireNonNull(rootId, "rootId");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId < 0) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "评论租户非法");
        }
        if (anonymous && pseudonymId == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "匿名评论必须由服务端签发稳定别名");
        }
        this.tenantId = tenantId;
        this.anonymous = anonymous;
        this.pseudonymId = pseudonymId;
        this.body = requireBody(body);
        this.status = Objects.requireNonNull(status, "status");
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.deletedAt = deletedAt;
        this.replyCount = Math.max(0, replyCount);
        this.lockVersion = lockVersion;
    }

    /** 顶层评论。 */
    public static Comment post(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                               PublicId pseudonymId, VerificationStatus authorVerification, String body,
                               Instant createdAt) {
        return new Comment(id, contentId, tenantId, authorId, anonymous, pseudonymId, authorVerification, null,
                id, body, CommentStatus.VISIBLE, createdAt, createdAt, null, 0, 1L);
    }

    /**
     * 楼中楼回复。
     *
     * <p>只允许两层（顶层 + 回复）：更深的嵌套会让"回复谁"在移动端不可读，
     * 也让游标分页的分片键不稳定。
     */
    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt) {
        Objects.requireNonNull(parent, "parent");
        if (parent.parentId() != null) {
            throw ErrorCode.VALIDATION_FAILED.of("楼中楼只支持两层，请回复顶层评论");
        }
        return new Comment(id, parent.contentId, parent.tenantId, authorId, anonymous, pseudonymId,
                authorVerification, parent.id, parent.rootId, body, CommentStatus.VISIBLE, createdAt, createdAt,
                null, 0, 1L);
    }

    /** 仓储重建。 */
    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, VerificationStatus authorVerification,
                                  PublicId parentId, PublicId rootId, String body, CommentStatus status,
                                  Instant createdAt, Instant updatedAt, Instant deletedAt, int replyCount,
                                  long lockVersion) {
        return new Comment(id, contentId, tenantId, authorId, anonymous, pseudonymId, authorVerification, parentId,
                rootId, body, status, createdAt, updatedAt, deletedAt, replyCount, lockVersion);
    }

    public Comment visible(Instant now) {
        transitionTo(CommentStatus.VISIBLE, now);
        return this;
    }

    /** 作者删评论是软删事实：楼中楼计数不回退，避免"删一条即可重置讨论热度"。 */
    public Comment softDelete(PublicId actorId, Instant now) {
        if (!actorId.equals(authorId)) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能删除自己的评论");
        }
        transitionTo(CommentStatus.DELETED, now);
        deletedAt = now;
        return this;
    }

    public Comment hideByModeration(Instant now) {
        transitionTo(CommentStatus.DELETED, now);
        deletedAt = now;
        return this;
    }

    /** 举报联动折叠：评论仍在（可审计、可申诉），但对普通读者不可见。 */
    public Comment hideByReport(Instant now) {
        transitionTo(CommentStatus.HIDDEN_BY_REPORT, now);
        return this;
    }

    public Comment restoreVisibility(Instant now) {
        transitionTo(CommentStatus.VISIBLE, now);
        return this;
    }

    public Comment editBody(String newBody, Instant now) {
        if (status != CommentStatus.VISIBLE) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("当前状态 " + status + " 的评论不可编辑");
        }
        this.body = requireBody(newBody);
        this.updatedAt = now;
        this.lockVersion++;
        return this;
    }

    // 刻意没有 recordReply：reply_count 由读侧按 root_id 子查询推导（JooqCommentRepository.REPLY_COUNT），
    // 父行没有任何需要持久化的状态；领域方法只会诱导调用方对父行做无谓的 CAS 写（论坛 P1-13 的 409 风暴）。

    private void transitionTo(CommentStatus target, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("评论状态不允许从 " + status + " 迁移到 " + target);
        }
        this.status = target;
        this.updatedAt = now;
        this.lockVersion++;
    }

    private static String requireBody(String body) {
        if (body == null || body.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("评论正文不能为空");
        }
        if (body.codePointCount(0, body.length()) > 1_000) {
            throw ErrorCode.VALIDATION_FAILED.of("评论正文超过 1000 字");
        }
        return body;
    }

    /**
     * 对外呈现的正文。
     *
     * <p>三层语义不能混：策略拒绝（内容闸门）→ 占位文案由决策给出；
     * 作者自删 / 举报折叠 → 状态占位文案，读者知道"这里发生过什么"但拿不到原文。
     */
    public String visibleBody(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            return decision != null && decision.excerpt() != null ? decision.excerpt()
                    : AccessDecision.MASKED_EXCERPT;
        }
        return switch (status) {
            case VISIBLE -> body;
            case DELETED -> DELETED_PLACEHOLDER;
            case HIDDEN_BY_REPORT -> FOLDED_PLACEHOLDER;
        };
    }

    public boolean readableByReaders() {
        return status.visibleToReaders();
    }

    public PublicId id() {
        return id;
    }

    public PublicId contentId() {
        return contentId;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId authorId() {
        return authorId;
    }

    public boolean anonymous() {
        return anonymous;
    }

    public PublicId pseudonymId() {
        return pseudonymId;
    }

    public VerificationStatus authorVerification() {
        return authorVerification;
    }

    public PublicId parentId() {
        return parentId;
    }

    public PublicId rootId() {
        return rootId;
    }

    public CommentStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public int replyCount() {
        return replyCount;
    }

    public long lockVersion() {
        return lockVersion;
    }

    public boolean isTopLevel() {
        return parentId == null;
    }

    /** 对外公开的作者标识：匿名评论永远是别名。 */
    public PublicId exposedAuthorId() {
        return anonymous ? pseudonymId : authorId;
    }

    public String persistedBodyForStorage() {
        return body;
    }
}
