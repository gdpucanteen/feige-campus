package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.rest.commerce.ListingDisclosureView;
import com.feige.v2.web.security.AdminPermissionInterceptor;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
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
    private final SecondhandListingCommentApplicationService comments;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final AdminAuditService adminAudit;
    private final UnitOfWork unitOfWork;

    /** 契约 {@code Limit.maximum}。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 详情抽屉内嵌留言的默认/上限条数（详情不是分页列表，首屏给够看即可）。 */
    private static final int DEFAULT_DETAIL_COMMENTS = 20;

    public V2AdminSecondhandReviewController(SecondhandListingReviewApplicationService reviews,
                                             SecondhandListingCommentApplicationService comments,
                                             com.feige.v2.content.port.AuthorQueryPort authors,
                                             AdminAuditService adminAudit, UnitOfWork unitOfWork) {
        this.reviews = Objects.requireNonNull(reviews, "reviews");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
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
        var sla = reviews.reviewSla(admin.tenantId());
        return new ListingPageView(page.items().stream().map(listing -> viewOf(listing, sla)).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 管理端商品详情（契约 {@code adminSecondhandListingDetail}，2026-11-07）：
     * 单条商品全字段 + 当前仍挂着的留言（首屏 20 条，可带 {@code commentCursor} 续读）。
     *
     * <p>此前管理端只有队列（只能按状态翻页看列表行），时间线里点开一件商品没有任何
     * 读端点可走——本端点补齐"商品详情 + 留言治理入口"这一环。跨校 404（不确认存在性），
     * 已下架/已驳回/已售商品一并可读（管理员回看需要）。
     */
    @GetMapping("/listings/{id}")
    public ListingDetailView detail(@PathVariable String id,
                                    @RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "" + DEFAULT_DETAIL_COMMENTS) int limit,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("留言分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        String commentCursor = cursor == null || cursor.isBlank() ? null : cursor;
        if (commentCursor != null && !PublicId.isValid(commentCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("留言游标必须是合法的资源 ID");
        }
        PublicId listingId = requireId(id);
        SecondhandListing listing = reviews.detail(admin, listingId);
        CursorPage<SecondhandListingComment> page = comments.adminList(admin, listingId, commentCursor, limit);
        var lowPriceReview = reviews.lowPriceReview(admin, listing).map(LowPriceReviewView::of).orElse(null);
        var duplicatePhotos = commentCursor == null && AdminPermissionInterceptor.hasPermission(request, "media.review")
                ? DuplicatePhotoReviewView.of(reviews.duplicatePhotoReview(admin, listing)) : null;
        return new ListingDetailView(viewOf(listing),
                page.items().stream().map(this::commentViewOf).toList(),
                page.nextCursor(), page.hasMore(), ListingDisclosureView.of(listing.categoryDisclosure()),
                duplicatePhotos, lowPriceReview);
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
        if (decision == SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN) {
            throw ErrorCode.VALIDATION_FAILED.of("违规下架请走 POST /listings/{id}/takedown");
        }
        SecondhandListing after = reviews.review(admin, new SecondhandListingReviewApplicationService.ReviewCommand(
                admin.tenantId(), listingId, decision, body.reason().trim()));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW,
                "secondhand_listing", listingId, body.reason().trim(), listingId.value(),
                "state=REVIEWING", "state=" + after.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(after);
    }

    /** 管理员下架在售、锁定或系统到期隐藏的商品。 */
    @PostMapping("/listings/{id}/takedown")
    public ListingView takedown(@PathVariable String id, @RequestBody @Valid TakedownRequest body,
                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("违规下架必须携带 Idempotency-Key 头");
        }
        PublicId listingId = requireId(id);
        String reason = body.reason().strip();
        SecondhandListing after = unitOfWork.inTransaction(() -> {
            var result = reviews.adminDelist(admin, new SecondhandListingReviewApplicationService.AdminDelistCommand(
                    admin.tenantId(), listingId, reason, body.expectedVersion()), key);
            String afterSummary = "state=REMOVED,takedownAt=" + result.listing().takedownAt();
            adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW,
                    "secondhand_listing", listingId, reason, listingId.value(),
                    result.replayed() ? "state=REMOVED" : "state=" + result.previousState(),
                    result.replayed() ? afterSummary + ",outcome=REPLAYED" : afterSummary,
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return result.listing();
        });
        return viewOf(after);
    }

    /**
     * 人工排序位写入（P2-3，V153）：管理端把在售商品拖成的先后顺序落库，
     * 浏览列表按 {@code sort=CURATED} 读同一份顺序。
     *
     * <p>为什么是"整批有序 ID"而不是"把 A 挪到 B 前面"：拖拽在客户端得到的就是一串最终次序，
     * 换成相对移动需要服务端复算并处理并发插入，反而更容易出现两条商品抢同一个位次。
     * 服务端只认次序、位次由它自己按步长生成（留缝，便于后续单点插入）。
     *
     * <p>只影响在售商品：已下架/已售出的不会因这次排序被改（写入行数可能小于入参个数），
     * 契约把两个数字都回给前端，让管理端能如实提示"其中 N 条已不可编排"。
     */
    @PostMapping("/listings/order")
    public ListingOrderView orderListings(@RequestBody @Valid ListingOrderRequest body,
                                          HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (body.orderedIds().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("人工排序至少要包含一条商品");
        }
        java.util.List<PublicId> ordered = new java.util.ArrayList<>(body.orderedIds().size());
        for (String raw : body.orderedIds()) {
            if (raw == null || !PublicId.isValid(raw)) {
                throw ErrorCode.VALIDATION_FAILED.of("排序列表里存在非法商品 ID: " + raw);
            }
            ordered.add(PublicId.parse(raw));
        }
        int written = reviews.promoteOrder(admin.tenantId(), ordered);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LISTING_REVIEW,
                "secondhand_listing", ordered.get(0), body.reason().trim(), ordered.get(0).value(),
                "rank=batch", "rank=" + ordered.size(), V2AdminRequests.clientIp(request),
                TraceIdFilter.of(request));
        return new ListingOrderView(ordered.size(), written, ordered.get(0).value());
    }

    /** 人工排序结果（P2-3）：requested 为提交条数，applied 为实际落位条数（差额=已不在售）。 */
    public record ListingOrderView(int requested, int applied, String firstListingId) {
    }

    /** 排序入参：order 即最终次序；reason 进审计（4~200 字，与其它管理写路径同一口径）。
     *  orderedIds 用 {@code @NotEmpty}：{@code @NotBlank} 只适用于 String，标在 List 上会让
     *  Hibernate Validator 在首个请求上直接抛 UnexpectedTypeException（HV000030）——
     *  2026-11-27 staging 冒烟首次真实调用时端到端暴露：排序接口恒 500、功能从未可用。 */
    public record ListingOrderRequest(@NotEmpty @Size(min = 1, max = 200) java.util.List<String> orderedIds,
                                      @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /**
     * 佣金对账列表（V2 PM 审查 C 新增）：按租户拉全部费用快照，倒序（最新订单在前）。
     *
     * <p>只读本端点：费用事实由下单/降价写路径产生，管理端不提供改写。
     * 汇总字段 {@code platformRevenueTotalMinor} 是该租户全部快照的平台收入合计（不分页），
     * 与列表同谓词；运营对账时一眼看到总盘，再翻页看明细。
     */
    @GetMapping("/fee-snapshots")
    public FeeSnapshotPageView feeSnapshots(@RequestParam(required = false) String cursor,
                                             @RequestParam(defaultValue = "20") int limit,
                                             HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
        PublicId cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            if (!PublicId.isValid(cursor)) {
                throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
            }
            cursorId = PublicId.parse(cursor);
        }
        CursorPage<SecondhandFeeSnapshot> page = reviews.feeSnapshotPage(admin.tenantId(), cursorId, limit);
        long total = reviews.feeSnapshotPlatformRevenueTotal(admin.tenantId());
        List<FeeSnapshotView> items = page.items().stream().map(FeeSnapshotView::of).toList();
        return new FeeSnapshotPageView(items, page.nextCursor(), page.hasMore(), total);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code SecondhandListingListResponse}（游标三件套）。 */
    public record ListingPageView(List<ListingView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code SecondhandListing}（管理端形状：seller 恒为真实作者快照，匿名不掩码）。 */
    public record ListingView(String id, SellerView seller, Boolean anonymous, String title, String description,
                              String conditionLevel, Long priceAmountMinor, String currency, String category,
                              String contactPolicy, List<String> mediaIds, String state, String tenantId,
                              Long viewCount, Instant createdAt, Instant updatedAt,
                              Long originalPriceMinor, String tradeMode, String tradeLocation, Integer weightGrams,
                              Boolean escrowSupported, Integer reviewSlaHours, Instant reviewDueAt,
                              Boolean reviewOverdue, Instant soldOfflineAt, Instant saleExpiredAt,
                              Instant takedownAt, Long version) {
    }

    /** 契约 {@code AuthorSnapshotPublic} 的可交付子集（与 V2ListingController 同口径）。 */
    public record SellerView(String authorId, String handle, String verification,
                             String anonymousName, String anonymousAvatar, Boolean anonymous) {
    }

    /** 契约 {@code AdminSecondhandListingDetailResponse}（商品 + 留言首屏）。 */
    public record ListingDetailView(ListingView listing, List<AdminCommentView> comments,
                                    String commentsNextCursor, boolean commentsHasMore,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) ListingDisclosureView disclosure,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) DuplicatePhotoReviewView duplicatePhotoReview,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) LowPriceReviewView lowPriceReview) {
    }

    public record LowPriceReviewView(long priceAmountMinor, long thresholdMinor, String currency,
                                     boolean lowPriceMatched, List<String> matchedPhrases) {
        static LowPriceReviewView of(SecondhandListingReviewApplicationService.LowPriceReviewSignal signal) {
            return new LowPriceReviewView(signal.priceAmountMinor(), signal.thresholdMinor(),
                    com.feige.v2.kernel.money.Money.CNY,
                    signal.lowPriceMatched(), signal.matchedPhrases());
        }
    }

    public record DuplicatePhotoReviewView(int windowHours, int sampleLimit, int examinedCount, boolean truncated,
                                           boolean subjectComparable, int unverifiedCount, int matchedCount,
                                           List<DuplicatePhotoMatchView> matches) {
        static DuplicatePhotoReviewView of(SecondhandListingReviewApplicationService.DuplicatePhotoReview review) {
            if (review == null) return null;
            return new DuplicatePhotoReviewView(review.windowHours(), review.sampleLimit(), review.examinedCount(),
                    review.truncated(), review.subjectComparable(), review.unverifiedCount(), review.matchedCount(),
                    review.matches().stream().map(row -> new DuplicatePhotoMatchView(row.listingId().value(),
                            row.title(), row.createdAt())).toList());
        }
    }

    public record DuplicatePhotoMatchView(String listingId, String title, Instant createdAt) {
    }

    /** 契约 {@code AdminSecondhandCommentView}（管理端读真实作者，匿名不掩码）。 */
    public record AdminCommentView(String id, String authorId, String body, Boolean anonymous,
                                   String verification, String state, Instant createdAt) {
    }

    /** 契约 {@code SecondhandListingReviewRequest}。 */
    public record ReviewRequest(@NotBlank @Size(min = 4, max = 200) String reason,
                                @NotNull Decision decision) {

        public enum Decision {
            APPROVE, REJECT
        }
    }

    /** 契约 {@code SecondhandListingTakedownRequest}（V2 PM 审查 C 新增）。 */
    public record TakedownRequest(@NotBlank @Size(min = 4, max = 200) String reason, @Positive Long expectedVersion) {
    }

    /** 契约 {@code AdminSecondhandFeeSnapshotListResponse}（V2 PM 审查 C 新增）。 */
    public record FeeSnapshotPageView(List<FeeSnapshotView> items, String nextCursor, boolean hasMore,
                                      long platformRevenueTotalMinor) {
    }

    /** 契约 {@code AdminSecondhandFeeSnapshot}（V2 PM 审查 C 新增）。 */
    public record FeeSnapshotView(String orderId, Long itemAmountMinor, Long buyerServiceFeeMinor,
                                  Long sellerCommissionMinor, Long buyerTotalMinor, Long sellerNetMinor,
                                  Long platformRevenueMinor, String currency, Instant createdAt,
                                  long subsidyDiscountMinor, String subsidyCampaignKey, long subsidySettingsRevision,
                                  ChannelFeeEstimateView channelFeeEstimate) {
        static FeeSnapshotView of(SecondhandFeeSnapshot s) {
            var estimate = s.channelFeeEstimate();
            var channelFee = estimate == null ? null : ChannelFeeEstimateView.of(s.itemAmount().currency(), estimate);
            return new FeeSnapshotView(s.orderId().value(), s.itemAmount().minor(),
                    s.buyerServiceFee().minor(), s.sellerCommission().minor(),
                    s.buyerTotal().minor(), s.sellerNet().minor(),
                    s.platformRevenue().minor(), s.itemAmount().currency(), s.createdAt(), s.subsidyDiscount().minor(),
                    s.subsidyCampaignKey(), s.subsidySettingsRevision(), channelFee);
        }
    }

    public record ChannelFeeEstimateView(String channel, long settingsVersion, String currency, long costMinor,
                                         long buyerShareMinor, long sellerShareMinor, long platformShareMinor,
                                         long buyerChargeMinor, long sellerReceivesMinor, long platformMarginMinor) {
        static ChannelFeeEstimateView of(String currency,
                com.feige.v2.commerce.domain.policy.SecondhandChannelFeeEstimate estimate) {
            var amounts = estimate.amounts();
            return new ChannelFeeEstimateView(estimate.rule().channel(), estimate.settingsVersion(), currency,
                    amounts.channelCost().minor(), amounts.shares().buyer().minor(), amounts.shares().seller().minor(),
                    amounts.shares().platform().minor(), amounts.buyerCharge().minor(),
                    amounts.sellerReceives().minor(), amounts.platformMargin().minor());
        }
    }

    // ------------------------------------------------------------------ 内部

    private ListingView viewOf(SecondhandListing listing) {
        return viewOf(listing, null);
    }

    private ListingView viewOf(SecondhandListing listing,
                               com.feige.v2.commerce.application.SecondhandListingReviewApplicationService.ReviewSlaSnapshot sla) {
        Integer slaHours = sla == null || listing.state() != SecondhandListing.State.REVIEWING
                ? null : sla.reviewSlaHours();
        Instant dueAt = slaHours == null ? null : listing.createdAt().plusSeconds(slaHours.longValue() * 3600);
        Boolean overdue = dueAt == null ? null : !sla.now().isBefore(dueAt);
        // 枚举格出闸：闸调用内联进构造参数（与 V2AdminReadController 同形）。
        // verification 与 conditionLevel 同为可选格：值域外的存量值走省略，而不是让一行脏数据打死整页。
        SellerView sellerView = AdminStateVocabulary.requirePresent("SecondhandListing.seller",
                AdminSellerViews.from(authors, listing.sellerId(), listing.tenantId(), listing.anonymous()),
                listing.listingId());
        return new ListingView(listing.listingId().value(),
                sellerView,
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
                listing.createdAt(), listing.updatedAt(),
                // P2-3 原价（可选格）/ P2-8 交易方式（可选格，出参闸：域外存量值省略，不是打死整页）
                listing.originalPrice() == null ? null : listing.originalPrice().minor(),
                AdminStateVocabulary.emitOrOmit("SecondhandListing.tradeMode",
                        listing.tradeMode() == null ? null : listing.tradeMode().name()),
                listing.tradeLocation(), listing.weightGrams(),
                // 校园担保交易标识（V2 PM 审查 C 新增）：本平台二手交易一律走 escrow 担保资金流，
                // 恒 true；未来若开放线下当面交易可按 listing 维度关。
                Boolean.TRUE, slaHours, dueAt, overdue, listing.soldOfflineAt(), listing.saleExpiredAt(),
                listing.takedownAt(), listing.version());
    }

    private AdminCommentView commentViewOf(SecondhandListingComment comment) {
        // state 只回 PUBLISHED（仓储查询固定该谓词）；verification 是发言时的认证快照，
        // 历史行可能没有 → null 由 non_null 序列化整键省略（契约把它放在可选位）。
        // 这一层是嵌套行，不在契约"响应枚举格"的派生面内（门禁只认行 schema 的直接属性），
        // 所以这里不做 AdminStateVocabulary 闸：值来自同一枚领域枚举，词汇天然同集。
        return new AdminCommentView(comment.id().value(), comment.authorId().value(), comment.body(),
                comment.anonymous(),
                comment.verification() == null || comment.verification().verification() == null
                        ? null : comment.verification().verification().name(),
                comment.state().name(),
                comment.createdAt());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
