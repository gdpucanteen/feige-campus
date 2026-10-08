package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手商品的交付面（契约 {@code createSecondhandListing} / {@code getSecondhandListing} /
 * {@code listSecondhandListings}）。
 *
 * <p>本类只做四件事：取服务端签发的租户与身份、把契约字段绑成 DTO、调用
 * {@link SecondhandListingApplicationService}、把领域对象翻成契约形状。可见性判定、幂等重放、
 * 状态机与租户隔离全部留在应用服务里——交付层复述一份判定就会漏一份。
 *
 * <h2>契约与领域的词汇差（映射集中在类底部）</h2>
 * <ul>
 *   <li>{@code seller}：契约是 {@code AuthorSnapshotPublic}（authorId/handle/verification），
 *       但交易域的商品聚合<b>只持有卖家 ID</b>，V18 也没有把昵称/认证状态抄进商品行（那是身份上下文的事实，
 *       抄过来就是第二真源）。因此响应里只有 {@code authorId}，{@code handle} 与
 *       {@code verification} 一律省略——{@code default-property-inclusion: non_null} 让键都不出现，
 *       而不是填一个"多半已认证"。补全需要给交易域加一个作者快照查询端口，见交付报告；</li>
 *   <li>{@code contactPolicy}：契约只在<b>请求</b>里出现、响应里没有这一字段，所以它落库但不回显。
 *       这不是遗漏：联系方式披露口径是服务端判定用的隐私事实，客户端不需要读回它；</li>
 *   <li>{@code viewCount}：来自 V18 新列，当前恒为 0——浏览计数由读路径批量推进（见列注释），
 *       V2 还没有那条计数管道。这里如实返回 0 而不是省略，因为它是"存在且确实为零"的事实。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/secondhand/listings")
public class V2ListingController {

    private final SecondhandListingApplicationService listings;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    /** 想要状态用例（V65）：详情/PATCH 的单条 wantCount 出口（列表路径走批量端口，避免 N+1）。 */
    private final com.feige.v2.commerce.application.SecondhandListingWantApplicationService wants;

    public V2ListingController(SecondhandListingApplicationService listings,
                               com.feige.v2.content.port.AuthorQueryPort authors,
                               com.feige.v2.commerce.application.SecondhandListingWantApplicationService wants) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.wants = Objects.requireNonNull(wants, "wants");
    }

    /**
     * 发布二手商品（契约 {@code POST /api/v2/secondhand/listings}，201）。
     *
     * <p>缺 {@code Idempotency-Key} 直接 400：一次弱网重试产生两条在架商品，
     * 买家会在列表里看到同一件东西出现两次，而卖家无法解释。
     * 认证与额度准入在应用服务内判定（未认证 35xxx、超额 QUOTA_EXCEEDED），交付层不复制规则。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ListingView createListing(@RequestBody @Valid ListingCreateRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request, "发布二手商品");
        SecondhandListing published = listings.publish(actor, new SecondhandListingApplicationService.PublishListing(
                actor.tenantId(), body.title(), body.description(), conditionOf(body.conditionLevel()),
                moneyOf(body.priceAmountMinor(), body.currency()), body.category(), mediaIdsOf(body.mediaIds()),
                contactPolicyOf(body.contactPolicy()), Boolean.TRUE.equals(body.anonymous())), key);
        // 刚发布的商品不可能有"想要"事实：单查一次计数是浪费，0 是构造性事实。
        return viewOf(published, actor, 0L);
    }

    /**
     * 卖家编辑自己的在售商品（契约 {@code PATCH /api/v2/secondhand/listings/{id}}，V65 批次）。
     *
     * <p>幂等键必填（契约强制）：虽然编辑本身是条件更新，但"编辑请求没带键"与"编辑成功但响应丢失"
     * 必须在交付层就区分开。全字段 null 400（PATCH 的"不改"必须显式缺席）；owner/状态/CAS 判定
     * 全在应用服务里，本层不复制。
     */
    @PatchMapping("/{id}")
    public ListingView updateListing(@PathVariable String id,
                                     @RequestBody @Valid ListingUpdateRequest body,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request, "编辑二手商品");
        SecondhandListing updated = listings.update(actor, new SecondhandListingApplicationService.UpdateListing(
                actor.tenantId(), requireId(id), body.title(), body.description(),
                body.conditionLevel() == null ? null : conditionOf(body.conditionLevel()),
                body.priceAmountMinor(), null, body.category(), body.mediaIds() == null ? null
                        : mediaIdsOf(body.mediaIds()),
                body.contactPolicy() == null ? null : contactPolicyOf(body.contactPolicy()),
                body.anonymous()), key);
        return viewOf(updated, actor, wants.countFor(actor, updated.listingId()));
    }

    /**
     * 商品详情（契约 {@code GET /api/v2/secondhand/listings/{id}}）。
     *
     * <p>路径参数名按契约的<b>路径模板</b> {@code {id}} 绑定（{@code ListingIdPath} 自称 {@code listingId}，
     * 与模板不一致是契约自己的漂移；URL 形态不受影响）。
     */
    @GetMapping("/{id}")
    public ListingView getListing(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        SecondhandListing listing = listings.detail(actor, requireId(id));
        // 可见性已由 detail 裁决，wantCount 是公开计数事实，单查即可（不经 stateOf 再走一遍 detail）。
        return viewOf(listing, actor, wants.countFor(actor, listing.listingId()));
    }

    /** keyword 查询参数与契约 {@code /admin/courses} 的 keyword 同一上限。 */
    private static final int KEYWORD_MAX_LENGTH = 64;

    /** category 与契约 {@code SecondhandListing.category}（V18 列宽 32）同宽。 */
    private static final int CATEGORY_MAX_LENGTH = 32;

    /**
     * 校内在售商品列表（契约 {@code GET /api/v2/secondhand/listings}）。
     *
     * <p>候选只由领域给出：本校 + {@code ON_SALE}（{@code browse}），可见范围不是请求参数；
     * {@code keyword}/{@code category} 按标题/类目模糊匹配（不区分大小写，% 与 _ 按字面量处理，
     * 超过 64 码点 400），{@code conditionLevel}/{@code minPriceMinor}/{@code maxPriceMinor}
     * 精确/闭区间（min > max 400）。游标是商品 ID（UUIDv7）。
     */
    @GetMapping
    public ListingPageView listListings(@RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String category,
                                        @RequestParam(required = false) ConditionLevel conditionLevel,
                                        @RequestParam(required = false) Long minPriceMinor,
                                        @RequestParam(required = false) Long maxPriceMinor,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        // 游标是资源 ID：拼错的游标 400，不让脏值透进领域深处炸成 500
        String trimmedCursor = blankToNull(cursor);
        if (trimmedCursor != null && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SecondhandListing> page = listings.browse(actor, filterOf(keyword, category, conditionLevel,
                        minPriceMinor, maxPriceMinor),
                new SecondhandListingApplicationService.ListingPage(trimmedCursor, limit));
        return pageView(page, actor);
    }

    /** 契约 {@code SecondhandListingListResponse}（游标三件套），items 复用 {@link ListingView}。 */
    public record ListingPageView(List<ListingView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 我发布的商品列表（契约 {@code GET /api/v2/secondhand/listings/mine}）。
     *
     * <p>卖家视角含终态（REMOVED/SOLD）："我发过的所有东西"是卖家自己的事实，管理在售与追溯
     * 历史都需要全量；租户 + 卖家两个条件同时进 WHERE（都在领域侧），跨校与越权没有请求方可表达的参数。
     */
    @GetMapping("/mine")
    public ListingPageView listMyListings(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        // 游标是资源 ID：拼错的游标 400，不让脏值透进领域深处炸成 500
        String trimmedCursor = blankToNull(cursor);
        if (trimmedCursor != null && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<SecondhandListing> page = listings.myListings(actor,
                new SecondhandListingApplicationService.ListingPage(trimmedCursor, limit));
        return pageView(page, actor);
    }

    /**
     * 卖家下架自己的商品（契约 {@code POST /api/v2/secondhand/listings/{id}/remove}，200）。
     *
     * <p>幂等键必填：与发布同一口径，弱网重试不得变成一次"下架+复活"的竞态请求序列；
     * 领域层显式拒绝重复下架（终态不可复活）→ 409，不是静默成功。他人商品 403；
     * 管理员违规下架属于交易域管理面（强制审批引用），不经本端点。
     */
    @PostMapping("/{id}/remove")
    public ListingView removeListing(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "下架二手商品");
        SecondhandListing removed = listings.remove(actor, new SecondhandListingApplicationService.RemoveListing(
                actor.tenantId(), requireId(id), null));
        return viewOf(removed, actor, wants.countFor(actor, removed.listingId()));
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    /** 列表响应组装：wantCount 一条 GROUP BY 批量取（N+1 收口），不在计数表里的商品按 0 兜底。 */
    private ListingPageView pageView(CursorPage<SecondhandListing> page, ActiveTenant viewer) {
        java.util.Map<PublicId, Long> counts = listings.wantCountsIn(viewer.tenantId(),
                page.items().stream().map(SecondhandListing::listingId).toList());
        return new ListingPageView(page.items().stream()
                .map(item -> viewOf(item, viewer, counts.getOrDefault(item.listingId(), 0L))).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 浏览过滤组装：keyword/category 超宽 400，游标必须是合法资源 ID（脏值 400 不进领域）。 */
    private static SecondhandListingRepository.ListingFilter filterOf(String keyword, String category,
                                                                      ConditionLevel conditionLevel,
                                                                      Long minPriceMinor, Long maxPriceMinor) {
        String trimmedKeyword = blankToNull(keyword == null ? null : keyword.strip());
        if (trimmedKeyword != null && trimmedKeyword.length() > KEYWORD_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("keyword 最长 " + KEYWORD_MAX_LENGTH + " 字符，收到 "
                    + trimmedKeyword.length());
        }
        String trimmedCategory = blankToNull(category == null ? null : category.strip());
        if (trimmedCategory != null && trimmedCategory.length() > CATEGORY_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("category 最长 " + CATEGORY_MAX_LENGTH + " 字符，收到 "
                    + trimmedCategory.length());
        }
        return new SecondhandListingRepository.ListingFilter(trimmedKeyword, trimmedCategory,
                conditionLevel == null ? null : SecondhandListing.ConditionLevel.valueOf(conditionLevel.name()),
                minPriceMinor, maxPriceMinor);
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code SecondhandListingCreateRequest}；未声明字段由全局 {@code fail-on-unknown-properties} 拒成 400。 */
    public record ListingCreateRequest(@NotBlank @Size(min = 2, max = 80) String title,
                                       @NotNull @Size(max = 4000) String description,
                                       @NotNull ConditionLevel conditionLevel,
                                       @NotNull @PositiveOrZero Long priceAmountMinor,
                                       @NotBlank @Size(min = 3, max = 3) String currency,
                                       @Size(max = 32) String category,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       ContactPolicy contactPolicy,
                                       Boolean anonymous) {
    }

    /** 契约 {@code SecondhandListingUpdateRequest}（PATCH：字段全可选，全 null 由应用服务 400）。 */
    public record ListingUpdateRequest(@Size(min = 2, max = 80) String title,
                                       @Size(max = 4000) String description,
                                       ConditionLevel conditionLevel,
                                       @PositiveOrZero Long priceAmountMinor,
                                       @Size(max = 32) String category,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       ContactPolicy contactPolicy,
                                       Boolean anonymous) {
    }

    /** 契约 {@code SecondhandListing.conditionLevel}。 */
    public enum ConditionLevel {
        NEW, LIKE_NEW, GOOD, FAIR, BROKEN
    }

    /** 契约 {@code SecondhandListingCreateRequest.contactPolicy}。 */
    public enum ContactPolicy {
        DM_ONLY, DM_OR_VERIFY
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code SecondhandListing}。{@code wantCount} 是公开计数（列表与详情均携带）。 */
    public record ListingView(String id, SellerView seller, Boolean anonymous, String title, String description,
                              String conditionLevel, Long priceAmountMinor, String currency, String category,
                              List<String> mediaIds, String state, String tenantId, Long viewCount, Long wantCount,
                              Instant createdAt, Instant updatedAt) {
    }

    /**
     * 契约 {@code AuthorSnapshotPublic} 的可交付子集：交易域只持有卖家 ID，
     * 昵称与认证状态属于身份上下文，没有查询端口就没有事实可回（详见类注释）。
     */
    public record SellerView(String authorId, String handle, String verification) {

        /** 契约 {@code AuthorSnapshotPublic} 要求 handle/verification 必填：由身份侧作者快照供给真实事实。 */
        public static SellerView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId sellerId) {
            return authors.findAuthor(sellerId)
                    .map(snapshot -> new SellerView(sellerId.value(), snapshot.handle(),
                            snapshot.verification().name()))
                    .orElseGet(() -> new SellerView(sellerId.value(), null, null));
        }
    }

    // ------------------------------------------------------------------ 映射

    /**
     * 领域聚合 → 契约 {@code SecondhandListing}：枚举原样透传（两侧取值集合一致）。
     *
     * <p>匿名口径（执行文档 §1.1）：匿名商品前台以服务端按 (卖家, 学校) 生成的稳定别名出现——
     * {@code seller.authorId} 换成别名、handle 置空，真实作者 ID 不出门；卖家本人与管理员
     * 仍读真实身份（后台实名追溯不受影响）。{@code anonymous} 恒回显：契约字段存在即事实。
     * {@code wantCount} 由调用方供给（单条 = 单查，列表 = 批量）：本方法不做第二份数据访问。
     */
    ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount) {
        return viewOf(listing, viewer, wantCount, authors);
    }

    /**
     * 静态形态：用户橱窗（{@code V2SecondhandInteractionController}）复用同一契约视图，
     * 不复制一份映射——契约形状改一处，两个出口同步变。
     */
    static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                              com.feige.v2.content.port.AuthorQueryPort authors) {
        boolean masked = listing.anonymous() && viewer != null && !listing.sellerId().equals(viewer.actorId())
                && !viewer.role().administrative();
        SellerView seller = masked
                ? new SellerView(authors.pseudonymFor(listing.sellerId(), listing.tenantId()).value(), null,
                        "VERIFIED")
                : SellerView.of(authors, listing.sellerId());
        return new ListingView(listing.listingId().value(), seller, listing.anonymous(),
                listing.title(), listing.description(), listing.conditionLevel().name(), listing.price().minor(),
                listing.price().currency(), listing.category(),
                listing.mediaIds().isEmpty() ? null : listing.mediaIds().stream().map(PublicId::value).toList(),
                listing.state().name(), V2Wire.tenant(listing.tenantId()), listing.viewCount(), wantCount,
                listing.createdAt(), listing.updatedAt());
    }

    // ------------------------------------------------------------------ 私有

    /** 写操作的幂等键前置：缺席即 400，绝不允许 null 一路进到领域深处才炸成不可定位的 500。 */
    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request, String action) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key 头");
        }
        return key;
    }

    private static SecondhandListing.ConditionLevel conditionOf(ConditionLevel level) {
        return SecondhandListing.ConditionLevel.valueOf(level.name());
    }

    private static SecondhandListing.ContactPolicy contactPolicyOf(ContactPolicy policy) {
        return policy == null ? SecondhandListing.ContactPolicy.DM_ONLY
                : SecondhandListing.ContactPolicy.valueOf(policy.name());
    }

    private static Money moneyOf(Long amountMinor, String currency) {
        return Money.ofMinor(amountMinor, currency.strip().toUpperCase(java.util.Locale.ROOT));
    }

    private static List<PublicId> mediaIdsOf(List<PublicId> mediaIds) {
        return mediaIds == null ? List.of() : List.copyOf(mediaIds);
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
