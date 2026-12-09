package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 *   <li>{@code seller}：契约是 {@code AuthorSnapshotPublic}（authorId/handle/verification）。交易域的
 *       商品聚合<b>只持有卖家 ID</b>，昵称与认证状态是身份上下文的事实，因此由
 *       {@link com.feige.v2.content.port.AuthorQueryPort} 现读补齐：非匿名卖家回真实 handle 与认证状态，
 *       匿名卖家回脱敏展示名（{@code ContentAccessPolicy.MASKED_AUTHOR_HANDLE}）+ 该账号的认证状态，
 *       真实作者 ID 与真实昵称都不出门。账号行读不到时 {@code handle}/{@code verification} 整个键缺席——
 *       那是"没有事实"，不是"事实为空"，宁缺毋假（与内容域同一口径）；</li>
 *   <li>{@code contactPolicy}：请求与响应都带。它是卖家自己商品的一个可编辑属性，编辑页要靠它把当前
 *       选择回填进表单——不回显的后果不是"少一格数据"，而是卖家改一次文案就把"可当面验货"静默降回
 *       "仅私信"（PATCH 体总是带上当前表单值），而用户完全无感。披露判定本身仍在服务端裁决；</li>
 *   <li>{@code viewCount}：来自 V18 列，详情接口读取后由读路径原子 +1（见 {@code getListing}），
 *       不再恒为 0；</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/secondhand/listings")
public class V2ListingController {

    private final SecondhandListingApplicationService listings;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    /** 想要状态用例（V65）：详情/PATCH 的单条 wantCount 出口（列表路径走批量端口，避免 N+1）。 */
    private final com.feige.v2.commerce.application.SecondhandListingWantApplicationService wants;
    /** 媒体归属核验（与内容发帖同一端口）：商品图片 ID 是客户端可任意填写的标识，不核验就是越权入口。 */
    private final com.feige.v2.content.port.MediaAccessPort mediaAccess;
    /** 浏览足迹（V117）：详情读取后 upsert，失败静默不影响读取。 */
    private final com.feige.v2.commerce.application.BrowseHistoryApplicationService browseHistory;
    /** 发布时选的跑腿费承担方（V166）：缺行 = 卖家没选过，下单时回落后台默认承担方。 */
    private final com.feige.v2.commerce.application.SecondhandListingErrandBearerService errandBearers;
    private final UnitOfWork unitOfWork;

    // 可选（UV/新用户维度 V149，2026-11-06）：null = 详情不带 UV 两格（切片装配容忍）。
    private final com.feige.v2.commerce.port.ListingViewPort listingViews;
    public V2ListingController(SecondhandListingApplicationService listings,
                               com.feige.v2.content.port.AuthorQueryPort authors,
                               com.feige.v2.commerce.application.SecondhandListingWantApplicationService wants,
                               com.feige.v2.content.port.MediaAccessPort mediaAccess,
                               com.feige.v2.commerce.application.BrowseHistoryApplicationService browseHistory,
                               org.springframework.beans.factory.ObjectProvider<com.feige.v2.commerce.port.ListingViewPort> listingViews,
                               com.feige.v2.commerce.application.SecondhandListingErrandBearerService errandBearers,
                               UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.wants = Objects.requireNonNull(wants, "wants");
        this.mediaAccess = Objects.requireNonNull(mediaAccess, "mediaAccess");
        this.browseHistory = Objects.requireNonNull(browseHistory, "browseHistory");
        this.listingViews = listingViews.getIfAvailable();
        this.errandBearers = Objects.requireNonNull(errandBearers, "errandBearers");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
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
        // 赠送商品不得携带由卖家承担的跑腿费事实；运费资金模型尚未支持赠送订单。
        SecondhandErrandPricing.FeeBearer bearer =
                SecondhandErrandPricing.FeeBearer.parseOrThrow(body.feeBearer(), null);
        if (body.priceAmountMinor() != null && body.priceAmountMinor() == 0L && bearer != null) {
            throw ErrorCode.VALIDATION_FAILED.of("免费赠送商品当前不支持跑腿费用配置");
        }
        SecondhandListing published = unitOfWork.inTransaction(() -> {
            SecondhandListing listing = listings.publish(actor, new SecondhandListingApplicationService.PublishListing(
                    actor.tenantId(), body.title(), body.description(), conditionOf(body.conditionLevel()),
                    moneyOf(body.priceAmountMinor(), body.currency()), body.category(),
                    attachableImages(actor, body.mediaIds()),
                    contactPolicyOf(body.contactPolicy()), Boolean.TRUE.equals(body.anonymous()),
                    body.tradeLocation(), body.originalPriceMinor(),
                    body.tradeMode() == null ? null : SecondhandListing.TradeMode.valueOf(body.tradeMode().name()),
                    body.weightGrams(), body.stockQuantity(),
                    body.disclosure() == null ? null : body.disclosure().toDomain(),
                    body.sellerTerms() == null ? null : body.sellerTerms().toDomain(), body.campusId()), key);
            // 商品和跑腿费承担方同提交；缺省不写则下单时回落后台默认值。
            if (bearer != null) {
                errandBearers.remember(actor.tenantId(), listing.listingId(), bearer, listing.createdAt());
            }
            return listing;
        });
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
        PublicId listingId = requireId(id);
        IdempotencyKey key = requireIdempotencyKey(request, "编辑二手商品");
        SecondhandListing updated = unitOfWork.inTransaction(() -> listings.update(actor,
                new SecondhandListingApplicationService.UpdateListing(
                        actor.tenantId(), listingId, body.title(), body.description(),
                        body.conditionLevel() == null ? null : conditionOf(body.conditionLevel()),
                        body.priceAmountMinor(), null, body.category(), body.mediaIds() == null ? null
                                : attachableImages(actor, body.mediaIds()),
                        body.contactPolicy() == null ? null : contactPolicyOf(body.contactPolicy()),
                        body.anonymous(), body.tradeLocation(), body.originalPriceMinor(),
                        body.tradeMode() == null ? null : SecondhandListing.TradeMode.valueOf(body.tradeMode().name()),
                        body.weightGrams(), body.clearOriginalPrice(),
                        body.stockAdjustment() == null ? null : body.stockAdjustment().toDomain(),
                        body.disclosure() == null ? null : body.disclosure().toDomain(),
                        body.campusId(), body.clearCampus()), key));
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
        PublicId listingId = requireId(id);
        SecondhandListing listing = listings.detail(actor, listingId);
        // 浏览数是读路径副作用：详情已裁决可见性后原子 +1（失败不影响本次读取）。
        // 本次响应仍回显读取时的 viewCount（+1 在下一次读取可见），与计数器的最终一致口径一致。
        listings.recordView(actor, listing.listingId());
        // UV/新用户维度（V149）：详情响应带"几个人看过/今日新增"；失败或缺端口时两格缺席。
        Long viewerCount = null;
        Long newViewerCount = null;
        if (listingViews != null) {
            try {
                viewerCount = listingViews.countViewers(listing.listingId());
                newViewerCount = listingViews.countNewViewersSince(listing.listingId(),
                        java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS));
            } catch (RuntimeException ignored) {
                // 展示性维度，失败不阻断详情
            }
        }
        // 浏览足迹（V117）：详情可见性已裁决，写 (user, listing) upsert；失败静默。
        browseHistory.record(actor, listing.listingId());
        // 可见性已由 detail 裁决，wantCount 是公开计数事实，单查即可（不经 stateOf 再走一遍 detail）。
        return viewOf(listing, actor, wants.countFor(actor, listing.listingId()), authors,
                viewerCount, newViewerCount, listings.stockRemaining(listing.tenantId(), listing.listingId()),
                listings.ownerModerationReason(actor, listing).orElse(null));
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
     * 精确/闭区间（min > max 400）。
     *
     * <p>{@code sort}（P1）默认 {@code LATEST}（游标=商品 ID，UUIDv7 即创建序，与历史客户端兼容）；
     * {@code PRICE_ASC/PRICE_DESC/RATING_DESC} 走 (排序键, id) 复合键游标，游标编码形状随之变化
     * （{@code "<键>|<UUIDv7>"}），因此非 LATEST 时不再要求裸 UUID 形状——形状错误由仓储解码期 400。
     */
    @GetMapping
    public ListingPageView listListings(@RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String category,
                                        @RequestParam(required = false) ConditionLevel conditionLevel,
                                        @RequestParam(required = false) Long minPriceMinor,
                                        @RequestParam(required = false) Long maxPriceMinor,
                                        @RequestParam(required = false) Sort sort,
                                        @RequestParam(required = false) String campusId,
                                        @RequestParam(defaultValue = "false") boolean home,
                                        HttpServletRequest request, HttpServletResponse response) {
        ActiveTenant actor = V2Requests.tenant(request);
        SecondhandListingRepository.Sort effectiveSort =
                sort == null ? SecondhandListingRepository.Sort.LATEST : SecondhandListingRepository.Sort.valueOf(sort.name());
        var filter = filterOf(keyword, category, conditionLevel, minPriceMinor, maxPriceMinor, effectiveSort,
                campusId == null ? null : requireId(campusId));
        if (home) {
            response.setHeader("Cache-Control", "private, no-store");
            if (!filter.isEmpty()) {
                throw ErrorCode.VALIDATION_FAILED.of("首页推荐仅接受无筛选的默认排序");
            }
            var featured = listings.browseHome(actor,
                    new SecondhandListingApplicationService.ListingPage(blankToNull(cursor), limit));
            return pageView(featured.page(), actor, featured.badges());
        }
        // LATEST 游标是资源 ID：拼错 400，不让脏值透进领域深处炸成 500。
        // 复合排序的游标是 "<键>|<uuid>" 不透明串，这里不做形状校验（仓储解码期会 400）。
        String trimmedCursor = blankToNull(cursor);
        if (trimmedCursor != null && campusId == null && effectiveSort == SecondhandListingRepository.Sort.LATEST
                && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SecondhandListing> page = listings.browse(actor, filter,
                new SecondhandListingApplicationService.ListingPage(trimmedCursor, limit));
        return pageView(page, actor);
    }

    /**
     * 契约 {@code listSecondhandListings.sort}（P1；V153 增 CURATED）。
     *
     * <p>{@code CURATED} 是管理员在小程序里拖拽出来的先后顺序（rank 升序，未编排的排最后）。
     * 它和其它三种一样是"读"排序：不改变商品本身，只是换了取哪一页的键。
     */
    public enum Sort {
        LATEST, PRICE_ASC, PRICE_DESC, RATING_DESC, CURATED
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
                                          @RequestParam(required = false) SecondhandListingRepository.SellerState state,
                                          HttpServletRequest request) {
        String trimmedCursor = blankToNull(cursor);
        if (state == null && trimmedCursor != null && !PublicId.isValid(trimmedCursor)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<SecondhandListing> page = listings.myListings(actor,
                new SecondhandListingApplicationService.ListingPage(trimmedCursor, limit, state));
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

    @PostMapping("/{id}/confirm-on-sale")
    public SaleConfirmationView confirmOnSale(@PathVariable String id, HttpServletRequest request) {
        var actor = V2Requests.tenant(request);
        var key = requireIdempotencyKey(request, "确认商品仍在售");
        return new SaleConfirmationView(listings.confirmStillOnSale(actor, requireId(id), key));
    }

    public record SaleConfirmationView(Instant lastConfirmedOnSaleAt) {
    }

    @PostMapping("/{id}/sold-offline")
    public OfflineSaleView markListingSoldOffline(@PathVariable String id,
                                                  @Valid @RequestBody OfflineSaleRequest body,
                                                  HttpServletRequest request) {
        var actor = V2Requests.tenant(request);
        var key = requireIdempotencyKey(request, "标记二手商品线下售出");
        return new OfflineSaleView(listings.markSoldOffline(actor, requireId(id), body.listingVersion(), key));
    }

    public record OfflineSaleRequest(@NotNull @Positive Long listingVersion) {
    }

    public record OfflineSaleView(Instant soldOfflineAt) {
    }

    /**
     * 卖家重新上架自己的下架商品（P2-4，200）。
     *
     * <p>幂等键必填（与下架/发布同一口径）；只允许卖家本人；目标态由租户审核开关裁决
     * （开启 = REVIEWING 重新过审）。已下架状态 CAS 不匹配（已被成交/已删除）→ 409。
     */
    @PostMapping("/{id}/relist")
    public ListingView relistListing(@PathVariable String id,
                                     @RequestBody(required = false) @Valid RelistRequest body,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        PublicId listingId = requireId(id);
        IdempotencyKey key = requireIdempotencyKey(request, "重新上架二手商品");
        var command = new SecondhandListingApplicationService.RelistListing(actor.tenantId(), listingId,
                body == null ? null : body.expectedVersion(),
                body == null || body.mediaIds() == null ? null : body.mediaIds().stream().map(V2ListingController::requireId).toList(),
                body == null || body.disclosure() == null ? null : body.disclosure().toDomain(),
                body == null || body.sellerTerms() == null ? null : body.sellerTerms().toDomain());
        SecondhandListing relisted = body != null && Boolean.TRUE.equals(body.consentToPublicIdentity())
                ? listings.republishAnonymous(actor, command, key)
                : listings.relist(actor, command, key);
        return viewOf(relisted, actor, wants.countFor(actor, relisted.listingId()));
    }

    /** 历史匿名商品实名重发必须由作者在确认页明确提交 true；缺席/false 只走普通重上架规则。 */
    public record RelistRequest(Boolean consentToPublicIdentity,
                               @jakarta.validation.constraints.PositiveOrZero Long expectedVersion,
                               @Size(max = 9) List<@NotBlank String> mediaIds,
                               @Valid DisclosureRequest disclosure, @Valid SellerTermsConfirmation sellerTerms) {
    }

    /**
     * 卖家删除自己的下架商品（P2-4，200）。
     *
     * <p>软删（{@code deleted_at}）：商品从"我发布的"等全部视图消失，不做物理删除、不影响已成交
     * 的订单事实。只允许卖家本人且状态为 REMOVED（在售请先下架；已售历史不可删）。
     */
    @DeleteMapping("/{id}")
    public ListingView deleteListing(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "删除二手商品");
        SecondhandListing deleted = listings.delete(actor,
                new SecondhandListingApplicationService.DeleteListing(actor.tenantId(), requireId(id)));
        return viewOf(deleted, actor, wants.countFor(actor, deleted.listingId()));
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    /** 列表响应组装：wantCount 一条 GROUP BY 批量取（N+1 收口）；卖家身份一把 IN 查询批量取，
     *  不在清单里的商品按 0 兜底。此前每个商品一次 findAuthor，一页 20 条放大成 20×2 次身份查询。 */
    private ListingPageView pageView(CursorPage<SecondhandListing> page, ActiveTenant viewer) {
        return pageView(page, viewer, Map.of());
    }

    private ListingPageView pageView(CursorPage<SecondhandListing> page, ActiveTenant viewer, Map<PublicId, String> badges) {
        java.util.List<PublicId> listingIds = page.items().stream().map(SecondhandListing::listingId).toList();
        java.util.Map<PublicId, Long> counts = listings.wantCountsIn(viewer.tenantId(), listingIds);
        java.util.Map<PublicId, Integer> stock = listings.stocksRemaining(viewer.tenantId(), listingIds);
        java.util.Map<PublicId, AuthorSnapshot> sellers = findSellers(page.items());
        return new ListingPageView(page.items().stream()
                .map(item -> viewOf(item, viewer, counts.getOrDefault(item.listingId(), 0L), authors, sellers,
                        stock.get(item.listingId()), badges.get(item.listingId())))
                .toList(),
                page.nextCursor(), page.hasMore());
    }

    private static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                                      com.feige.v2.content.port.AuthorQueryPort authors,
                                      Map<PublicId, AuthorSnapshot> sellerSnapshots, Integer stockRemaining, String homePlacement) {
        boolean masked = listing.anonymous() && viewer != null && !listing.sellerId().equals(viewer.actorId())
                && !viewer.role().administrative();
        AuthorSnapshot snapshot = sellerSnapshots == null ? null : sellerSnapshots.get(listing.sellerId());
        SellerView seller = masked
                ? SellerView.maskedSnapshot(authors, listing.sellerId(), listing.tenantId(), snapshot)
                : SellerView.ofSnapshot(listing.sellerId(), snapshot);
        return buildView(listing, seller, wantCount, null, null, stockRemaining, homePlacement, false, null);
    }

    /** 一把取齐本页卖家快照（一条 account IN + 一条 verification IN），缺失作者缺席返回集。 */
    private Map<PublicId, AuthorSnapshot> findSellers(List<SecondhandListing> items) {
        java.util.List<PublicId> sellerIds = items.stream().map(SecondhandListing::sellerId).distinct().toList();
        if (sellerIds.isEmpty()) {
            return Map.of();
        }
        Map<PublicId, AuthorSnapshot> byId = new HashMap<>();
        for (AuthorSnapshot snapshot : authors.findAuthors(sellerIds)) {
            byId.put(snapshot.authorId(), snapshot);
        }
        return byId;
    }

    /** 浏览过滤组装：keyword/category 超宽 400，游标必须是合法资源 ID（脏值 400 不进领域）。 */
    private static SecondhandListingRepository.ListingFilter filterOf(String keyword, String category,
                                                                      ConditionLevel conditionLevel,
                                                                      Long minPriceMinor, Long maxPriceMinor,
                                                                      SecondhandListingRepository.Sort sort,
                                                                      PublicId campusId) {
        String trimmedKeyword = blankToNull(keyword == null ? null : keyword.strip());
        // 上限按码点数判（契约与本方法所在类的注释都写"64 码点"）：emoji 占两个 UTF-16 code unit，
        // 按 length() 判会让带表情的关键词提前一半就被拒
        int keywordCodePoints = trimmedKeyword == null ? 0 : trimmedKeyword.codePointCount(0, trimmedKeyword.length());
        if (keywordCodePoints > KEYWORD_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("keyword 最长 " + KEYWORD_MAX_LENGTH + " 字符，收到 "
                    + keywordCodePoints);
        }
        String trimmedCategory = blankToNull(category == null ? null : category.strip());
        int categoryCodePoints = trimmedCategory == null ? 0
                : trimmedCategory.codePointCount(0, trimmedCategory.length());
        if (categoryCodePoints > CATEGORY_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("category 最长 " + CATEGORY_MAX_LENGTH + " 字符，收到 "
                    + categoryCodePoints);
        }
        return new SecondhandListingRepository.ListingFilter(trimmedKeyword, trimmedCategory,
                conditionLevel == null ? null : SecondhandListing.ConditionLevel.valueOf(conditionLevel.name()),
                minPriceMinor, maxPriceMinor, sort, campusId);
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
                                       Boolean anonymous,
                                       @Size(max = 120) String tradeLocation,
                                       @PositiveOrZero Long originalPriceMinor,
                                       TradeMode tradeMode,
                                       @Size(max = 16) String feeBearer,
                                       @jakarta.validation.constraints.Min(0)
                                       @jakarta.validation.constraints.Max(1_000_000) Integer weightGrams,
                                       @jakarta.validation.constraints.Min(1)
                                       @jakarta.validation.constraints.Max(1_000) Integer stockQuantity,
                                       @Valid DisclosureRequest disclosure, @Valid SellerTermsConfirmation sellerTerms,
                                       PublicId campusId) {
    }

    public record SellerTermsConfirmation(@NotNull @PositiveOrZero Long policyRevision,
            @NotNull @Size(max = 20) List<@NotNull PublicId> reviewedRevisionIds,
            @NotNull @Size(max = 20) List<@NotNull PublicId> consentedRevisionIds) {
        com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation toDomain() {
            return new com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation(policyRevision,
                    reviewedRevisionIds.stream().map(PublicId::value).toList(),
                    consentedRevisionIds.stream().map(PublicId::value).toList());
        }
    }

    /** 契约 {@code SecondhandListingUpdateRequest}（PATCH：字段全可选，全 null 由应用服务 400）。 */
    public record ListingUpdateRequest(@Size(min = 2, max = 80) String title,
                                       @Size(max = 4000) String description,
                                       ConditionLevel conditionLevel,
                                       @PositiveOrZero Long priceAmountMinor,
                                       @Size(max = 32) String category,
                                       @Size(max = 9) List<PublicId> mediaIds,
                                       ContactPolicy contactPolicy,
                                       Boolean anonymous,
                                       @Size(max = 120) String tradeLocation,
                                       @PositiveOrZero Long originalPriceMinor,
                                       TradeMode tradeMode,
                                       @jakarta.validation.constraints.Min(0)
                                       @jakarta.validation.constraints.Max(1_000_000) Integer weightGrams,
                                       Boolean clearOriginalPrice,
                                       @Valid StockAdjustmentRequest stockAdjustment,
                                       @Valid DisclosureRequest disclosure, PublicId campusId, Boolean clearCampus) {
    }

    public record DisclosureRequest(@NotNull @jakarta.validation.constraints.Positive Integer templateVersion,
                                    @NotNull @Size(max = 20) List<@NotNull @Valid DisclosureAnswerRequest> answers) {
        SecondhandListingApplicationService.DisclosureSubmission toDomain() {
            return new SecondhandListingApplicationService.DisclosureSubmission(templateVersion,
                    answers.stream().map(answer -> new SecondhandListing.DisclosureAnswer(
                            answer.code(), answer.value(), answer.photoPositions())).toList());
        }
    }

    public record DisclosureAnswerRequest(
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String code,
            @NotNull @Size(max = 500) String value,
            @NotNull @Size(max = 9) List<@NotNull @PositiveOrZero @jakarta.validation.constraints.Max(8) Integer>
                    photoPositions) { }

    public record StockAdjustmentRequest(@NotNull @PositiveOrZero Long listingVersion,
                                         @NotNull @PositiveOrZero Integer expectedAvailable,
                                         @NotNull @jakarta.validation.constraints.Min(1)
                                         @jakarta.validation.constraints.Max(1_000) Integer available) {
        SecondhandListingApplicationService.StockAdjustment toDomain() {
            return new SecondhandListingApplicationService.StockAdjustment(listingVersion, expectedAvailable, available);
        }
    }

    /** 契约 {@code SecondhandListing.conditionLevel}。 */
    public enum ConditionLevel {
        NEW, LIKE_NEW, GOOD, FAIR, BROKEN
    }

    /** 契约 {@code SecondhandListingCreateRequest.contactPolicy}。 */
    public enum ContactPolicy {
        DM_ONLY, DM_OR_VERIFY
    }

    /** 契约 {@code SecondhandListing.tradeMode}（P2-8）：F2F=面交 / EXPRESS=快递自理 / EXPRESS_PAID=包邮。 */
    public enum TradeMode {
        F2F, EXPRESS, EXPRESS_PAID
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code SecondhandListing}。{@code wantCount} 是公开计数（列表与详情均携带）。 */
    public record ListingView(String id, SellerView seller, Boolean anonymous, String title, String description,
                              String conditionLevel, Long priceAmountMinor, String currency, String category,
                              String contactPolicy, List<String> mediaIds, String state, String tenantId,
                              Long viewCount, Long wantCount, Instant createdAt, Instant updatedAt,
                              String tradeLocation, Boolean escrowSupported, Long originalPriceMinor,
                              String tradeMode, Long viewerCount, Long newViewerCount, Integer weightGrams,
                              Integer stockRemaining, long version, Instant lastConfirmedOnSaleAt,
                              Instant soldOfflineAt, Instant saleExpiredAt, Instant takedownAt, String homePlacement,
                              com.feige.v2.web.rest.commerce.ListingDisclosureView disclosure,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                              String moderationReason,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                              String campusId) {
    }

    /**
     * 契约 {@code AuthorSnapshotPublic} 的可交付形状：{@code handle} 与 {@code verification} 由身份侧
     * 作者快照供给，读不到账号行时整个键缺席（宁缺毋假，见类注释）。
     */
    public record SellerView(String authorId, String handle, String verification) {

        /** 契约 {@code AuthorSnapshotPublic} 要求 handle/verification 必填：由身份侧作者快照供给真实事实。 */
        public static SellerView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId sellerId) {
            return ofSnapshot(sellerId, authors.findAuthor(sellerId).orElse(null));
        }

        /**
         * 批量路径直构（浏览/橱窗 N+1 收口）：调用方先 {@code findAuthors} 一把取齐，
         * 本方法不再触发任何身份查询；快照缺席与 {@link #of} 的"读不到"同语义——handle/verification 整个键缺席。
         */
        public static SellerView ofSnapshot(PublicId sellerId, AuthorSnapshot snapshot) {
            return snapshot == null
                    ? new SellerView(sellerId.value(), null, null)
                    : new SellerView(sellerId.value(), snapshot.handle(), snapshot.verification().name());
        }

        /**
         * 匿名卖家的对外身份：稳定别名 + 脱敏展示名（{@code ContentAccessPolicy.MASKED_AUTHOR_HANDLE}，
         * 与内容域同一常量）+ 该账号<b>真实</b>的认证状态。
         *
         * <p>认证状态刻意不写死：匿名只承诺隐藏"是谁"，不承诺把没认证的人说成已认证。按
         * "校内卖家多半已认证"填一个 {@code VERIFIED} 会给买家一个平台没有依据的信任信号，
         * 而认证状态本来就是内容域对匿名作者照常披露的那一格。
         */
        public static SellerView masked(com.feige.v2.content.port.AuthorQueryPort authors, PublicId sellerId,
                                        long tenantId) {
            return maskedSnapshot(authors, sellerId, tenantId, authors.findAuthor(sellerId).orElse(null));
        }

        /** 批量路径直构：别名是纯 HMAC 派生（无查询），认证状态取已取齐的快照。 */
        public static SellerView maskedSnapshot(com.feige.v2.content.port.AuthorQueryPort authors, PublicId sellerId,
                                                long tenantId, AuthorSnapshot snapshot) {
            return new SellerView(authors.pseudonymFor(sellerId, tenantId).value(),
                    com.feige.v2.content.application.ContentAccessPolicy.MASKED_AUTHOR_HANDLE,
                    snapshot == null ? null : snapshot.verification().name());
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
        return viewOf(listing, viewer, wantCount, authors, null, null,
                listings.stockRemaining(listing.tenantId(), listing.listingId()));
    }

    /**
     * 静态形态：用户橱窗（{@code V2SecondhandInteractionController}）复用同一契约视图，
     * 不复制一份映射——契约形状改一处，两个出口同步变。
     */
    static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                              com.feige.v2.content.port.AuthorQueryPort authors) {
        return viewOf(listing, viewer, wantCount, authors, (Long) null, (Long) null);
    }

    /** UV 全参形态（V149）：仅详情出口带两格；列表/橱窗出口传 null（缺席）。 */
    static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                              com.feige.v2.content.port.AuthorQueryPort authors,
                              Long viewerCount, Long newViewerCount) {
        return viewOf(listing, viewer, wantCount, authors, viewerCount, newViewerCount, null);
    }

    private static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                                      com.feige.v2.content.port.AuthorQueryPort authors,
                                      Long viewerCount, Long newViewerCount, Integer stockRemaining) {
        return viewOf(listing, viewer, wantCount, authors, viewerCount, newViewerCount, stockRemaining, null);
    }

    private static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                                      com.feige.v2.content.port.AuthorQueryPort authors,
                                      Long viewerCount, Long newViewerCount, Integer stockRemaining,
                                      String moderationReason) {
        boolean masked = listing.anonymous() && viewer != null && !listing.sellerId().equals(viewer.actorId())
                && !viewer.role().administrative();
        SellerView seller = masked
                ? SellerView.masked(authors, listing.sellerId(), listing.tenantId())
                : SellerView.of(authors, listing.sellerId());
        return buildView(listing, seller, wantCount, viewerCount, newViewerCount, stockRemaining, null, true,
                moderationReason);
    }

    /**
     * 批量路径形态（浏览列表/橱窗 N+1 收口）：卖家快照由调用方 {@code findAuthors} 一把取齐后
     * 传入，本方法与 {@link #masked} 的逐作者查询互斥——列表一页 20 条，逐条点查会放大成 20×2 次身份查询。
     */
    static ListingView viewOf(SecondhandListing listing, ActiveTenant viewer, Long wantCount,
                              com.feige.v2.content.port.AuthorQueryPort authors,
                              Map<PublicId, AuthorSnapshot> sellerSnapshots) {
        boolean masked = listing.anonymous() && viewer != null && !listing.sellerId().equals(viewer.actorId())
                && !viewer.role().administrative();
        AuthorSnapshot snapshot = sellerSnapshots == null ? null : sellerSnapshots.get(listing.sellerId());
        SellerView seller = masked
                ? SellerView.maskedSnapshot(authors, listing.sellerId(), listing.tenantId(), snapshot)
                : SellerView.ofSnapshot(listing.sellerId(), snapshot);
        return buildView(listing, seller, wantCount, null, null, null, null, false, null);
    }

    private static ListingView buildView(SecondhandListing listing, SellerView seller, Long wantCount,
                                          Long viewerCount, Long newViewerCount, Integer stockRemaining,
                                          String homePlacement, boolean includeDisclosure,
                                          String moderationReason) {
        Integer sellableStock = listing.soldOfflineAt() == null && listing.saleExpiredAt() == null && listing.takedownAt() == null
                ? stockRemaining : Integer.valueOf(0);
        return new ListingView(listing.listingId().value(), seller, listing.anonymous(),
                listing.title(), listing.description(), listing.conditionLevel().name(), listing.price().minor(),
                listing.price().currency(), listing.category(), listing.contactPolicy().name(),
                listing.mediaIds().isEmpty() ? null : listing.mediaIds().stream().map(PublicId::value).toList(),
                listing.state().name(), V2Wire.tenant(listing.tenantId()), listing.viewCount(), wantCount,
                listing.createdAt(), listing.updatedAt(), listing.tradeLocation(),
                // 校园担保交易标识（V2 PM 审查 C 新增）：本平台二手交易一律走 escrow 担保资金流，
                // 恒 true；C 端列表/详情据此渲染"校园担保交易"信任徽章。
                Boolean.TRUE,
                // 原价（划线价，P2-3）与交易方式（P2-8）是选填：历史行/未填写如实回 null，不编默认值。
                listing.originalPrice() == null ? null : listing.originalPrice().minor(),
                listing.tradeMode() == null ? null : listing.tradeMode().name(),
                viewerCount, newViewerCount,
                // 商品重量（V169）：0 = 卖家没填，如实回 0（页面据此决定要不要显示"预估运费"）。
                listing.weightGrams(), sellableStock, listing.version(), listing.lastConfirmedOnSaleAt(),
                listing.soldOfflineAt(), listing.saleExpiredAt(), listing.takedownAt(), homePlacement,
                !includeDisclosure ? null
                        : com.feige.v2.web.rest.commerce.ListingDisclosureView.of(listing.categoryDisclosure()),
                moderationReason, listing.campusId() == null ? null : listing.campusId().value());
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

    /**
     * 契约 {@code mediaIds} → 已核验的图片事实。非空时逐条过媒体上下文（存在、属主是当前操作者、
     * 可用未隔离、确为图片），任一不过即 400；缺席/空表不触碰端口（文字商品不因"环境没接对象存储"而 503）。
     *
     * <p>不核验的后果不是"图裂"：mediaId 是请求体里客户端可任意填写的标识，挂上他人或他校的媒体
     * 等于替别人公开它的私有上传件，也等于让机审未过、已被隔离的图借商品页重新出现在校内。
     * 发布商品与内容发帖是同一类入口，因此复用内容域的同一个端口，不另立口径。
     */
    private List<PublicId> attachableImages(ActiveTenant actor, List<PublicId> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return List.of();
        }
        mediaAccess.requireAttachableImages(actor.tenantId(), actor.actorId(), mediaIds);
        return List.copyOf(mediaIds);
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
