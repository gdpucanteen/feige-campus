package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手商品审核的交付面（契约 {@code GET /api/v2/admin/secondhand/listings}、
 * {@code POST /api/v2/admin/secondhand/listings/{id}/review}，V43）。
 *
 * <p>本类只做四件事：管理员身份、契约 DTO、调用审核应用服务、把领域对象翻成契约形状。
 * 状态机、恰好一次、审核记录与审计全部在应用服务与聚合里——交付层复述一份判定就漏一份。
 * 队列默认 REVIEWING；行形状与 C 端商品视图同构（复用 V2ListingController 的映射语义，
 * 管理员视角永远读真实卖家，匿名商品不掩码——执行文档 §1.1 后台实名追溯口径）。
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public class V2AdminSecondhandReviewController {

    private final SecondhandListingReviewApplicationService reviews;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final AdminAuditService adminAudit;

    /** 契约 {@code Limit.maximum}。 */
    private static final int MAX_PAGE_SIZE = 100;

    public V2AdminSecondhandReviewController(SecondhandListingReviewApplicationService reviews,
                                             com.feige.v2.content.port.AuthorQueryPort authors,
                                             AdminAuditService adminAudit) {
        this.reviews = Objects.requireNonNull(reviews, "reviews");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    @GetMapping("/listings")
    public ListingPageView queue(@RequestParam(required = false) String cursor,
                                 @RequestParam(defaultValue = "20") int limit,
                                 @RequestParam(defaultValue = "REVIEWING") String state,
                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        // 入参闸：域外状态 400（词表收口），缺省 REVIEWING 在契约层表达
        String normalized = AdminStateVocabulary.requireState("secondhand_listing", state);
        SecondhandListing.State stateFilter = SecondhandListing.State.valueOf(
                (normalized == null ? "REVIEWING" : normalized));
        if (cursor != null && !cursor.isBlank() && !PublicId.isValid(cursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        // 契约 Limit 的 1~100 是闸而不是建议：不钳的话 ?limit=99999 会把整队列一次拉进内存
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        CursorPage<SecondhandListing> page = reviews.queue(admin.tenantId(), stateFilter,
                cursor == null || cursor.isBlank() ? null : cursor, limit);
        return new ListingPageView(page.items().stream().map(this::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    @PostMapping("/listings/{id}/review")
    public ListingView review(@PathVariable String id, @RequestBody @Valid ReviewRequest body,
                              HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("审核决策必须携带 Idempotency-Key 头");
        }
        PublicId listingId = requireId(id);
        var decision = SecondhandListingReviewRepository.ReviewRecord.Decision.valueOf(body.decision().name());
        SecondhandListing after = reviews.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                admin.tenantId(), listingId, decision, body.reason().trim()));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW,
                "secondhand_listing", listingId, body.reason().trim(), listingId.value(),
                "state=REVIEWING", "state=" + after.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(after);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code SecondhandListingListResponse}（游标三件套）。 */
    public record ListingPageView(List<ListingView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code SecondhandListing}（管理端形状：seller 恒为真实作者快照，匿名不掩码）。 */
    public record ListingView(String id, SellerView seller, Boolean anonymous, String title, String description,
                              String conditionLevel, Long priceAmountMinor, String currency, String category,
                              String contactPolicy, List<String> mediaIds, String state, String tenantId,
                              Long viewCount, Instant createdAt, Instant updatedAt) {
    }

    /** 契约 {@code AuthorSnapshotPublic} 的可交付子集（与 V2ListingController 同口径）。 */
    public record SellerView(String authorId, String handle, String verification) {

        static SellerView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId sellerId) {
            // verification 是**可选格**：身份侧读不到该账号行、或读不到认证态时，整键缺席（不是 null，
            // 更不是 500）。契约把 AuthorSnapshotPublic 的 required 收窄到只剩 authorId，正是为了不让
            // "这一格没说"反过来把整页审核队列打死——fail-closed 只对必发格成立。
            return authors.findAuthor(sellerId)
                    .map(snapshot -> new SellerView(sellerId.value(), snapshot.handle(),
                            AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification",
                                    snapshot.verification() == null ? null : snapshot.verification().name())))
                    // 缺席分支同样过闸（emitOrOmit(null) 仍返回 null）：闸是这一枚格的唯一出口，
                    // 契约哪天把它改回必发，require 的收口就在 AdminStateVocabulary 一处，
                    // 而不会出现"有的构造点接了闸、有的原样把值放出去"的半边状态。
                    .orElseGet(() -> new SellerView(sellerId.value(), null,
                            AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification", null)));
        }
    }

    /** 契约 {@code SecondhandListingReviewRequest}。 */
    public record ReviewRequest(@NotBlank @Size(min = 4, max = 200) String reason,
                                @NotNull Decision decision) {

        public enum Decision {
            APPROVE, REJECT
        }
    }

    // ------------------------------------------------------------------ 内部

    private ListingView viewOf(SecondhandListing listing) {
        // 枚举格出闸：闸调用内联进构造参数（与 V2AdminReadController 同形）。
        // verification 与 conditionLevel 同为可选格：值域外的存量值走省略，而不是让一行脏数据打死整页。
        SellerView sellerView = SellerView.of(authors, listing.sellerId());
        return new ListingView(listing.listingId().value(),
                new SellerView(sellerView.authorId(), sellerView.handle(),
                        AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification",
                                sellerView.verification())),
                listing.anonymous(),
                listing.title(), listing.description(),
                AdminStateVocabulary.emitOrOmit("SecondhandListing.conditionLevel",
                        listing.conditionLevel().name()),
                listing.price().minor(), listing.price().currency(), listing.category(),
                AdminStateVocabulary.emitOrOmit("SecondhandListing.contactPolicy",
                        listing.contactPolicy().name()),
                listing.mediaIds().isEmpty() ? null : listing.mediaIds().stream().map(PublicId::value).toList(),
                AdminStateVocabulary.requireEmitted("SecondhandListing.state",
                        listing.state().name(), listing.listingId()),
                V2Wire.tenant(listing.tenantId()), listing.viewCount(),
                listing.createdAt(), listing.updatedAt());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
