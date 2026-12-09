package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手商品的发布与浏览用例（{@code POST /api/v2/secondhand/listings}、
 * {@code GET /api/v2/secondhand/listings/{id}}）。
 *
 * <p>与 {@link TradeApplicationService} 的分工是<b>聚合边界</b>：商品只回答"什么东西、谁在卖、
 * 卖多少钱、还可不可买"，钱和履约全在订单聚合里。因此本类不存在任何触碰账户、金额事实或
 * 结算命令的方法，商品价只是下单时被比对的对象。
 *
 * <p>三条不可让的口径：
 * <ol>
 *   <li><b>卖家身份只认服务端签发的 {@link ActiveTenant#actorId()}</b>：命令对象里没有 sellerId 字段，
 *       请求体伪造他人 ID 在类型层面就无路可走；</li>
 *   <li><b>跨校一律 404 而不是 403</b>：商品 ID 是 UUIDv7，"这个 ID 在别的学校存在"本身就是
 *       可被枚举探测的事实，用 403 回答等于替攻击者确认存在性。同校但无权（草稿/已下架被别人读）
 *       才是 403；</li>
 *   <li><b>写路径全部条件更新</b>：状态迁移要求 {@code expectedState + expectVersion}，
 *       并发下的第二次下架/售出会 CAS 失败，而不是把别人的迁移覆盖掉。</li>
 * </ol>
 *
 * <p>发布走 {@code 操作者 + 动作 + 幂等键} 抢占：一次网络重试不该产生两条在架商品。
 */
public class SecondhandListingApplicationService {

    static final String ACTION_PUBLISH = "secondhand.listing-publish";
    private static final String ACTION_RELIST = "secondhand.listing-relist";
    private static final String ACTION_LEGACY_REPUBLISH = "secondhand.legacy-republish";
    private static final String ACTION_CONFIRM_ON_SALE = "secondhand.listing-confirm-on-sale";
    private static final String ACTION_SOLD_OFFLINE = "secondhand.listing-sold-offline";
    public static final String LEGACY_ANONYMOUS_REPUBLISH_CONSENT_VERSION =
            "SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1";

    public static final int DEFAULT_STOCK_QUANTITY = 1;
    public static final int MAX_STOCK_QUANTITY = 1_000;

    private static final int MAX_PUBLIC_PAGE_SIZE = 100;

    private final SecondhandListingRepository listings;
    private final com.feige.v2.commerce.port.SecondhandOrderRepository orders;
    private final ReservationRepository reservations;
    private final IdempotentCommandRepository idempotency;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    /** 准入与额度策略（认证 + 在线额度）：发布是钱和公开面的入口，判定必须发生在聚合创建之前。 */
    private final SecondhandPolicyApplicationService policy;
    /** 观测端口（发布结果计数）；领域模块只见语义事件不见 Micrometer。 */
    private final com.feige.v2.kernel.observability.V2Metrics metrics;
    /** 显式事务边界：发布是多步写，必须同提交同回滚。 */
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;
    /** Fail closed for media references until the production media ownership gate is wired. */
    private com.feige.v2.commerce.port.SecondhandListingMediaPort mediaPort = (tenantId, actorId, mediaIds) -> {
        if (mediaIds != null && !mediaIds.isEmpty()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("二手商品媒体校验能力未配置");
        }
    };
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;
    private java.util.function.Predicate<String> expiryRelistCategoryEnabled = category -> false;
    private java.util.function.Function<String, List<String>> categoryCodesByName = name -> List.of();
    private final SecondhandListingDisclosurePolicy disclosurePolicy = new SecondhandListingDisclosurePolicy();

    private SecondhandOfferRepository offers;
    private SecondhandHomeFeed homeFeed;
    private SecondhandCampusService campuses;
    private com.feige.v2.kernel.pagination.CursorCodec browseCursors;
    private com.feige.v2.commerce.port.SecondhandListingReviewRepository listingReviews;

    public void setListingReviews(
            com.feige.v2.commerce.port.SecondhandListingReviewRepository listingReviews) {
        this.listingReviews = Objects.requireNonNull(listingReviews, "listingReviews");
    }

    public java.util.Optional<String> ownerModerationReason(ActiveTenant actor, SecondhandListing listing) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listing, "listing");
        actor.requireSameTenant(listing.tenantId());
        if (listingReviews == null || !listing.sellerId().equals(actor.actorId())
                || listing.takedownAt() == null && listing.state() != SecondhandListing.State.REJECTED) {
            return java.util.Optional.empty();
        }
        return listingReviews.findLatestForListing(actor.tenantId(), listing.listingId())
                .filter(record -> record.tenantId() == actor.tenantId())
                .filter(record -> record.decision()
                        == com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                        || record.decision()
                        == com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN)
                .map(com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord::reason);
    }

    public java.util.Optional<PublicId> ownerModerationDecisionId(ActiveTenant actor, SecondhandListing listing) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listing, "listing");
        actor.requireSameTenant(listing.tenantId());
        if (listingReviews == null || !listing.sellerId().equals(actor.actorId())
                || listing.takedownAt() == null && listing.state() != SecondhandListing.State.REJECTED) {
            return java.util.Optional.empty();
        }
        return listingReviews.findLatestForListing(actor.tenantId(), listing.listingId())
                .filter(record -> record.tenantId() == actor.tenantId())
                .filter(record -> record.decision()
                        == com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                        || record.decision()
                        == com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN)
                .map(com.feige.v2.commerce.port.SecondhandListingReviewRepository.ReviewRecord::recordId);
    }

    public void setSecondhandOffers(SecondhandOfferRepository offers) {
        this.offers = Objects.requireNonNull(offers, "offers");
    }

    public void setHomeCursor(com.feige.v2.kernel.pagination.CursorCodec cursors) {
        browseCursors = cursors;
        homeFeed = new SecondhandHomeFeed(listings, Objects.requireNonNull(cursors, "cursors"));
    }

    public void setCampuses(SecondhandCampusService campuses) {
        this.campuses = Objects.requireNonNull(campuses);
    }

    public void setExpiryRelistCategoryEnabled(java.util.function.Predicate<String> categoryEnabled) {
        this.expiryRelistCategoryEnabled = Objects.requireNonNull(categoryEnabled, "categoryEnabled");
    }

    public void setCategoryCodesByName(java.util.function.Function<String, List<String>> categoryCodesByName) {
        this.categoryCodesByName = Objects.requireNonNull(categoryCodesByName, "categoryCodesByName");
    }

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    private void requireAction(ActiveTenant actor, PublicId objectId,
                               com.feige.v2.contracts.access.BusinessAction action) {
        if (actionDecisions != null) actionDecisions.require(actor, objectId, null, action);
    }

    /** 二手发布总开关（forum_setting commerce.secondhandPublishEnabled）：缺省=允许（既有单测行为不变）。 */
    private java.util.function.BooleanSupplier publishEnabled = () -> true;

    /** 卖家售后欠款台账（V177）：有未清偿欠款时不许再挂新商品。未接线 = 不拦（旧行为）。 */
    private SecondhandSellerDebtService sellerDebts;

    /** 历史匿名商品实名重发凭证；只在该专用通道使用，缺失时拒绝执行。 */
    private com.feige.v2.commerce.port.SecondhandLegacyRepublishPort legacyRepublishPort;
    private com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms;

    public void setSellerTerms(com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms) {
        this.sellerTerms = Objects.requireNonNull(sellerTerms, "sellerTerms");
    }

    public com.feige.v2.commerce.port.SecondhandSellerTermsPort.Policy currentSellerTerms() {
        return unitOfWork.inTransaction(() -> sellerTerms.current(true));
    }

    public void setLegacyRepublishPort(
            com.feige.v2.commerce.port.SecondhandLegacyRepublishPort legacyRepublishPort) {
        this.legacyRepublishPort = Objects.requireNonNull(legacyRepublishPort, "legacyRepublishPort");
    }

    /** 交付层（组合器）装配后接线：与订单写路径共享同一个欠款服务实例。 */
    public void setSellerDebts(SecondhandSellerDebtService sellerDebts) {
        this.sellerDebts = sellerDebts;
    }

    /** 二手发布总开关注入（2026-10-28 backlog）：热读 forum_setting。false 时 publish 如实拒绝。 */
    public void setPublishEnabled(java.util.function.BooleanSupplier publishEnabled) {
        this.publishEnabled = Objects.requireNonNull(publishEnabled, "publishEnabled");
    }

    public void setMediaPort(com.feige.v2.commerce.port.SecondhandListingMediaPort mediaPort) {
        this.mediaPort = Objects.requireNonNull(mediaPort, "mediaPort");
    }

    public SecondhandListingApplicationService(SecondhandListingRepository listings,
                                               com.feige.v2.commerce.port.SecondhandOrderRepository orders,
                                               ReservationRepository reservations,
                                               IdempotentCommandRepository idempotency,
                                               OrderNumberGenerator identifiers, TimeProvider time,
                                               SecondhandPolicyApplicationService policy,
                                               com.feige.v2.kernel.observability.V2Metrics metrics,
                                               com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 商品咨询会话的双方准入（论坛 B2 架构下沉）：卖方本人可与"已就该商品下过单"的对方
     * 互开咨询会话，其余拒绝——校验原先散在交付层，下沉到应用层后 web 不再直依赖订单仓储。
     */
    public void requireConversationParty(com.feige.v2.contracts.tenant.ActiveTenant actor, PublicId listingId,
                                         PublicId peerUserId) {
        SecondhandListing listing = detail(actor, listingId);
        PublicId actorId = actor.actorId();
        boolean actorIsSeller = listing.sellerId().equals(actorId);
        boolean peerIsSeller = listing.sellerId().equals(peerUserId);
        boolean actorIsOrderParty = orders.existsByListingAndParty(actor.tenantId(), listingId, actorId);
        boolean peerIsOrderParty = orders.existsByListingAndParty(actor.tenantId(), listingId, peerUserId);
        boolean allowed = actorIsSeller
                ? !peerIsSeller && peerIsOrderParty
                : !actorIsSeller && peerIsSeller && actorIsOrderParty;
        Invariant.check(allowed, ErrorCode.ACCESS_DENIED,
                "只能就本人发布的商品与交易对方开启会话");
    }

    // ------------------------------------------------------------------ 命令与查询入参

    /**
     * 发布命令。没有 {@code sellerId} 字段（见类注释第 1 条），也没有 {@code state}：
     * 发布即 {@code ON_SALE}，V2 不开放草稿保存，"先发一条 DRAFT 再改成在架"会多出一条可被探测的中间态。
     */
    public record PublishListing(long tenantId, String title, String description,
                                 SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                                 List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy,
                                 boolean anonymous, String tradeLocation, Long originalPriceMinor,
                                 SecondhandListing.TradeMode tradeMode, Integer weightGrams, Integer stockQuantity,
                                 DisclosureSubmission disclosure,
                                 com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation terms,
                                 PublicId campusId) {

        public PublishListing {
            mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
            if (stockQuantity == null) {
                stockQuantity = DEFAULT_STOCK_QUANTITY;
            }
        }

        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams, Integer stockQuantity, DisclosureSubmission disclosure,
                com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation terms) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams, stockQuantity,
                    disclosure, terms, null);
        }

        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams, Integer stockQuantity, DisclosureSubmission disclosure) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams, stockQuantity, disclosure, null);
        }

        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams, Integer stockQuantity) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams, stockQuantity, null);
        }

        /** 老签名（12 参）：重量 null = 卖家没填，落库为 0。 */
        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, null, DEFAULT_STOCK_QUANTITY);
        }

        public PublishListing(long tenantId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Money price, String category,
                List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy, boolean anonymous,
                String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams) {
            this(tenantId, title, description, conditionLevel, price, category, mediaIds, contactPolicy,
                    anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams, DEFAULT_STOCK_QUANTITY);
        }

        /** 落库值：null（没填）= 0，负数与超上限交给聚合构造器拒（同一套不变式只在一处）。 */
        public int weightGramsOrZero() {
            return weightGrams == null ? 0 : weightGrams;
        }

        public int stockQuantityOrDefault() {
            return stockQuantity == null ? DEFAULT_STOCK_QUANTITY : stockQuantity;
        }
    }

    /** 卖家下架（或管理员违规下架）命令。 */
    public record RemoveListing(long tenantId, PublicId listingId, String approvalRef) {
    }

    /** 卖家重新上架命令（P2-4）：下架商品回 ON_SALE（或 REVIEWING，审核开关裁决）。 */
    public record RelistListing(long tenantId, PublicId listingId, Long expectedVersion,
                                List<PublicId> mediaIds, DisclosureSubmission disclosure,
                                com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation terms) {
        public RelistListing(long tenantId, PublicId listingId, Long expectedVersion,
                List<PublicId> mediaIds, DisclosureSubmission disclosure) {
            this(tenantId, listingId, expectedVersion, mediaIds, disclosure, null);
        }
        public RelistListing(long tenantId, PublicId listingId) {
            this(tenantId, listingId, null, null, null);
        }

        public RelistListing {
            mediaIds = mediaIds == null ? null : List.copyOf(mediaIds);
            Invariant.check(expectedVersion != null || (mediaIds == null && disclosure == null),
                    ErrorCode.VALIDATION_FAILED, "补填披露或修改照片时必须提供原商品版本");
        }

        private String fingerprint() {
            return termsFingerprint(RequestFingerprint.of(tenantId, listingId, expectedVersion, mediaIds, disclosure), terms);
        }
    }

    /** 卖家删除命令（P2-4）：REMOVED 商品软删（deleted_at），仅卖家本人。 */
    public record DeleteListing(long tenantId, PublicId listingId) {
    }

    /**
     * 卖家编辑命令（契约 {@code SecondhandListingUpdateRequest}，V65 批次）：字段全可空，
     * null = 不改。没有 nextState 字段——是否重审由本服务按租户审核开关计算，
     * 请求方无权选择"编辑后要不要过审"。
     */
    public record UpdateListing(long tenantId, PublicId listingId, String title, String description,
                                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor,
                                String currency, String category, java.util.List<PublicId> mediaIds,
                                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous,
                                String tradeLocation, Long originalPriceMinor,
                                SecondhandListing.TradeMode tradeMode, Integer weightGrams, Boolean clearOriginalPrice,
                                StockAdjustment stockAdjustment, DisclosureSubmission disclosure,
                                PublicId campusId, Boolean clearCampus) {

        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy,
                Boolean anonymous, String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams, Boolean clearOriginalPrice, StockAdjustment stockAdjustment,
                DisclosureSubmission disclosure) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams,
                    clearOriginalPrice, stockAdjustment, disclosure, null, null);
        }

        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, List<PublicId> mediaIds, SecondhandListing.ContactPolicy contactPolicy,
                Boolean anonymous, String tradeLocation, Long originalPriceMinor, SecondhandListing.TradeMode tradeMode,
                Integer weightGrams, Boolean clearOriginalPrice, StockAdjustment stockAdjustment) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode, weightGrams,
                    clearOriginalPrice, stockAdjustment, null);
        }

        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, java.util.List<PublicId> mediaIds,
                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous, String tradeLocation,
                Long originalPriceMinor, SecondhandListing.TradeMode tradeMode, Integer weightGrams,
                Boolean clearOriginalPrice) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode,
                    weightGrams, clearOriginalPrice, null);
        }

        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, java.util.List<PublicId> mediaIds,
                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous, String tradeLocation,
                Long originalPriceMinor, SecondhandListing.TradeMode tradeMode, Integer weightGrams) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode,
                    weightGrams, null);
        }

        /** 老签名（14 参）：重量 null = 不改。 */
        public UpdateListing(long tenantId, PublicId listingId, String title, String description,
                SecondhandListing.ConditionLevel conditionLevel, Long priceAmountMinor, String currency,
                String category, java.util.List<PublicId> mediaIds,
                SecondhandListing.ContactPolicy contactPolicy, Boolean anonymous, String tradeLocation,
                Long originalPriceMinor, SecondhandListing.TradeMode tradeMode) {
            this(tenantId, listingId, title, description, conditionLevel, priceAmountMinor, currency, category,
                    mediaIds, contactPolicy, anonymous, tradeLocation, originalPriceMinor, tradeMode, null);
        }

        /** null = 不修改媒体；非 null 时防御性拷贝（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public UpdateListing {
            mediaIds = mediaIds == null ? null : java.util.List.copyOf(mediaIds);
        }

        @Override
        public java.util.List<PublicId> mediaIds() {
            return mediaIds == null ? null : java.util.List.copyOf(mediaIds);
        }
    }

    public record DisclosureSubmission(int templateVersion, List<SecondhandListing.DisclosureAnswer> answers) {
        public DisclosureSubmission {
            answers = List.copyOf(answers);
            Invariant.check(templateVersion > 0 && answers.size() <= 20, ErrorCode.VALIDATION_FAILED,
                    "披露版本必须为正数，且最多提交 20 个字段");
        }
    }

    public record StockAdjustment(long listingVersion, int expectedAvailable, int available) {
        public StockAdjustment {
            Invariant.check(listingVersion >= 0 && expectedAvailable >= 0, ErrorCode.VALIDATION_FAILED,
                    "库存调整的商品版本与原余量必须为非负整数");
            requireStockQuantity(available);
        }
    }

    /** 游标翻页参数：契约的 {@code limit} 允许 1~100，越界即 400 而不是静默钳制。 */
    public record ListingPage(String cursor, int limit, SecondhandListingRepository.SellerState sellerState) {

        public ListingPage(String cursor, int limit) {
            this(cursor, limit, null);
        }

        public ListingPage {
            if (limit < 1 || limit > MAX_PUBLIC_PAGE_SIZE) {
                throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + limit);
            }
        }
    }

    // ------------------------------------------------------------------ 命令

    /**
     * 发布商品。同一幂等键重放返回首次那条商品，不产生第二条在架记录。
     *
     * @param idempotencyKey 契约 {@code Idempotency-Key} 头，缺失即 400（发布不是可静默重试的读操作）
     */
    public SecondhandListing publish(ActiveTenant actor, PublishListing command, IdempotencyKey idempotencyKey) {
        return publish(actor, command, idempotencyKey, com.feige.v2.commerce.port.SecondhandSellerTermsPort.Action.PUBLISH);
    }

    private SecondhandListing publish(ActiveTenant actor, PublishListing command, IdempotencyKey idempotencyKey,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort.Action action) {
        Objects.requireNonNull(actor, "actor");
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_PUBLISH);
        // 二手发布总开关（commerce.secondhandPublishEnabled）：0=关闭发布。在任何参数校验/占幂等键/落商品/
        // 额度复核之前短路如实抛 CONFLICT，绝不占着键没商品。默认 true=行为不变。
        if (!publishEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("二手商品发布当前关闭，请稍后再试");
        }
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        requireStockQuantity(command.stockQuantityOrDefault());
        Invariant.check(!command.anonymous(), ErrorCode.VALIDATION_FAILED,
                "二手商品不能匿名发布");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED, "发布商品必须携带 Idempotency-Key");
        // 欠款闸门（V177，V179 起只对历史行生效）：未清偿的售后欠款没结清之前不许发布新商品。
        // 否则"卖了不还、换一件接着卖"就是最省事的逃债路径（设计文档 §12.2 的三道前置拦截之一）。
        // V179 停止记账后新订单不再产生欠款，这道闸只剩拦截改造前已入账的历史欠款。
        // 放在占幂等键之前：被拒的这次不占键，结清后同一键可直接重试。
        if (sellerDebts != null) {
            com.feige.v2.kernel.money.Money owed =
                    sellerDebts.outstandingOfSeller(actor.tenantId(), actor.actorId(),
                            com.feige.v2.kernel.money.Money.CNY);
            Invariant.check(!owed.isPositive(), ErrorCode.CONFLICT,
                    "你有 " + owed + " 的历史二手售后欠款未结清（改造前已记账，买家退款尚未到账），结清前不能发布新商品");
        }
        actor.requireSameTenant(command.tenantId());
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PUBLISH);
        // 发布链是"占幂等键 → insert 商品 → ensureStock → 额度复核 → 补偿/结算"的多步写，
        // 任一半独立提交都会留下残局：占着键却没商品、或有商品却没结算键。整个占键→结算段共用一个事务。
        return unitOfWork.inTransaction(() -> publishInTx(actor, command, scopedKey, action));
    }

    private SecondhandListing publishInTx(ActiveTenant actor, PublishListing command, String scopedKey,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort.Action action) {
        if (!command.mediaIds().isEmpty()) {
            mediaPort.requireAttachableImages(actor.tenantId(), actor.actorId(), command.mediaIds());
        }
        String fingerprint = listingFingerprint(command);
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的发布仍在执行中，请稍后以同一键重试");
            if (existing.get().tenantId() != actor.tenantId()) {
                // 他校的同一幂等键不算重放，也不能把对方商品的存在性透出去：判不存在，而不是 403。
                throw notFound(existing.get().resultId());
            }
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            // 重放路径同样补种库存行：历史数据里"有商品无库存行"的断链由发布重放自愈。
            ensureStock(existing.get().resultId(), actor.tenantId(), command.stockQuantityOrDefault());
            return load(existing.get().resultId(), actor.tenantId());
        }
        SecondhandGlobalSettings global = policy.settings(command.tenantId());
        var disclosure = validateDisclosure(global, command.category(), command.mediaIds().size(), command.disclosure());
        PublicId listingId = identifiers.nextPublicId();
        Instant now = time.now();
        var terms = sellerTerms == null ? null : sellerTerms.current(true);
        var accepted = validateSellerTerms(terms, command.terms());
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PUBLISH, listingId, now, null, fingerprint)),
                ErrorCode.CONFLICT, "发布请求正在处理中，请以同一幂等键重试");

        // 准入与额度在占有幂等键之后判定：并发双击只有一个键能占到，超额的这次以明确错误码失败。
        // 事务边界下，抛错即回滚本次占有——失败后同一键可立即重试，不留下悬挂的键。
        try {
            policy.assertCanPublish(actor);
        } catch (V2Exception e) {
            // 发布结果计数：准入拒绝按认证/额度分面（观测发布成功率与认证阻断率的直接口径）
            if (e.errorCode() == ErrorCode.QUOTA_EXCEEDED) {
                metrics.quotaExceeded("secondhand");
            }
            metrics.secondhandListingPublish(
                    e.errorCode() == ErrorCode.QUOTA_EXCEEDED ? "quota_exceeded" : "not_certified");
            throw e;
        }

        if (command.price().isZero()) {
            global.operational().freeGiftPolicy().requireAllowed(command.category());
        }
        requireFreeGiftHandoff(command.price(), command.originalPriceMinor(), command.tradeMode());
        requireStockQuantity(command.stockQuantityOrDefault());
        // 审核开关读全局设置（配置驱动）：开启=REVIEWING 等管理员决策，关闭=发布即上架
        boolean reviewRequired = global.moderation().reviewEnabled();
        requirePublishBounds(global.operational().publishBounds(), command.price(),
                command.originalPriceMinor(), command.mediaIds().size(), command.weightGramsOrZero());
        if (command.campusId() != null) requireCampusService().requireEnabled(actor.tenantId(), command.campusId());
        SecondhandListing published = SecondhandListing.publish(new SecondhandListing.NewListing(listingId,
                command.tenantId(), actor.actorId(), command.title(), command.description(),
                command.conditionLevel(), command.price(), command.category(), command.mediaIds(),
                command.contactPolicy(), command.anonymous(), reviewRequired, now, command.tradeLocation(),
                command.originalPriceMinor() == null ? null
                        : Money.ofMinor(command.originalPriceMinor(), Money.CNY),
                command.tradeMode(), command.weightGramsOrZero(), command.campusId()), disclosure);
        if (!listings.insert(published)) {
            // 主键撞车只可能是同一次发布被另一个实例抢先落库（ID 由幂等记录预生成），直接返回既有事实。
            SecondhandListing concurrent = load(published.listingId(), command.tenantId());
            ensureStock(concurrent.listingId(), command.tenantId(), command.stockQuantityOrDefault());
            idempotency.complete(scopedKey, concurrent.listingId(), time.now());
            return concurrent;
        }
        if (terms != null) sellerTerms.record(actor, published, action, terms, accepted, now);
        ensureStock(published.listingId(), command.tenantId(), command.stockQuantityOrDefault());

        // V41 并发收口：前置检查(count-then-act)存在窄窗口竞态——同卖家并发双发都拿到
        // "额度内"的旧计数后双双落库。落库后以服务端口径复核在线额度，超限即放弃本次发布并以
        // QUOTA_EXCEEDED 拒绝；事务边界下"放弃"= 抛错回滚（把自己的插入一并抹掉，不留残行），
        // 下面额外的 CAS 下架是给无事务台架的兜底，也让"已被并发方推进"的边界可判。
        // REVIEWING 不计入在线额度,无需补偿。
        if (published.state() == SecondhandListing.State.ON_SALE) {
            if (policy.exceedsOnlineQuota(actor)) {
                SecondhandListing withdrawn =
                        published.remove(published.state(), published.version(), time.now());
                if (listings.compareAndSet(withdrawn, published.state(), published.version())) {
                    // CAS 成功：确实把自己刚插入的这件撤下来了 → 以超额拒绝（真实事务下抛错即回滚整段）。
                    idempotency.abandon(scopedKey);
                    metrics.quotaExceeded("secondhand");
                    metrics.secondhandListingPublish("quota_exceeded");
                    throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（并发保护，请稍后重试）");
                }
                // CAS 落败 = 这件刚发布的商品已被并发方推进（如被下单锁为 LOCKED）：它已是真实成交事实，
                // 不能当作"超额失败"抹掉——按实际状态放行并结算幂等键（而不是无条件 abandon + 报超额）。
                SecondhandListing actual = load(published.listingId(), command.tenantId());
                idempotency.complete(scopedKey, actual.listingId(), time.now());
                metrics.secondhandListingPublish("ok");
                return actual;
            }
        }
        idempotency.complete(scopedKey, published.listingId(), time.now());
        metrics.secondhandListingPublish("ok");
        return published;
    }

    private void ensureStock(PublicId listingId, long tenantId, int available) {
        requireStockQuantity(available);
        reservations.ensureStock(listingId, tenantId, available);
    }

    private static String listingFingerprint(PublishListing command) {
        Object[] originalFields = {command.tenantId(), command.title(), command.description(),
                command.conditionLevel(), command.price(), command.category(), command.mediaIds(),
                command.contactPolicy(), command.anonymous(), command.tradeLocation(),
                command.originalPriceMinor(), command.tradeMode(), command.weightGrams()};
        // Preserve the pre-multistock fingerprint for existing clients and persisted idempotency records.
        if (command.stockQuantityOrDefault() != DEFAULT_STOCK_QUANTITY) {
            originalFields = java.util.Arrays.copyOf(originalFields, originalFields.length + 1);
            originalFields[originalFields.length - 1] = command.stockQuantityOrDefault();
        }
        String base = RequestFingerprint.of(originalFields);
        if (command.campusId() != null) base = RequestFingerprint.of(base, "campus", command.campusId());
        return termsFingerprint(command.disclosure() == null ? base : RequestFingerprint.of(base, command.disclosure()),
                command.terms());
    }

    private static String termsFingerprint(String base,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation terms) {
        if (terms == null) return base;
        return RequestFingerprint.of(base, terms.policyRevision(), terms.reviewedRevisionIds().stream().sorted().toList(),
                terms.consentedRevisionIds().stream().sorted().toList());
    }

    private static java.util.Set<String> validateSellerTerms(
            com.feige.v2.commerce.port.SecondhandSellerTermsPort.Policy policy,
            com.feige.v2.commerce.port.SecondhandSellerTermsPort.Confirmation confirmation) {
        if (policy == null || policy.terms().isEmpty() && confirmation == null) return java.util.Set.of();
        var current = policy.terms().stream().map(com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term::revisionId)
                .collect(java.util.stream.Collectors.toSet());
        var reviewed = confirmation == null ? List.<String>of() : confirmation.reviewedRevisionIds();
        Invariant.check(confirmation != null && confirmation.policyRevision() == policy.revision()
                        && reviewed.size() == current.size() && current.equals(new java.util.HashSet<>(reviewed)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "发布规则已变更，请刷新并核对适用条款");
        var required = policy.terms().stream().filter(com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term::explicitConsentRequired)
                .map(com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term::revisionId)
                .collect(java.util.stream.Collectors.toSet());
        var accepted = confirmation == null ? List.<String>of() : confirmation.consentedRevisionIds();
        Invariant.check(accepted.size() == required.size() && required.equals(new java.util.HashSet<>(accepted)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "请明确同意当前需要确认的发布条款");
        return java.util.Set.copyOf(accepted);
    }

    private static void requireStockQuantity(int quantity) {
        Invariant.check(quantity >= 1 && quantity <= MAX_STOCK_QUANTITY, ErrorCode.VALIDATION_FAILED,
                "商品库存数量必须在 1~" + MAX_STOCK_QUANTITY + " 件之间");
    }

    public Integer stockRemaining(long tenantId, PublicId listingId) {
        return reservations.availableStock(listingId, tenantId);
    }

    public java.util.Map<PublicId, Integer> stocksRemaining(long tenantId, List<PublicId> listingIds) {
        return reservations.availableStock(tenantId, listingIds);
    }

    public Instant confirmStillOnSale(ActiveTenant actor, PublicId listingId, IdempotencyKey key) {
        String scopedKey = key.scopedTo(actor.actorId(), ACTION_CONFIRM_ON_SALE);
        String fingerprint = RequestFingerprint.of(actor.tenantId(), listingId);
        return unitOfWork.inTransaction(() -> {
            var current = listings.findByIdInTenantForUpdate(listingId, actor.tenantId())
                    .orElseThrow(() -> notFound(listingId));
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能确认自己发布的商品仍在售");
            var replay = idempotency.lookup(scopedKey);
            if (replay.isPresent()) {
                var claim = replay.get();
                RequestFingerprint.requireSame(claim, fingerprint);
                Invariant.check(claim.completed(), ErrorCode.CONFLICT, "同一在售确认正在处理中");
                return claim.completedAt();
            }
            requireAction(actor, listingId, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_EDIT);
            Invariant.check(current.purchasable() && !current.anonymous(), ErrorCode.CONFLICT,
                    "只有实名在售且可购买的商品可以确认");
            Invariant.check(reservations.availableStock(listingId, actor.tenantId()) > 0, ErrorCode.CONFLICT,
                    "商品没有可售库存");
            Instant now = time.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var prior = current.lastConfirmedOnSaleAt();
            Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                            actor.tenantId(), ACTION_CONFIRM_ON_SALE, listingId, now, null, fingerprint)),
                    ErrorCode.CONFLICT, "同一在售确认正在处理中");
            Instant confirmedAt = prior != null && !now.isAfter(prior) ? prior : now;
            if (!confirmedAt.equals(prior)) {
                Invariant.check(listings.recordSaleConfirmation(actor.tenantId(), listingId, confirmedAt),
                        ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "商品状态已变化，请刷新");
            }
            idempotency.complete(scopedKey, listingId, confirmedAt);
            return confirmedAt;
        });
    }

    public Instant markSoldOffline(ActiveTenant actor, PublicId listingId, long listingVersion, IdempotencyKey key) {
        String scopedKey = key.scopedTo(actor.actorId(), ACTION_SOLD_OFFLINE);
        String fingerprint = RequestFingerprint.of(actor.tenantId(), listingId, listingVersion);
        return unitOfWork.inTransaction(() -> {
            long tenantId = actor.tenantId();
            var current = listings.findByIdInTenantForUpdate(listingId, tenantId)
                    .orElseThrow(() -> notFound(listingId));
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能标记自己的商品线下售出");
            var replay = idempotency.lookup(scopedKey);
            if (replay.isPresent()) {
                var claim = replay.get();
                RequestFingerprint.requireSame(claim, fingerprint);
                Invariant.check(claim.completed(), ErrorCode.CONFLICT, "线下售出正在处理中");
                return claim.completedAt();
            }
            requireAction(actor, listingId, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_SOLD_OFFLINE);
            Invariant.check(current.purchasable() && !current.anonymous(), ErrorCode.CONFLICT,
                    "只有实名在售商品可以标记线下售出");
            Invariant.check(current.version() == listingVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "商品已经修改，请刷新后重新确认");
            Invariant.check(!orders.hasPendingOrderForListing(tenantId, listingId), ErrorCode.CONFLICT,
                    "商品有未结束的平台订单，请处理完成后再标记线下售出");
            requireNoExclusiveOffer(current, time.now());
            int available = reservations.availableStock(listingId, tenantId);
            Invariant.check(available > 0, ErrorCode.CONFLICT, "商品没有可售库存");
            Instant soldAt = time.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                            tenantId, ACTION_SOLD_OFFLINE, listingId, soldAt, null, fingerprint)),
                    ErrorCode.CONFLICT, "线下售出正在处理中");
            Invariant.check(reservations.compareAndSetAvailable(listingId, tenantId, available, 0),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "可售库存已经改变，请刷新后重新确认");
            Invariant.check(listings.recordOfflineSale(tenantId, listingId, listingVersion, soldAt),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "商品状态已经改变，请刷新后重新确认");
            idempotency.complete(scopedKey, listingId, soldAt);
            return soldAt;
        });
    }

    /**
     * 卖家下架（或平台管理员违规下架）：ON_SALE/LOCKED → REMOVED，终态不可复活。
     *
     * <p>管理员分支必须带审批引用，与订单侧强操作同一口径——否则"谁的举报点了下架"在库里没有任何痕迹
     * 能回答（商品没有 StateMove 审计，见 {@code AuditTrailPort} 需要三条状态轴的约束）。
     */
    public SecondhandListing remove(ActiveTenant actor, RemoveListing command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = loadCommandForUpdate(actor, command.listingId(), command.tenantId());
            boolean owner = current.sellerId().equals(actor.actorId());
            if (!owner) {
                Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "只能下架自己的商品");
                Invariant.requireText(command.approvalRef(), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                        "管理员下架他人商品必须携带审批引用");
            }
            Instant now = time.now();
            // 卖家本人不得下架已被下单锁单（LOCKED）的商品：买家正在付款窗口，此时下架会让订单
            // 侧后续的 markSold(LOCKED)/releaseToOnSale(LOCKED) 全部 CAS 失败，付款确认断链。
            // 管理员违规下架（带 approvalRef）不在此限——那是监管强操作，订单侧另有对账。
            if (owner && current.state() == SecondhandListing.State.LOCKED) {
                throw ErrorCode.CONFLICT.of("商品已有进行中的订单，请等待买家付款或取消后再下架");
            }
            if (owner) requireNoExclusiveOffer(current, now);
            SecondhandListing removed = current.remove(current.state(), current.version(), now);
            if (!listings.compareAndSet(removed, current.state(), current.version())) {
                SecondhandListing concurrent = load(removed.listingId(), actor.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下架条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            return removed;
        });
    }

    /**
     * 卖家重新上架（P2-4）：REMOVED → ON_SAE/REVIEWING。
     *
     * <p>只允许卖家本人（下架是卖家自己的决定，没有"他人帮我上架"的场景）；目标态按租户审核开关
     * 裁决（开启 = REVIEWING 重新过审，与编辑同一口径）。回到 ON_SALE 会重新占在线额度：
     * CAS 落库后以服务端口径复核，超限即回退为 REMOVED 并 QUOTA_EXCEEDED（与发布同一补偿形状）。
     */
    public SecondhandListing relist(ActiveTenant actor, RelistListing command) {
        return relist(actor, command, null);
    }

    public SecondhandListing relist(ActiveTenant actor, RelistListing command, IdempotencyKey key) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        actor.requireSameTenant(command.tenantId());
        String scopedKey = key == null ? null : key.scopedTo(actor.actorId(), ACTION_RELIST);
        String fingerprint = command.fingerprint();
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = listings.findByIdInTenantForUpdate(command.listingId(), actor.tenantId())
                    .orElseThrow(() -> notFound(command.listingId()));
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能重新上架自己的商品");
            if (scopedKey != null) {
                var replay = idempotency.lookup(scopedKey);
                if (replay.isPresent()) {
                    RequestFingerprint.requireSame(replay.get(), fingerprint);
                    Invariant.check(replay.get().completed(), ErrorCode.CONFLICT, "同一重新上架请求正在处理中");
                    return current;
                }
            }
            Invariant.check(publishEnabled.getAsBoolean(), ErrorCode.ACCESS_DENIED, "学校已停止二手发布");
            requireAction(actor, current.listingId(),
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_RELIST);
            Invariant.check(current.takedownAt() == null, ErrorCode.CONFLICT, "违规下架商品不能直接重新上架");
            Invariant.check(!current.anonymous(), ErrorCode.CONFLICT, "历史匿名商品必须由原作者确认实名重发");
            Invariant.check(current.state() == SecondhandListing.State.REMOVED, ErrorCode.CONFLICT,
                    "只有下架商品可以重新上架");
            requireRelistVersion(current, command.expectedVersion());
            if (current.saleExpiredAt() != null) {
                Invariant.check(current.category() == null || expiryRelistCategoryEnabled.test(current.category()),
                        ErrorCode.CONFLICT, "原类目已停用，请选择当前类目后发布新商品");
                policy.assertCanPublish(actor);
            }
            SecondhandGlobalSettings global = policy.settings(actor.tenantId());
            if (current.price().isZero()) {
                global.operational().freeGiftPolicy().requireAllowed(current.category());
            }
            SecondhandListing.State target = global.moderation().reviewEnabled()
                    ? SecondhandListing.State.REVIEWING
                    : SecondhandListing.State.ON_SALE;
            List<PublicId> media = command.mediaIds() == null ? current.mediaIds() : command.mediaIds();
            if (command.mediaIds() != null) {
                Invariant.check(media.size() <= global.operational().publishBounds().maxMedia(),
                        ErrorCode.VALIDATION_FAILED, "商品图片数量超出当前学校发布上限");
            }
            String disclosureCategory = current.categoryDisclosure().templateVersion() > 0
                    && current.categoryDisclosure().templateCode() != null
                    ? current.categoryDisclosure().templateCode() : current.category();
            var activeTemplate = activeDisclosureTemplate(global, disclosureCategory);
            boolean submitDisclosure = command.disclosure() != null || activeTemplate != null && activeTemplate.enabled();
            var disclosure = submitDisclosure
                    ? validateDisclosure(global, disclosureCategory, media.size(), command.disclosure())
                    : current.categoryDisclosure();
            if (!media.isEmpty() && (command.mediaIds() != null || disclosure.templateVersion() > 0)) {
                mediaPort.requireAttachableImages(actor.tenantId(), actor.actorId(), media);
            }
            Instant now = time.now();
            var terms = sellerTerms == null ? null : sellerTerms.current(true);
            var accepted = validateSellerTerms(terms, command.terms());
            SecondhandListing relisted = current.relistTo(current.state(), current.version(), target, now, media, disclosure);
            if (scopedKey != null) {
                Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                                actor.tenantId(), ACTION_RELIST, current.listingId(), now, null, fingerprint)),
                        ErrorCode.CONFLICT, "同一重新上架请求正在处理中");
            }
            if (!listings.compareAndSet(relisted, current.state(), current.version())) {
                SecondhandListing concurrent = load(relisted.listingId(), actor.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("重新上架条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            if (terms != null) sellerTerms.record(actor, relisted,
                    com.feige.v2.commerce.port.SecondhandSellerTermsPort.Action.RELIST, terms, accepted, now);
            // 回到 ON_SALE 才占额度；REVIEWING 不计入在线额度，无需复核。
            if (target == SecondhandListing.State.ON_SALE) {
                if (policy.exceedsOnlineQuota(actor)) {
                    SecondhandListing withdrawn =
                            relisted.remove(relisted.state(), relisted.version(), now);
                    if (listings.compareAndSet(withdrawn, relisted.state(), relisted.version())) {
                        metrics.quotaExceeded("secondhand");
                        throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（并发保护，请稍后重试）");
                    }
                    // CAS 落败 = 刚上架的商品已被并发方推进（被下单锁定等），按实际状态放行。
                    relisted = load(relisted.listingId(), actor.tenantId());
                }
            }
            if (scopedKey != null) idempotency.complete(scopedKey, relisted.listingId(), time.now());
            return relisted;
        });
    }

    /**
     * 作者明确选择实名重发历史匿名商品：旧商品及其订单/会话身份事实保持原样，创建新商品并
     * 在同一事务中保存不可变来源映射与同意版本。一个来源商品最多生成一条实名副本。
     */
    public SecondhandListing republishAnonymous(ActiveTenant actor, PublicId sourceListingId,
                                                 IdempotencyKey idempotencyKey) {
        return republishAnonymous(actor, new RelistListing(actor.tenantId(), sourceListingId), idempotencyKey);
    }

    public SecondhandListing republishAnonymous(ActiveTenant actor, RelistListing command, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(actor, "actor");
        actor.requireSameTenant(command.tenantId());
        PublicId sourceListingId = Objects.requireNonNull(command.listingId(), "sourceListingId");
        Invariant.requireNonNull(idempotencyKey, ErrorCode.VALIDATION_FAILED,
                "历史匿名商品实名重发必须携带 Idempotency-Key");
        Invariant.check(legacyRepublishPort != null, ErrorCode.CAPABILITY_NOT_CONFIGURED,
                "历史匿名商品实名重发记录能力未配置");
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_LEGACY_REPUBLISH);
        String fingerprint = command.fingerprint();
        requireAction(actor, sourceListingId,
                com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_RELIST);
        return unitOfWork.inTransaction(() -> {
            SecondhandListing source = listings.findByIdInTenantForUpdate(sourceListingId, actor.tenantId())
                    .orElseThrow(() -> notFound(sourceListingId));
            Invariant.check(source.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能由原发布者实名重发历史匿名商品");
            Invariant.check(source.anonymous(), ErrorCode.CONFLICT, "该商品不是历史匿名商品");
            Invariant.check(source.state() == SecondhandListing.State.REMOVED, ErrorCode.CONFLICT,
                    "历史匿名商品须先下架才能实名重发");

            var replay = idempotency.lookup(scopedKey);
            if (replay.isPresent()) {
                RequestFingerprint.requireSame(replay.get(), fingerprint);
                Invariant.check(replay.get().completed(), ErrorCode.CONFLICT, "同一实名重发请求正在处理中");
                return load(replay.get().resultId(), actor.tenantId());
            }
            var existing = legacyRepublishPort.findBySource(actor.tenantId(), sourceListingId);
            if (existing.isPresent()) {
                Invariant.check(existing.get().sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                        "只有原发布者可以读取实名重发结果");
                return load(existing.get().republishedListingId(), actor.tenantId());
            }

            requireRelistVersion(source, command.expectedVersion());
            Instant now = time.now();
            Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                            actor.tenantId(), ACTION_LEGACY_REPUBLISH, sourceListingId, now, null, fingerprint)),
                    ErrorCode.CONFLICT, "同一实名重发请求正在处理中");
            SecondhandGlobalSettings currentSettings = policy.settings(actor.tenantId());
            SecondhandListing republished = source.republishAsIdentified(identifiers.nextPublicId(), now,
                    currentSettings.moderation().reviewEnabled());
            // 复用普通发布通道的认证、发布开关、禁欠款、字段边界、媒体/金额不变式、在线额度及库存初始化；
            // 专用 key 作用域确保同一客户端请求重试返回同一个新商品。
            PublishListing copy = new PublishListing(actor.tenantId(), republished.title(), republished.description(),
                    republished.conditionLevel(), republished.price(), republished.category(),
                    command.mediaIds() == null ? republished.mediaIds() : command.mediaIds(),
                    republished.contactPolicy(), false, republished.tradeLocation(),
                    republished.originalPrice() == null ? null : republished.originalPrice().minor(),
                    republished.tradeMode(), republished.weightGrams(), DEFAULT_STOCK_QUANTITY, command.disclosure(), command.terms());
            IdempotencyKey publishKey = IdempotencyKey.of(RequestFingerprint.of(
                    ACTION_LEGACY_REPUBLISH, actor.tenantId(), sourceListingId, idempotencyKey.value()));
            SecondhandListing created = publish(actor, copy, publishKey,
                    com.feige.v2.commerce.port.SecondhandSellerTermsPort.Action.LEGACY_REPUBLISH);
            boolean recorded = legacyRepublishPort.insert(new com.feige.v2.commerce.port
                    .SecondhandLegacyRepublishPort.ConsentRecord(actor.tenantId(), sourceListingId,
                    created.listingId(), actor.actorId(), source.version(), LEGACY_ANONYMOUS_REPUBLISH_CONSENT_VERSION,
                    time.now()));
            Invariant.check(recorded, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "该历史匿名商品已被另一请求实名重发，请刷新商品列表");
            idempotency.complete(scopedKey, created.listingId(), time.now());
            return created;
        });
    }

    private static void requireRelistVersion(SecondhandListing current, Long expectedVersion) {
        Invariant.check(expectedVersion == null || current.version() == expectedVersion,
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "原商品已修改，请刷新并重新核对披露内容");
    }

    /**
     * 卖家删除自己的下架商品（P2-4）：软删（{@code deleted_at}），只允许 REMOVED 状态。
     *
     * <p>软删后全部读路径的 {@code deleted_at IS NULL} 固定过滤自动生效，商品从"我发布的"等所有视图
     * 消失；删除是物理不可见而不是状态机迁移，因此不占用 ON_SALE 额度复核。他人商品 403；
     * 非 REMOVED（在售/已售/审核中）商品 409——在售商品请先下架，已售历史不可删（成交事实要留痕）。
     */
    public SecondhandListing delete(ActiveTenant actor, DeleteListing command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = loadCommand(actor, command.listingId(), command.tenantId());
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                    "只能删除自己的商品");
            Invariant.check(current.state() == SecondhandListing.State.REMOVED, ErrorCode.CONFLICT,
                    "只有已下架的商品可以删除，当前状态: " + current.state());
            Invariant.check(current.takedownAt() == null, ErrorCode.CONFLICT, "违规下架商品需保留处置记录");
            Invariant.check(current.saleExpiredAt() == null, ErrorCode.CONFLICT,
                    "到期隐藏的商品保留历史卡片，可重新上架后再管理");
            if (!listings.softDelete(current.listingId(), actor.tenantId(),
                    SecondhandListing.State.REMOVED, current.version(), time.now())) {
                SecondhandListing concurrent = load(command.listingId(), actor.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("删除条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            return current;
        });
    }

    /**
     * 卖家编辑自己的在售商品（契约 {@code updateSecondhandListing}，V65 批次）。
     *
     * <p>判定次序固定：<b>owner 校验先于状态校验</b>——非 owner 一律 {@code ACCESS_DENIED}（403，
     * 不开放管理员通道：编辑是卖家本人对商品事实的改写，管理面没有这个入口）；非 {@code ON_SALE}
     * 商品 {@code CONFLICT}（409）。全字段 null 的命令 400：PATCH 的"不改"必须显式缺席，
     * 空请求体静默成功会让客户端把"什么都没改"当成"改成功了"。
     *
     * <p>编辑是否触发重审是租户审核开关的裁决输出：开启 = 商品回到 {@code REVIEWING}
     * （校内列表暂不可见，审核通过后再上架），关闭 = 保持 {@code ON_SALE}。写路径走
     * {@link SecondhandListingRepository#updateFields} 的条件更新，CAS 失败即
     * {@code OPTIMISTIC_LOCK_CONFLICT}——并发编辑/下架/成交必有一方失败。
     *
     * <p>幂等键必填（契约强制），但本用例不再做键占有：编辑是条件更新，同一命令重放要么命中
     * 同一版本再次生效（同一结果），要么 CAS 失败（409）——不存在"重放产生第二条事实"的形态，
     * 这与发布（每次执行都造新聚合）必须占键是两种不同的幂等需求。
     */
    public SecondhandListing update(ActiveTenant actor, UpdateListing command, IdempotencyKey key) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Invariant.check(!Boolean.TRUE.equals(command.anonymous()), ErrorCode.VALIDATION_FAILED,
                "二手商品不能改为匿名");
        Invariant.requireNonNull(key, ErrorCode.VALIDATION_FAILED, "编辑商品必须携带 Idempotency-Key");
        return unitOfWork.inTransaction(() -> {
            SecondhandListing current = loadCommandForUpdate(actor, command.listingId(), command.tenantId());
            Invariant.check(current.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED, "只能编辑自己的商品");
            requireNoExclusiveOffer(current, time.now());
            Invariant.check(!current.anonymous(), ErrorCode.CONFLICT,
                    "历史匿名商品不能直接编辑，请下架后以平台账号重新发布");
            requireAction(actor, current.listingId(),
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_EDIT);
            if (command.campusId() != null && !command.campusId().equals(current.campusId())) {
                requireCampusService().requireEnabled(actor.tenantId(), command.campusId());
            }
            var stock = command.stockAdjustment();
            if (stock != null) {
                Invariant.check(stock.listingVersion() == current.version(), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                        "商品已经修改，请刷新后重新调整余量");
            }
            SecondhandGlobalSettings global = policy.settings(actor.tenantId());
            // nextState 先于聚合校验计算：先读开关再进聚合，聚合只认"ON_SALE → nextState"这一条迁移。
            SecondhandListing.State nextState = global.moderation().reviewEnabled()
                    ? SecondhandListing.State.REVIEWING
                    : SecondhandListing.State.ON_SALE;
            String category = command.category() == null ? current.category() : command.category().strip();
            List<PublicId> media = command.mediaIds() == null ? current.mediaIds() : command.mediaIds();
            boolean disclosureChanged = command.disclosure() != null || !Objects.equals(category, current.category())
                    || current.categoryDisclosure().templateVersion() != 0 && !media.equals(current.mediaIds());
            String disclosureCategory = Objects.equals(category, current.category())
                    && current.categoryDisclosure().templateCode() != null
                    ? current.categoryDisclosure().templateCode() : category;
            var disclosure = disclosureChanged
                    ? validateDisclosure(global, disclosureCategory, media.size(), command.disclosure())
                    : current.categoryDisclosure();
            SecondhandListing edited = current.edit(specOf(current, command, nextState),
                    SecondhandListing.State.ON_SALE, current.version(), time.now(), disclosure);
            if (edited.price().isZero()) {
                global.operational().freeGiftPolicy().requireAllowed(edited.category());
            }
            if (command.mediaIds() != null && !command.mediaIds().isEmpty()) {
                mediaPort.requireAttachableImages(actor.tenantId(), actor.actorId(), edited.mediaIds());
            }
            requireFreeGiftHandoff(edited.price(), edited.originalPrice() == null ? null : edited.originalPrice().minor(),
                    edited.tradeMode());
            requirePublishBounds(global.operational().publishBounds(), edited.price(),
                    edited.originalPrice() == null ? null : edited.originalPrice().minor(),
                    edited.mediaIds().size(), edited.weightGrams());
            if (!listings.updateFields(edited, current.state(), current.version())) {
                SecondhandListing concurrent = load(edited.listingId(), actor.tenantId());
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("编辑条件更新失败，商品已被并发修改: "
                        + concurrent.state() + "/v" + concurrent.version());
            }
            if (stock != null && !reservations.compareAndSetAvailable(edited.listingId(), edited.tenantId(),
                    stock.expectedAvailable(), stock.available())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("可售余量已经改变，请刷新后重新调整");
            }
            return edited;
        });
    }

    private SecondhandListing.CategoryDisclosure validateDisclosure(SecondhandGlobalSettings settings,
            String category, int mediaCount, DisclosureSubmission submission) {
        var templates = settings.categoryDisclosureTemplates();
        String code = disclosureTemplateCode(templates, category);
        return disclosurePolicy.validate(templates, code,
                submission == null ? 0 : submission.templateVersion(),
                submission == null ? List.of() : submission.answers(), mediaCount);
    }

    private SecondhandGlobalSettings.CategoryDisclosureTemplate activeDisclosureTemplate(
            SecondhandGlobalSettings settings, String category) {
        String code = disclosureTemplateCode(settings.categoryDisclosureTemplates(), category);
        var template = settings.categoryDisclosureTemplates().forCategory(code);
        return template != null && template.enabled() ? template : null;
    }

    private String disclosureTemplateCode(SecondhandGlobalSettings.CategoryDisclosureTemplates templates,
                                          String category) {
        String code = category == null ? null : category.strip();
        if (code == null || code.isEmpty() || templates.categories().isEmpty() || templates.forCategory(code) != null) {
            return code;
        }
        var matchingCodes = categoryCodesByName.apply(code).stream()
                .filter(candidate -> templates.forCategory(candidate) != null)
                .toList();
        Invariant.check(matchingCodes.size() < 2, ErrorCode.VALIDATION_FAILED,
                "类目名称对应多个披露模板，请从类目列表重新选择");
        return matchingCodes.size() == 1 ? matchingCodes.getFirst() : code;
    }

    /** 动态边界只作用于发布/编辑命令；仓储重建历史聚合仍使用原有物理硬上限。 */
    private static void requirePublishBounds(SecondhandGlobalSettings.PublishBounds bounds, Money price,
                                             Long originalPriceMinor, int mediaCount, int weightGrams) {
        Invariant.check((price.isZero() || price.minor() >= bounds.priceMinAmountMinor())
                        && (bounds.priceMaxAmountMinor() == null || price.minor() <= bounds.priceMaxAmountMinor()),
                ErrorCode.VALIDATION_FAILED, "商品价格超出当前租户发布边界");
        Invariant.check(originalPriceMinor == null || (originalPriceMinor >= bounds.priceMinAmountMinor()
                        && (bounds.priceMaxAmountMinor() == null || originalPriceMinor <= bounds.priceMaxAmountMinor())),
                ErrorCode.VALIDATION_FAILED, "商品原价超出当前租户发布边界");
        Invariant.check(mediaCount <= bounds.maxMedia(), ErrorCode.VALIDATION_FAILED,
                "商品图片最多 " + bounds.maxMedia() + " 张，收到 " + mediaCount);
        Invariant.check(weightGrams <= bounds.maxWeightGrams(), ErrorCode.VALIDATION_FAILED,
                "商品重量最多 " + bounds.maxWeightGrams() + " 克，收到 " + weightGrams);
    }

    /** 零元商品是免费赠送，当前仅支持校内面交；快递/包邮有运费资金路径，不能暗中转嫁给任一方。 */
    private static void requireFreeGiftHandoff(Money price, Long originalPriceMinor,
                                               SecondhandListing.TradeMode tradeMode) {
        if (price.isZero()) {
            Invariant.check(tradeMode == null || tradeMode == SecondhandListing.TradeMode.F2F,
                    ErrorCode.VALIDATION_FAILED, "免费赠送商品当前仅支持校内面交");
            Invariant.check(originalPriceMinor == null, ErrorCode.VALIDATION_FAILED,
                    "免费赠送商品不能设置原价");
        }
    }

    /** 命令 → 编辑规格：只覆盖非 null 字段；价格按当前币种（契约更新请求不带 currency，改价即改分值）。 */
    private static SecondhandListing.EditSpec specOf(SecondhandListing current, UpdateListing command,
                                                     SecondhandListing.State nextState) {
        Money price = command.priceAmountMinor() == null ? null
                : Money.ofMinor(command.priceAmountMinor(),
                        command.currency() == null ? current.price().currency() : command.currency());
        Money originalPrice = command.originalPriceMinor() == null ? null
                : Money.ofMinor(command.originalPriceMinor(),
                        command.currency() == null ? current.price().currency() : command.currency());
        SecondhandListing.EditSpec spec = new SecondhandListing.EditSpec(command.title(), command.description(),
                command.conditionLevel(), price, command.category(), command.mediaIds(), command.contactPolicy(),
                command.anonymous(), nextState, command.tradeLocation(), originalPrice, command.tradeMode(),
                command.weightGrams(), Boolean.TRUE.equals(command.clearOriginalPrice()), command.campusId(),
                Boolean.TRUE.equals(command.clearCampus()));
        Invariant.check(command.stockAdjustment() != null || command.disclosure() != null || !spec.changesNothing(),
                ErrorCode.VALIDATION_FAILED,
                "编辑商品至少携带一个待修改字段");
        return spec;
    }

    // ------------------------------------------------------------------ 查询

    /** "我发布的"：租户与卖家两个条件同时进 WHERE，跨校与越权各自被挡住。 */
    public CursorPage<SecondhandListing> myListings(ActiveTenant actor, ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        return page.sellerState() == null
                ? listings.findPageBySeller(actor.tenantId(), actor.actorId(), page.cursor(), page.limit())
                : listings.findPageBySeller(actor.tenantId(), actor.actorId(), page.sellerState(),
                        page.cursor(), page.limit());
    }

    /**
     * 校内浏览：只返回本校 {@code ON_SALE} 商品，可按标题/类目/成色/价格区间过滤（V65 扩展：
     * 过滤条件收进 {@link SecondhandListingRepository.ListingFilter}，keyword 与 category 都是
     * 不区分大小写子串、% 与 _ 按字面量处理，keyword 超过契约 64 码点由调用方先行 400；
     * 价格区间 min > max 在 filter 构造期即 400）。
     *
     * <p>没有"跨校浏览"入口，也没有 {@code includeRemoved} 之类的开关：商品的可见范围就是
     * 它的租户加上它自己的状态，两者都不是请求方可表达的参数。
     */
    public CursorPage<SecondhandListing> browse(ActiveTenant actor, SecondhandListingRepository.ListingFilter filter,
                                                ListingPage page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(filter, "filter");
        requireAction(actor, null, filter.keyword() == null || filter.keyword().isBlank()
                ? com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_BROWSE
                : com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_SEARCH);
        if (filter.campusId() == null) {
            return listings.findPageByTenantForBrowse(actor.tenantId(), filter, page.cursor(), page.limit());
        }
        requireCampusService().requireKnown(actor.tenantId(), filter.campusId());
        String scope = RequestFingerprint.of("secondhand-campus-browse", actor.tenantId(), filter.campusId(),
                filter.keyword(), filter.category(), filter.conditionLevel(), filter.minPriceMinor(),
                filter.maxPriceMinor(), filter.sort()) + "|";
        Instant now = time.now();
        String anchor = page.cursor() == null ? null : decodeCampusBrowseCursor(page.cursor(), scope, now);
        var result = listings.findPageByTenantForBrowse(actor.tenantId(), filter, anchor, page.limit());
        String next = result.nextCursor();
        return new CursorPage<>(result.items(), next == null ? null : browseCursors.encode(scope + next, now),
                result.hasMore());
    }

    public SecondhandCampusService.Directory campusDirectory(ActiveTenant actor) {
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_BROWSE);
        return requireCampusService().directory(actor.tenantId(), true);
    }

    private SecondhandCampusService requireCampusService() {
        return Invariant.requireNonNull(campuses, ErrorCode.CAPABILITY_NOT_CONFIGURED, "二手校区目录未配置");
    }

    private String decodeCampusBrowseCursor(String cursor, String scope, Instant now) {
        try {
            String decoded = browseCursors.decode(cursor, now);
            Invariant.check(decoded.startsWith(scope), ErrorCode.VALIDATION_FAILED, "请使用当前筛选条件的游标");
            return decoded.substring(scope.length());
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("校区筛选游标已失效，请重新加载", malformed);
        }
    }

    public record HomePage(CursorPage<SecondhandListing> page, java.util.Map<PublicId, String> badges) {
        public HomePage {
            badges = java.util.Map.copyOf(badges);
        }
    }

    public HomePage browseHome(ActiveTenant actor, ListingPage page) {
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_BROWSE);
        var display = policy.settings(actor.tenantId()).operational().homeDisplay();
        boolean plainCursor = page.cursor() != null && PublicId.isValid(page.cursor());
        if (!display.active() || plainCursor) {
            if (page.cursor() != null && !plainCursor) throw SecondhandHomeFeed.changed();
            return new HomePage(listings.findPageByTenantForBrowse(actor.tenantId(), null, page.cursor(), page.limit()),
                    java.util.Map.of());
        }
        Invariant.check(homeFeed != null, ErrorCode.CAPABILITY_NOT_CONFIGURED, "首页推荐未装配");
        return homeFeed.page(actor.tenantId(), display, page.cursor(), page.limit(), time.now());
    }

    public List<Campaign> activeCampaigns(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_BROWSE);
        return visibleCampaigns(actor.tenantId(), policy.settings(actor.tenantId()).campaignSchedule().activeAt(time.now()));
    }

    /** Enabled campaigns that have not ended, including windows students may subscribe to before launch. */
    public List<Campaign> subscribableCampaigns(ActiveTenant actor) {
        return subscribableCampaigns(actor, time.now());
    }

    private List<Campaign> subscribableCampaigns(ActiveTenant actor, Instant now) {
        Objects.requireNonNull(actor, "actor");
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_BROWSE);
        var candidates = policy.settings(actor.tenantId()).campaignSchedule().campaigns().stream()
                .filter(campaign -> campaign.enabled() && now.isBefore(campaign.endsAt()))
                .sorted(java.util.Comparator.comparing(Campaign::startsAt).thenComparing(Campaign::key)).toList();
        return visibleCampaigns(actor.tenantId(), candidates);
    }

    public record CampaignPage(Campaign campaign, List<SecondhandListing> items) {
        public CampaignPage {
            items = List.copyOf(items);
        }
    }

    public CampaignPage browseCampaign(ActiveTenant actor, String key) {
        Campaign campaign = activeCampaigns(actor).stream().filter(item -> item.key().equals(key)).findFirst()
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该校园专题当前不可查看"));
        return campaignPage(actor.tenantId(), campaign);
    }

    public CampaignPage browseSubscribableCampaign(ActiveTenant actor, String key) {
        Instant now = time.now();
        Campaign campaign = subscribableCampaigns(actor, now).stream().filter(item -> item.key().equals(key)).findFirst()
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该校园专题当前不可查看"));
        if (now.isBefore(campaign.startsAt())) return new CampaignPage(campaign, List.of());
        return campaignPage(actor.tenantId(), campaign);
    }

    public List<CampaignPage> previewCampaigns(ActiveTenant operator, SecondhandCampaignSchedule draft, Instant at) {
        long tenantId = operator.tenantId();
        draft.campaigns().stream().map(Campaign::campusId).filter(Objects::nonNull).distinct()
                .forEach(id -> requireCampusService().requireKnown(tenantId, id));
        return visibleCampaigns(tenantId, draft.activeAt(at)).stream()
                .map(campaign -> campaignPage(tenantId, campaign)).toList();
    }

    private List<Campaign> visibleCampaigns(long tenantId, List<Campaign> candidates) {
        if (candidates.stream().allMatch(campaign -> campaign.campusId() == null)) return candidates;
        var enabledIds = requireCampusService().directory(tenantId, true).campuses().stream()
                .map(SecondhandCampusService.Campus::id).collect(java.util.stream.Collectors.toSet());
        return candidates.stream()
                .filter(campaign -> campaign.campusId() == null || enabledIds.contains(campaign.campusId()))
                .toList();
    }

    private CampaignPage campaignPage(long tenantId, Campaign campaign) {
        var items = listings.homeListings(tenantId, campaign.listingIds()).stream()
                .filter(listing -> campaign.acceptsCampus(listing.campusId()))
                .filter(listing -> campaign.acceptsKind(listing.price().minor() == 0))
                .filter(listing -> matchesCampaignCategory(campaign, listing.category()))
                .toList();
        return new CampaignPage(campaign, items);
    }

    private boolean matchesCampaignCategory(Campaign campaign, String category) {
        if (campaign.categoryCodes().isEmpty()) return true;
        if (category == null) return false;
        if (campaign.categoryCodes().contains(category)) return true;
        // Legacy listings persisted a label. An ambiguous label must be resolved by editing the listing.
        List<String> codes = categoryCodesByName.apply(category);
        return codes.size() == 1 && campaign.categoryCodes().contains(codes.getFirst());
    }

    /**
     * 用户主页在售橱窗（契约 {@code GET /users/{id}/listings}，V65 批次）：该卖家在本校的
     * {@code ON_SALE} 且<b>非匿名</b>商品。匿名过滤固定在端口内——把匿名商品挂回实名主页
     * 等于去匿名化，不是请求方可表达的选项。
     *
     * <p>作者存在性与租户归属（404/403 语义）由交付层依据作者事实裁决后进入本查询：
     * 查询本身只对"同租户 + 橱窗口径"负责。
     */
    public CursorPage<SecondhandListing> showcase(ActiveTenant viewer, PublicId sellerUserId, ListingPage page) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(sellerUserId, "sellerUserId");
        Objects.requireNonNull(page, "page");
        requireAction(viewer, sellerUserId, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_SELLER_READ);
        return listings.findPageBySellerForShowcase(viewer.tenantId(), sellerUserId, page.cursor(), page.limit());
    }

    /**
     * 订单视图封面批量取（订单卡缩略图的 N+1 收口）：租户谓词在端口内固定成立，
     * 交付层每页一次批量查询。无图/已软删的商品在返回 map 中缺席，交付层按"无图占位"渲染。
     */
    public java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        return listings.coverMediaIdsIn(tenantId, listingIds);
    }

    /**
     * 商品详情。三段语义：
     * <ul>
     *   <li>不存在或不属于当前租户 → {@code RESOURCE_NOT_FOUND}（404，不给存在性判据）；</li>
     *   <li>同校但状态为 DRAFT/REMOVED 且访客不是卖家本人也不是管理员 → {@code ACCESS_DENIED}（403）；</li>
     *   <li>其余（ON_SALE/LOCKED/SOLD）校内公开可读——LOCKED/SOLD 仍要可读，否则买家点进历史订单的
     *       商品会看到 404，而"这单曾经买过什么"是用户自己的事实。</li>
     * </ul>
     */
    public SecondhandListing detail(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        SecondhandListing listing = load(listingId, actor.tenantId());
        if (listing.anonymous() || listing.takedownAt() != null
                || !listing.state().publiclyVisible() && listing.saleExpiredAt() == null) {
            Invariant.check(actor.role().administrative() || listing.sellerId().equals(actor.actorId()),
                    ErrorCode.ACCESS_DENIED, "该商品当前不对校内公开: " + listing.state());
        }
        requireAction(actor, listingId, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_DETAIL);
        return listing;
    }

    /** Summary for a conversation whose membership, exact listing binding and history access were verified. */
    public Optional<ExpiredListingSummary> expiredListingSummary(ActiveTenant actor, PublicId listingId,
                                                                  PublicId peerId) {
        return listings.findByIdInTenant(listingId, actor.tenantId())
                .filter(listing -> listing.saleExpiredAt() != null && listing.takedownAt() == null && !listing.anonymous())
                .filter(listing -> listing.sellerId().equals(actor.actorId()) || listing.sellerId().equals(peerId))
                .map(listing -> new ExpiredListingSummary(listing.title(), listing.price().minor(),
                        listing.price().currency()));
    }

    public record ExpiredListingSummary(String title, long priceAmountMinor, String currency) {
    }

    /**
     * 详情页浏览计数：读路径副作用，单条原子 UPDATE。失败（商品刚被下架/删除）静默吞掉——
     * 浏览数是展示口径，绝不能因为计数写失败让详情读 500。卖家本人查看自己的商品也计数，
     * 保持管道最小（任务要求）；如需"自己看不计"是产品口径，不在本修复范围。
     */
    // 可选（UV/新用户维度 V149，2026-11-06）：null = 不记浏览用户（切片装配零感知）。
    private volatile com.feige.v2.commerce.port.ListingViewPort listingViewPort;

    /** 独立浏览用户端口：装配期注入；未注入时浏览只记 PV 列，不加 UV 维度。 */
    public void setListingViewPort(com.feige.v2.commerce.port.ListingViewPort port) {
        this.listingViewPort = port;
    }

    /** 详情页浏览计数：PV 原子 +1 + UV 一人一行（V149）；两者失败都静默——展示性维度。 */
    public void recordView(com.feige.v2.contracts.tenant.ActiveTenant actor, PublicId listingId) {
        try {
            listings.incrementViewCount(listingId);
        } catch (RuntimeException ignored) {
            // 计数失败不影响详情读取
        }
        if (actor != null && listingViewPort != null) {
            try {
                listingViewPort.record(actor.tenantId(), listingId, actor.actorId(), time.now());
            } catch (RuntimeException ignored) {
                // UV 失败同样不影响详情读取；缺口由对账发现
            }
        }
    }

    /**
     * 想要计数批量（V65：列表响应 wantCount 的 N+1 收口）：委托仓储的一条 GROUP BY，
     * 不在清单里的商品由调用方按 0 兜底。
     */
    public java.util.Map<PublicId, Long> wantCountsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        return listings.wantCountsIn(tenantId, listingIds);
    }

    /**
     * "同租户行存在"判据（不带公开可见性）：取消想要等"收回我自己制造的意图"的用例，
     * 只需确认商品在本校存在即可，不能因商品已被下架（REMOVED）而对本校非卖家访客 403——
     * 否则弱网里挂着的取消请求会被永久挡住（见 {@link SecondhandListingWantApplicationService#unwant}）。
     * 跨租户仍按 404 处理（不泄露他校商品存在性）。
     */
    public void requireExists(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        load(listingId, actor.tenantId());
    }

    // ------------------------------------------------------------------ 管理端用户时间线（二手面）

    /** 时间线单行：{@code role}=SELLER（卖家商品）/ BUYER（买家订单），{@code state} 为领域原始状态名。 */
    public record SecondhandTimelineRow(String id, String role, String title, Money price,
                                        String state, Instant createdAt) {
    }

    public record SecondhandTimelinePage(List<SecondhandTimelineRow> items, String nextCursor, boolean hasMore) {

        /** 防御性拷贝：时间线分页是只读快照（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public SecondhandTimelinePage {
            items = List.copyOf(items);
        }

        @Override
        public List<SecondhandTimelineRow> items() {
            return List.copyOf(items);
        }
    }

    /**
     * 管理端用户行为时间线的二手面（契约 {@code adminUserTimeline}）：合并卖家商品与买家订单、
     * 按创建时刻倒序取前 limit 条。下一页游标取本页末条 id（UUIDv7 即时间序，对两个源同时成立）；
     * 任一合并源还有后续行即"有更多"。读用例不进事务。
     */
    public SecondhandTimelinePage adminUserTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<SecondhandListing> listings =
                this.listings.findAdminTimelinePage(tenantId, Objects.requireNonNull(userId, "userId"), cursor, limit);
        CursorPage<SecondhandOrder> orders =
                this.orders.findAdminTimelinePage(tenantId, userId, cursor, limit);
        record Merged(SecondhandTimelineRow row, Instant createdAt) {
        }
        List<Merged> merged = new java.util.ArrayList<>();
        for (SecondhandListing l : listings.items()) {
            merged.add(new Merged(new SecondhandTimelineRow(l.listingId().value(), "SELLER", l.title(),
                    l.price(), l.state().name(), l.createdAt()), l.createdAt()));
        }
        for (SecondhandOrder o : orders.items()) {
            merged.add(new Merged(new SecondhandTimelineRow(o.orderId().value(), "BUYER", o.itemTitle(),
                    o.price(), o.orderState().name(), o.createdAt()), o.createdAt()));
        }
        merged.sort(java.util.Comparator.comparing(Merged::createdAt).reversed());
        List<SecondhandTimelineRow> items = merged.stream().limit(limit).map(Merged::row).toList();
        String nextCursor = (listings.nextCursor() != null || orders.nextCursor() != null)
                && !items.isEmpty() ? items.get(items.size() - 1).id() : null;
        return new SecondhandTimelinePage(items, nextCursor, listings.hasMore() || orders.hasMore());
    }

    // ------------------------------------------------------------------ 私有

    private SecondhandListing load(PublicId listingId, long tenantId) {
        return listings.findByIdInTenant(listingId, tenantId)
                .orElseThrow(() -> notFound(listingId));
    }

    /** 资源范围只认可信身份；命令租户仅在资源已在本校命中后校验，避免跨校/不存在差异泄露。 */
    private SecondhandListing loadCommand(ActiveTenant actor, PublicId listingId, long commandTenantId) {
        SecondhandListing listing = load(listingId, actor.tenantId());
        Invariant.check(commandTenantId == actor.tenantId(), ErrorCode.ACCESS_DENIED, "商品操作租户与操作者不一致");
        return listing;
    }

    private SecondhandListing loadCommandForUpdate(ActiveTenant actor, PublicId listingId, long commandTenantId) {
        if (offers == null) return loadCommand(actor, listingId, commandTenantId);
        var listing = listings.findByIdInTenantForUpdate(listingId, actor.tenantId())
                .orElseThrow(() -> notFound(listingId));
        Invariant.check(commandTenantId == actor.tenantId(), ErrorCode.ACCESS_DENIED, "商品操作租户与操作者不一致");
        return listing;
    }

    private void requireNoExclusiveOffer(SecondhandListing listing, Instant now) {
        Invariant.check(offers == null || offers.activeExclusive(listing.tenantId(), listing.listingId(), now).isEmpty(),
                ErrorCode.CONFLICT, "商品已有独占议价，请等候买家下单、撤回或保留到期后再操作");
    }

    /** 返回而不是抛出：它是 {@code orElseThrow} 的供应商，抛出型写法在这里类型不成立。 */
    private static V2Exception notFound(PublicId listingId) {
        return ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在: " + listingId);
    }
}
