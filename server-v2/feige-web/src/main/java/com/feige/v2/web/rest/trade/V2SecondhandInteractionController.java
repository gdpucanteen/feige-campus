package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.commerce.application.SecondhandListingWantApplicationService;
import com.feige.v2.commerce.application.SecondhandSellerSummaryApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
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
 * 二手互动面（V65/V66 批次）：想要、商品留言、卖家概览与用户橱窗
 * （契约 {@code getSecondhandWantState} / {@code wantSecondhandListing} / {@code unwantSecondhandListing} /
 * {@code listSecondhandListingComments} / {@code createSecondhandListingComment} /
 * {@code deleteSecondhandListingComment} / {@code getSecondhandSellerSummary} / {@code listUserListings}）。
 *
 * <p>风格镜像 {@code V2CommentController}：交付层只做四件事——取服务端签发的租户与身份、
 * 把契约字段绑成 DTO、调用应用服务、把领域对象翻成契约形状。可见性判定、状态门槛、
 * 作者脱敏与幂等重放全部留在应用服务里，本类不重复判断。
 *
 * <p>路径参数按契约的<b>路径模板</b> {@code {id}} 绑定（{@code ListingIdPath} 自称 {@code listingId}、
 * {@code UserIdPath} 自称 {@code id}，漂移以模板为准；URL 形态不受影响，与
 * {@code V2ListingController} 同一口径）。
 */
@RestController
@RequestMapping("/api/v2")
public class V2SecondhandInteractionController {

    private final SecondhandListingWantApplicationService wants;
    private final SecondhandListingCommentApplicationService comments;
    private final SecondhandSellerSummaryApplicationService sellerSummaries;
    private final SecondhandListingApplicationService listings;
    private final AuthorQueryPort authors;

    public V2SecondhandInteractionController(SecondhandListingWantApplicationService wants,
                                             SecondhandListingCommentApplicationService comments,
                                             SecondhandSellerSummaryApplicationService sellerSummaries,
                                             SecondhandListingApplicationService listings,
                                             AuthorQueryPort authors) {
        this.wants = Objects.requireNonNull(wants, "wants");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.sellerSummaries = Objects.requireNonNull(sellerSummaries, "sellerSummaries");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.authors = Objects.requireNonNull(authors, "authors");
    }

    // ------------------------------------------------------------------ 想要

    /** 查询当前用户的想要状态（契约 {@code GET /secondhand/listings/{id}/want}）。 */
    @GetMapping("/secondhand/listings/{id}/want")
    public WantStateView getWantState(@PathVariable String id, HttpServletRequest request) {
        return toView(wants.stateOf(V2Requests.tenant(request), requireId(id)));
    }

    /**
     * 表达"想要"（契约 {@code POST}）：幂等键必填——想要虽然是唯一键幂等的事实，
     * 但"请求到达与否"必须可由客户端区分，弱网重试不允许两次"成功"的歧义。
     * 重复想要幂等返回当前状态；对卖家本人 403、非在售 409 的判定在应用服务。
     */
    @PostMapping("/secondhand/listings/{id}/want")
    public WantStateView wantListing(@PathVariable String id, HttpServletRequest request) {
        requireIdempotencyKey(request, "想要二手商品");
        return toView(wants.want(V2Requests.tenant(request), requireId(id)));
    }

    /** 取消"想要"（契约 {@code DELETE}）：幂等，未想要时同样 200 返回当前状态。 */
    @DeleteMapping("/secondhand/listings/{id}/want")
    public WantStateView unwantListing(@PathVariable String id, HttpServletRequest request) {
        return toView(wants.unwant(V2Requests.tenant(request), requireId(id)));
    }

    // ------------------------------------------------------------------ 商品留言

    /** 商品留言列表（契约 {@code GET}）：只含未删除留言，旧→新游标分页。 */
    @GetMapping("/secondhand/listings/{id}/comments")
    public CommentListView listComments(@PathVariable String id,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        String trimmedCursor = blankToNull(cursor);
        if (trimmedCursor != null && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SecondhandListingComment> page = comments.list(actor, requireId(id), trimmedCursor, limit);
        return new CommentListView(page.items().stream().map(row -> toCommentView(row, actor)).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 发表商品留言（契约 {@code POST}，201）：幂等键必填，留言是公开事实，
     * 重复提交的"成功"必须有键可对账。
     */
    @PostMapping("/secondhand/listings/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentView createComment(@PathVariable String id,
                                     @RequestBody @Valid CommentCreateRequest body,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "发表商品留言");
        SecondhandListingComment posted = comments.post(actor, requireId(id), body.body(),
                Boolean.TRUE.equals(body.anonymous()));
        return toCommentView(posted, actor);
    }

    /** 删除自己的商品留言（契约 {@code DELETE}，204）：重复删幂等 204。 */
    @DeleteMapping("/secondhand/listing-comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(@PathVariable String id, HttpServletRequest request) {
        comments.delete(V2Requests.tenant(request), requireId(id));
    }

    // ------------------------------------------------------------------ 卖家概览与用户橱窗

    /** 卖家成交与评价概览（契约 {@code GET /secondhand/sellers/{id}/summary}）。 */
    @GetMapping("/secondhand/sellers/{id}/summary")
    public SellerSummaryView sellerSummary(@PathVariable String id, HttpServletRequest request) {
        SecondhandSellerSummaryApplicationService.SellerSummary summary =
                sellerSummaries.summaryOf(V2Requests.tenant(request), requireId(id));
        return new SellerSummaryView(summary.sellerUserId().value(), summary.soldCount(),
                summary.ratingAverage(), summary.ratingCount());
    }

    /**
     * 用户主页在售橱窗（契约 {@code GET /users/{id}/listings}）。
     *
     * <p>作者存在性与归属在这里裁决（应用服务的橱窗查询只对"同租户 + 橱窗口径"负责）：
     * 用户不存在 404；归属学校与查看者租户不等 403——存在性是可被枚举探测的事实，
     * 两种失败必须分开答。匿名商品不进橱窗是端口内固定口径，本层无开关可传。
     */
    @GetMapping("/users/{id}/listings")
    public V2ListingController.ListingPageView userListings(@PathVariable String id,
                                                            @RequestParam(required = false) String cursor,
                                                            @RequestParam(defaultValue = "20") int limit,
                                                            HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        PublicId sellerId = requireId(id);
        AuthorSnapshot author = authors.findAuthor(sellerId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在: " + sellerId));
        if (author.homeSchoolId() == null || author.homeSchoolId() != viewer.tenantId()) {
            throw ErrorCode.ACCESS_DENIED.of("用户不在当前学校: " + sellerId);
        }
        String trimmedCursor = blankToNull(cursor);
        if (trimmedCursor != null && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SecondhandListing> page = listings.showcase(viewer, sellerId,
                new SecondhandListingApplicationService.ListingPage(trimmedCursor, limit));
        java.util.Map<PublicId, Long> counts = listings.wantCountsIn(viewer.tenantId(),
                page.items().stream().map(SecondhandListing::listingId).toList());
        return new V2ListingController.ListingPageView(page.items().stream()
                .map(item -> V2ListingController.viewOf(item, viewer, counts.getOrDefault(item.listingId(), 0L),
                        authors)).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code SecondhandWantState}。 */
    public record WantStateView(String listingId, boolean wanted, long wantCount) {
    }

    /** 契约 {@code SecondhandListingCommentCreateRequest}：域内 500 码点上限，真判定在聚合。 */
    public record CommentCreateRequest(@NotBlank @Size(max = 1000) String body, Boolean anonymous) {
    }

    /** 契约 {@code SecondhandListingCommentListResponse}。 */
    public record CommentListView(List<CommentView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code SecondhandListingComment}。{@code author} 是
     * {@code AuthorSnapshotPublic} 形状（authorId/handle/verification）：匿名留言以
     * 服务端按 (作者, 学校) 生成的稳定别名出现（{@code authors.pseudonymFor} 口径），
     * 真实作者 ID 不出门；非匿名留言的 handle/verification 取作者当前快照，
     * 读不到快照时留空而不是编造。
     */
    public record CommentView(String id, String listingId, Author author, String body, boolean anonymous,
                              Instant createdAt) {
    }

    /** 契约 {@code AuthorSnapshotPublic}（与 {@code V2ListingController.SellerView} 同形状）。 */
    public record Author(String authorId, String handle, String verification) {
    }

    /** 契约 {@code SecondhandSellerSummary}。 */
    public record SellerSummaryView(String sellerUserId, long soldCount, Integer ratingAverage, long ratingCount) {
    }

    // ------------------------------------------------------------------ 映射

    private static WantStateView toView(SecondhandListingWantApplicationService.WantState state) {
        return new WantStateView(state.listingId().value(), state.wanted(), state.wantCount());
    }

    /** 留言视图：作者快照脱敏口径与商品匿名卖家一致（别名稳定、真实 ID 不出门）。 */
    private CommentView toCommentView(SecondhandListingComment row, ActiveTenant viewer) {
        boolean masked = row.anonymous() && viewer != null && !row.authorId().equals(viewer.actorId())
                && !viewer.role().administrative();
        Author author = masked
                ? new Author(authors.pseudonymFor(row.authorId(), row.tenantId()).value(), null, "VERIFIED")
                : nonMaskedAuthor(row.authorId());
        return new CommentView(row.id().value(), row.listingId().value(), author, row.body(), row.anonymous(),
                row.createdAt());
    }

    /** 非匿名作者：真实 authorId + 身份侧展示事实（读不到快照的键留空，不编造"多半已认证"）。 */
    private Author nonMaskedAuthor(PublicId authorId) {
        return authors.findAuthor(authorId)
                .map(snapshot -> new Author(authorId.value(), snapshot.handle(),
                        snapshot.verification() == null ? null : snapshot.verification().name()))
                .orElseGet(() -> new Author(authorId.value(), null, null));
    }

    // ------------------------------------------------------------------ 私有

    private static void requireIdempotencyKey(HttpServletRequest request, String action) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key 头");
        }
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
}
