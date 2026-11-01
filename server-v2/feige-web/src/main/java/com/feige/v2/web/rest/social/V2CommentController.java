package com.feige.v2.web.rest.social;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 评论与楼中楼（契约 {@code listComments} / {@code listCommentReplies} / {@code createComment} /
 * {@code createCommentReply} / {@code deleteComment}）。
 *
 * <p>交付层只做三件事：把已验签的 {@link ActiveTenant} 与服务端身份快照组装成
 * {@link SocialCommandContext} / {@link ViewerAccess}、把契约声明的字段绑成 DTO、把领域视图翻成
 * 契约形状。<b>可见性、匿名别名、内容是否已删除、幂等重放全部在
 * {@link CommentApplicationService} 内裁决</b>——本类不判断"这条评论能不能出现"，也不对领域已经过滤过的
 * 结果再过滤一遍（评论区正是"绕过闸门探测内容是否存在"的高发面，重复实现一份判定只会漏）。
 *
 * <p><b>策略版本口径</b>：{@code ViewerAccess.policyVersion} 与 {@code SocialCommandContext.policyVersion}
 * 一律取 {@link StudentVerificationApplicationService#snapshotFor} 返回的
 * {@code VerificationSnapshot.policyVersion()}。它与内容侧 {@code ContentAccessPolicy.policyOf(tenantId)}
 * 读的是同一张 {@code school_access_policy} 的同一行（分别经 identity 与 content 各自的端口实现），
 * 因此两侧判定版本一致；选它而不是再发起一次解析，是因为同一次读取同时给出认证状态、认证学校与策略版本，
 * 不会出现"认证状态新鲜、策略版本陈旧"的混搭视图。
 *
 * <p>契约里 {@code Comment.author.verification} 一处的处理见 {@link #toView}：
 * 领域视图不披露作者认证状态，交付层不编造这个值。评论配图（{@code mediaIds}）由
 * 聚合经媒体闸（{@code CommentMediaPort}）校验后持久化，交付层只翻译形状。
 */
@RestController
@RequestMapping("/api/v2")
public class V2CommentController {

    private final CommentApplicationService comments;
    private final StudentVerificationApplicationService profiles;

    public V2CommentController(CommentApplicationService comments, StudentVerificationApplicationService profiles) {
        this.comments = comments;
        this.profiles = profiles;
    }

    // ------------------------------------------------------------------ 读：评论线

    /**
     * 一级评论列表（游标分页）。
     *
     * <p>无权读取该内容的读者得到的是空页（领域侧 {@code CursorPage.empty()}，不带游标），
     * 本类不改写成 403：游标本身是被保护的信息，"空且没有下一页"是唯一诚实的答复。
     */
    @GetMapping("/contents/{id}/comments")
    public CommentListView listComments(@PathVariable String id,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        @RequestParam(defaultValue = "NEWEST") CommentSort sort,
                                        HttpServletRequest request) {
        // HOTTEST = 回复数降序、id 收尾（论坛审查 Phase 2 落地，替代此前的
        // CAPABILITY_NOT_CONFIGURED 503）；游标恒为末位 id，热评随回复数变化可能轻微重排，
        // 客户端按 id 去重（楼中楼同口径）。
        CursorPage<CommentApplicationService.CommentView> page =
                comments.thread(viewer(request), requireId(id), blankToNull(cursor), limit,
                        sort == CommentSort.HOTTEST);
        return new CommentListView(page.items().stream().map(row -> toView(row, null)).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 读：楼中楼

    /**
     * 楼中楼回复列表（游标分页，契约 {@code listCommentReplies}）。
     *
     * <p>路径 {@code {id}} 是父评论；内容 ID 由领域侧反查（见
     * {@link CommentApplicationService#replies(ViewerAccess, PublicId, String, int)}），
     * 可见性口径与 {@link #listComments} 完全一致：无权读者得到空页而不是 403。
     */
    @GetMapping("/comments/{id}/replies")
    public CommentListView listCommentReplies(@PathVariable String id,
                                              @RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              HttpServletRequest request) {
        CursorPage<CommentApplicationService.CommentView> page =
                comments.replies(viewer(request), requireId(id), blankToNull(cursor), limit);
        return new CommentListView(page.items().stream().map(row -> toView(row, null)).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 写：发言

    @PostMapping("/contents/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentView createComment(@PathVariable String id,
                                     @RequestBody @Valid CommentCreateRequest body,
                                     HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        CommentApplicationService.CommentView posted =
                comments.post(ctx, requireId(id), body.body(), Boolean.TRUE.equals(body.anonymous()),
                        body.mediaIds());
        return toView(posted, ctx.verification());
    }

    /**
     * 楼中楼回复。路径 {@code {id}} 就是父评论，内容 ID 由领域侧从父评论事实反查
     * （见 {@code CommentApplicationService#replyTo}）；请求体的 {@code replyToCommentId} 是契约给的
     * 冗余入口，只允许与路径一致——否则"回复挂在 A 下、父评论在 B 下"就有伪造面。
     */
    @PostMapping("/comments/{id}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentView createCommentReply(@PathVariable String id,
                                          @RequestBody @Valid CommentReplyRequest body,
                                          HttpServletRequest request) {
        PublicId parentCommentId = requireId(id);
        if (body.replyToCommentId() != null && !body.replyToCommentId().equals(parentCommentId)) {
            throw ErrorCode.VALIDATION_FAILED.of("replyToCommentId 必须与路径中的父评论 ID 一致");
        }
        SocialCommandContext ctx = commandContext(request);
        CommentApplicationService.CommentView posted =
                comments.replyTo(ctx, parentCommentId, body.body(), Boolean.TRUE.equals(body.anonymous()),
                        body.mediaIds());
        return toView(posted, ctx.verification());
    }

    // ------------------------------------------------------------------ 写：治理（本人）

    /**
     * 删除自己的评论（契约 {@code deleteComment}）：软删事实，读者侧只见"评论已删除"占位。
     * 作者重复删除幂等收口 204（与撤回表态同口径）；版主治理走 admin 内容治理通道。
     */
    @DeleteMapping("/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(@PathVariable String id, HttpServletRequest request) {
        comments.delete(commandContext(request), requireId(id));
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code CommentCreateRequest}：{@code body} 必填，未声明的字段由 fail-on-unknown-properties 拒收。 */
    public record CommentCreateRequest(@NotBlank @Size(max = 5000) String body,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       Boolean anonymous) {
    }

    /** 契约 {@code CommentReplyRequest}。 */
    public record CommentReplyRequest(@NotBlank @Size(max = 5000) String body,
                                      PublicId replyToCommentId,
                                      @Size(max = 9) List<PublicId> mediaIds,
                                      Boolean anonymous) {
    }

    /** 契约 {@code CommentListResponse}。 */
    public record CommentListView(List<CommentView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code Comment}。字段集与 {@code additionalProperties: false} 严格对齐：
     * {@code reactionCount} / {@code anonymous} / {@code replyToAuthor} 在领域视图里
     * 没有对应事实，一律不出现在响应里（应用配置 {@code default-property-inclusion: non_null} 会省略 null），
     * 而不是填一个看起来合理的值。{@code mediaIds} 由聚合事实给出（空表省略）；
     * {@code replyAuthors} 只在一级评论列表由领域侧填充（见
     * {@code CommentApplicationService#replyAuthorsPreview}），单条/回复路径自然缺席。
     */
    public record CommentView(String id, String contentId, String parentId, String rootCommentId, Author author,
                              String body, List<String> mediaIds, String state, long replyCount,
                              List<Author> replyAuthors, Instant createdAt, Boolean ownedByViewer) {
    }

    /**
     * 契约 {@code AuthorSnapshotPublic}。
     *
     * <p>{@code authorId} 永远是领域侧给出的<b>对外标识</b>：匿名或被策略脱敏时它是稳定别名，
     * 真实用户 ID 不会经过本类。{@code verification} 只有发言路径能填——那时作者就是当前操作者，
     * 认证状态由 {@link SocialCommandContext#verification()} 给出并已冻结进评论事实；
     * 读取路径的领域视图（{@code CommentApplicationService.CommentView}）不携带作者认证状态，
     * 留空比按"多半已认证"猜一个值安全。{@code anonymous} 与 {@code masked} 的区分同理：
     * 视图把两种脱敏原因合并成一个 {@code maskedAuthor}，因此只回 {@code masked}。
     */
    public record Author(String authorId, String handle, String verification, boolean masked,
                         Boolean anonymous, String anonymousName, String anonymousAvatar) {
    }

    /** 契约 {@code Comment.sort} 查询参数（{@code ContentListResponse} 同款口径）。 */
    public enum CommentSort {
        HOTTEST, NEWEST
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 写命令上下文：认证状态与服务端签发的租户来自快照，幂等键取契约要求的 {@code Idempotency-Key} 头。
     *
     * <p>缺头直接 400：{@link SocialCommandContext} 对幂等键做非空校验，而社交写路径的"重放 vs 二次执行"
     * 完全靠它区分，放一个 null 进去只会在领域深处抛出无法定位的 {@code NullPointerException}。
     */
    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("发表内容互动必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    /** 读路径的读者快照：与写命令同源，认证状态与策略版本都由服务端解析，客户端字段不参与。 */
    private ViewerAccess viewer(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope());
    }

    private static CommentView toView(CommentApplicationService.CommentView row, VerificationStatus authorVerification) {
        // 被策略整条丢弃的评论没有对外标识（denied 视图里 exposedAuthorId/authorHandle 均为 null）：
        // 此时不输出 author 对象，而不是输出一个只剩 masked=true 的空壳。
        Author author = row.exposedAuthorId() == null && row.authorHandle() == null ? null
                : new Author(text(row.exposedAuthorId()), row.authorHandle(),
                        authorVerification == null ? null : authorVerification.name(), row.maskedAuthor(),
                        row.authorPersona() == null ? null : Boolean.TRUE,
                        row.authorPersona() == null ? null : row.authorPersona().alias(),
                        row.authorPersona() == null ? null : row.authorPersona().avatarKey());
        // 回复者预览与评论作者同一领域口径（别名/脱敏已在应用服务裁决），交付层只翻译形状；
        // 读取路径没有认证事实，verification 一律不填。
        List<Author> replyAuthors = row.replyAuthors() == null ? null : row.replyAuthors().stream()
                .map(reply -> new Author(text(reply.authorId()), reply.handle(), null, reply.masked(),
                        reply.persona() == null ? null : Boolean.TRUE,
                        reply.persona() == null ? null : reply.persona().alias(),
                        reply.persona() == null ? null : reply.persona().avatarKey()))
                .toList();
        List<String> mediaIds = row.mediaIds() == null || row.mediaIds().isEmpty() ? null
                : row.mediaIds().stream().map(PublicId::value).toList();
        return new CommentView(text(row.commentId()), text(row.contentId()), text(row.parentId()),
                text(row.rootId()), author, row.body(), mediaIds, stateOf(row.status()), row.replyCount(),
                replyAuthors, row.createdAt(), row.ownedByViewer());
    }

    /**
     * 领域评论状态 → 契约 {@code ContentState}（枚举已冻结，取值 [PENDING_REVIEW, PUBLISHED, FOLDED,
     * REMOVED, DELETED]）。评论聚合没有"待审核/已移除"这两态，映射是单射且穷尽：
     * 举报折叠对应 {@code FOLDED}（原文保留、仅收口可见性），软删除对应 {@code DELETED}。
     */
    private static String stateOf(CommentStatus status) {
        return switch (status) {
            case VISIBLE -> "PUBLISHED";
            case HIDDEN_BY_REPORT -> "FOLDED";
            case DELETED -> "DELETED";
        };
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    private static String text(PublicId id) {
        return id == null ? null : id.value();
    }
}
