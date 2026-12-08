package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandErrandPricingService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.ListOrders;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ReleaseEscrow;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ReturnGoods;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.application.SecondhandListingErrandBearerService;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandOrderTermsPort;
import com.feige.v2.commerce.port.SecondhandOrderRepository.PartyRole;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手担保交易的交付面（契约 {@code createSecondhandOrder} / {@code listSecondhandOrders} /
 * {@code getSecondhandOrder} / {@code shipSecondhandOrder} / {@code confirmSecondhandOrder} /
 * {@code requestSecondhandRefund} / {@code completeSecondhandOrder} / {@code openSecondhandArbitration}）。
 *
 * <p>本类只做四件事：取服务端签名的租户与身份、把契约字段绑成命令 DTO、调用
 * {@link TradeApplicationService}（订单）、把五轴事实翻成契约的单值 {@code state}。付款/发货/担保/结算的
 * 迁移合法性、当事人判定（谁能在哪一步动手）、幂等重放全部在状态机里：交付层重复实现一份判定只会漏，
 * 而"已发货还能不能直接退款""担保款能不能被第二次放出"恰恰是最值钱的两条判定。
 * 唯一的例外是下单：成交必须知道"在卖什么、卖给谁、多少钱"，这三项来自
 * {@link SecondhandListingApplicationService#detail} 这条<b>商品读用例</b>（同一入口给出跨校 404
 * 与非公开 403），本类不直连商品仓储。
 *
 * <h2>动作路由调的是哪个用例</h2>
 * <ul>
 *   <li>{@code /ship} → {@link TradeApplicationService#ship}（承运商编码取交付层传来的
 *       {@code deliveryMode}；EXPRESS 必须有运单号，当面交付/校内自取无运单——见方法注释）；</li>
 *   <li>{@code /confirm} → {@link TradeApplicationService#confirmReceipt}；</li>
 *   <li>{@code /return-goods} → {@link TradeApplicationService#returnGoods}（卖家登记退货，
 *       REFUND_FULL 裁决可执行的物理前提——领域要求货先回到卖家手里）；</li>
 *   <li>{@code /refund} → {@link TradeApplicationService#requestRefund}（未发货才是买家的合法退款入口，
 *       已发货由领域抛 {@code TRADE_ALREADY_SHIPPED} 409，指向仲裁）；</li>
 *   <li>{@code /complete} → <b>{@link TradeApplicationService#releaseEscrow}</b>：契约这一步的语义是
 *       "完成订单并投递 ESCROW_RELEASE 结算命令"，而领域里"确认收货"是 {@code /confirm}、
 *       "把钱放给卖家"才是放款。该用例返回 {@code SettlementSubmission}（命令 + 受理结果）而不是订单，
 *       所以动作完成后用同一条租户内读用例 {@link TradeApplicationService#findForActor} 回读订单再返回。
 *       放款入口在领域内<b>没有</b>当事人判定（它由确认收货与超时任务共同驱动），所以这里在放款<b>之前</b>
 *       先过一次 {@code findForActor}：交易双方之外的人不能凭一个订单号推动别人的担保资金出账；</li>
 *   <li>{@code /arbitration} → {@link TradeApplicationService#fileArbitration}。契约不传被申请人，
 *       领域却要求它非空且不等于申请人——被申请人是<b>这单的另一方</b>，服务端从订单事实里取，
 *       而不是让客户端指一个账号说"跟他有争议"。</li>
 * </ul>
 *
 * <h2>契约与领域的词汇差（省略而不是编造）</h2>
 * 应用配置 {@code spring.jackson.default-property-inclusion=non_null}，以下字段因领域无对应事实而一律不下发：
 * <ul>
 *   <li>{@code paymentId}／{@code refundId}：订单聚合只固化"实付金额 + 付款/持有账户"，
 *       渠道支付号与退款工单号不作为订单事实保留（工单号只进结算命令的幂等键），无事实可回；
 *       <b>契约已同步移除这两格</b>（见各 schema 注释），不再"声明了却永远缺席"；
 *       前端判"是否退过款"改用 {@code refundAmountMinor}（聚合里真实落账的退款额）。
 *       {@code deliveryMode}／{@code trackingNo} 自 V73 起随发货 CAS 冻结进订单（无运单交付
 *       trackingNo 为 NULL，未发货两键都缺席）；</li>
 *   <li>{@code buyer}/{@code seller} 的 {@code handle} 与 {@code verification}：身份域没有
 *       "按账号 ID 批量取展示名/认证态"的出口（{@code GET /profile} 那条在途），
 *       因此当事人快照只带 {@code authorId} 这一个真事实；<b>契约已把这两格从 required 移出</b>，
 *       契约因此与实现同口径，而不是让门禁走"判不了"通道。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/secondhand/orders")
public class V2SecondhandOrderController {

    /** 二手是一物一单：契约的下单体没有数量位，购买量恒为 1（不是默认值，是契约的取值）。 */
    private static final int SINGLE_UNIT = 1;

    private final TradeApplicationService trades;
    private com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering;
    private OrderListingSnapshotRendering listingSnapshotRendering;

    @org.springframework.beans.factory.annotation.Autowired
    void setAgreementRendering(com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering) {
        this.agreementRendering = agreementRendering;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setListingSnapshotRendering(OrderListingSnapshotRendering rendering) {
        this.listingSnapshotRendering = rendering;
    }
    private final SecondhandListingApplicationService listings;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final PaymentApplicationService payments;
    private final WalletApplicationService wallets;
    private final LedgerApplicationService ledger;
    private final com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport;
    private final com.feige.v2.commerce.config.CommercePolicy commercePolicy;
    /** 议价用例（V131）：下单携带 offerId 时校验并消费报价；旧测试构造器为 null。 */
    private final com.feige.v2.commerce.application.SecondhandOfferApplicationService offers;
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;
    /**
     * 跑腿域只读投影（V155）：二手订单详情里的「已发起跑腿送货」。旧测试构造器为 null，
     * 此时视图如实省略整格——不为测试编一个假跑腿单。
     */
    private final com.feige.v2.commerce.application.ErrandApplicationService errands;
    private final SecondhandErrandPricingService errandPricing;
    private final com.feige.v2.commerce.application.SecondhandListingErrandBearerService errandBearers;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    @org.springframework.beans.factory.annotation.Autowired
    void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public V2SecondhandOrderController(TradeApplicationService trades, SecondhandListingApplicationService listings,
                                       com.feige.v2.content.port.AuthorQueryPort authors,
                                       PaymentApplicationService payments, WalletApplicationService wallets,
                                       LedgerApplicationService ledger,
                                       com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport,
                                       com.feige.v2.commerce.config.CommercePolicy commercePolicy,
                                       com.feige.v2.commerce.application.SecondhandOfferApplicationService offers,
                                       com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
                                       com.feige.v2.commerce.application.ErrandApplicationService errands,
                                       SecondhandErrandPricingService errandPricing,
                                       com.feige.v2.commerce.application.SecondhandListingErrandBearerService errandBearers) {
        this.trades = Objects.requireNonNull(trades, "trades");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.channelSupport = Objects.requireNonNull(channelSupport, "channelSupport");
        this.commercePolicy = Objects.requireNonNull(commercePolicy, "commercePolicy");
        this.offers = offers; // 旧测试构造器可为 null；携带 offerId 的请求在 create 里显式拒绝
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.errands = errands;
        this.errandPricing = errandPricing;
        this.errandBearers = errandBearers;
    }

    /** 旧生产装配签名（无跑腿计价）：测试与历史装配零改动；此时合票跑腿费恒为 0。 */
    public V2SecondhandOrderController(TradeApplicationService trades, SecondhandListingApplicationService listings,
                                       com.feige.v2.content.port.AuthorQueryPort authors,
                                       PaymentApplicationService payments, WalletApplicationService wallets,
                                       LedgerApplicationService ledger,
                                       com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport,
                                       com.feige.v2.commerce.config.CommercePolicy commercePolicy,
                                       com.feige.v2.commerce.application.SecondhandOfferApplicationService offers,
                                       com.feige.v2.kernel.tx.UnitOfWork unitOfWork,
                                       com.feige.v2.commerce.application.ErrandApplicationService errands) {
        this(trades, listings, authors, payments, wallets, ledger, channelSupport, commercePolicy, offers,
                unitOfWork, errands, null, null);
    }

    /** 旧测试构造器：不带议价，也不带跑腿投影；生产装配走 @Autowired 版本。 */
    public V2SecondhandOrderController(TradeApplicationService trades, SecondhandListingApplicationService listings,
                                       com.feige.v2.content.port.AuthorQueryPort authors,
                                       PaymentApplicationService payments, WalletApplicationService wallets,
                                       LedgerApplicationService ledger,
                                       com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport,
                                       com.feige.v2.commerce.config.CommercePolicy commercePolicy) {
        this(trades, listings, authors, payments, wallets, ledger, channelSupport, commercePolicy, null,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough(), null);
    }

    // ------------------------------------------------------------------ 下单

    /**
     * 下单（契约 {@code POST /api/v2/secondhand/orders}）。
     *
     * <p>订单聚合要求三件商品侧事实——{@code sellerId}（钱最终放给谁）、{@code itemTitle}（争议标的）、
     * {@code price}（担保金额权威值）。它们一律<b>从服务端读到的商品上取</b>
     * （{@link SecondhandListingApplicationService#detail}，同一入口自带"跨校 404、非公开 403"判定），
     * 契约的 {@code amountMinor} 只用来<b>核对</b>而不是作为成交金额：不一致即 409，
     * 这是契约自己写的口径（"服务端不信任客户端价格"）。若让客户端金额直接成为订单价，
     * 一次改包就能用 1 分钱买走 128 元的手机。
     *
     * <p>{@code quantity} 固定为 1：商品可以发布多件库存，每张订单从 {@code secondhand_listing_stock}
     * 预占一件，契约的下单体里没有数量位。契约的 {@code pickupAddress} 自 V70 起随单落库为文本快照
     * （买家自取地点，可选；地址簿条目的后续改动不影响已成立订单）；{@code remark}（给卖家的交接
     * 留言）自 V80 起同样随单冻结落库并在订单视图回显——在此之前它是"收下即丢弃"，
     * 买家填了以为卖家看得到，实际两端都读不到。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SecondhandOrderView createSecondhandOrder(@RequestBody @Valid SecondhandOrderCreateRequest body,
                                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        Money submittedPrice = Money.ofMinor(body.amountMinor(), body.currency());
        var meeting = body.meeting() == null ? null : body.meeting().toDomain();
        var replay = meeting == null ? trades.replayPlacedOrder(actor, key, body.listingId(), submittedPrice,
                body.pickupAddress(), body.remark(), body.consentedAgreementRevisionIds(), body.listingVersion(),
                body.offerId(), body.quoteFingerprint())
                : trades.replayPlacedOrder(actor, key, body.listingId(), submittedPrice, body.pickupAddress(),
                        body.remark(), body.consentedAgreementRevisionIds(), body.listingVersion(), body.offerId(),
                        body.quoteFingerprint(), meeting);
        if (replay.isPresent()) return viewOf(replay.get());
        SecondhandListing listing = listings.detail(actor, body.listingId());
        requirePurchasable(listing);
        if (body.listingVersion() != null && listing.version() != body.listingVersion()) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("商品价格或交付条件已更新，请刷新并重新确认");
        }
        SecondhandOffer offer = findCheckoutOffer(actor, listing, body.offerId());
        Money price = offer == null ? listing.price() : offer.amount();
        requireClientPriceMatches(body, price, offer != null);
        SecondhandErrandFeeQuote errandFee = errandFeeFor(actor.tenantId(), listing);
        var paymentRoute = body.quoteFingerprint() == null ? null
                : resolveCheckoutPaymentRoute(actor.tenantId(), price, errandFee.fee());
        PlaceSecondhandOrder command = new PlaceSecondhandOrder(actor.tenantId(), listing.listingId(),
                listing.sellerId(), actor.actorId(), listing.title(), price, SINGLE_UNIT,
                TraceIdFilter.of(request), body.pickupAddress(), body.remark(), errandFee.fee(),
                errandFee.pricingRevision(), body.consentedAgreementRevisionIds(), listing.version(),
                body.listingVersion(), body.offerId(), body.quoteFingerprint(), paymentRoute, meeting);
        SecondhandOrder placed = offer == null || offer.exclusiveReservation() ? trades.placeOrder(command, actor, key)
                : unitOfWork.inTransaction(() -> {
                    SecondhandOrder order = trades.placeOrder(command, actor, key);
                    offers.consumeForOrder(offer, order.orderId());
                    return order;
                });
        return viewOf(placed);
    }

    @GetMapping("/quote")
    public CheckoutQuoteView getSecondhandCheckoutQuote(@RequestParam String listingId,
                                                       @RequestParam(required = false) String offerId,
                                                       HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        ActiveTenant buyer = V2Requests.tenant(request);
        var listing = listings.detail(buyer, requireId(listingId));
        requirePurchasable(listing);
        var offer = findCheckoutOffer(buyer, listing, offerId == null ? null : requireId(offerId));
        var errandFee = errandFeeFor(buyer.tenantId(), listing);
        var route = resolveCheckoutPaymentRoute(buyer.tenantId(), offer == null ? listing.price() : offer.amount(),
                errandFee.fee());
        var quote = trades.quoteCheckout(buyer, listing, offer, errandFee.fee(), errandFee.pricingRevision(), route);
        String paymentChannel = route == null ? null : route.channel();
        if (PaymentChannel.WECHAT_FALLBACK.name().equals(paymentChannel)) {
            paymentChannel = PaymentChannel.WECHAT.name();
        }
        return new CheckoutQuoteView(quote.listingVersion(), quote.itemAmount().minor(),
                quote.buyerServiceFee().minor(), quote.errandFee().minor(), quote.buyerTotal().minor(),
                quote.buyerTotal().currency(), quote.quoteFingerprint(), paymentChannel, quote.expiresAt(),
                quote.subsidyDiscount().minor(), quote.subsidyCampaignKey(), quote.subsidySettingsRevision());
    }

    private SecondhandPaymentRoute resolveCheckoutPaymentRoute(long tenantId, Money price, Money errandFee) {
        if (price.isZero() && errandFee.isZero()) return null;
        PaymentChannel channel = channelSupport.resolveChannel(tenantId, PaymentChannel.WECHAT);
        return payments.configuredMerchantId(tenantId, channel).map(merchant -> {
            channelSupport.requireChannelEnabled(channel);
            return new SecondhandPaymentRoute(channel.name(), merchant);
        }).orElse(null);
    }

    private SecondhandOffer findCheckoutOffer(ActiveTenant buyer, SecondhandListing listing, PublicId offerId) {
        if (offerId == null) return null;
        if (offers == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("议价下单未在当前环境装配");
        var offer = offers.find(buyer, offerId);
        if (!offer.listingId().equals(listing.listingId()) || !offer.buyerId().equals(buyer.actorId())
                || !offer.sellerId().equals(listing.sellerId())) {
            throw ErrorCode.VALIDATION_FAILED.of("还价与本次下单的商品/买卖双方不一致");
        }
        if (offer.state() != SecondhandOffer.State.ACCEPTED && offer.state() != SecondhandOffer.State.CONSUMED) {
            throw ErrorCode.CONFLICT.of("还价当前状态为 " + offer.state() + "，不能用于下单");
        }
        return offer;
    }

    public record CheckoutQuoteView(long listingVersion, long itemAmountMinor, long buyerServiceFeeMinor,
                                    long errandFeeMinor, long buyerTotalMinor, String currency,
                                    String quoteFingerprint, String paymentChannel, Instant expiresAt,
                                    long subsidyDiscountMinor, String subsidyCampaignKey,
                                    long subsidySettingsRevision) {
    }

    // ------------------------------------------------------------------ 列表与详情

    @GetMapping("/terms")
    public OrderAgreementTermsResponse getCurrentSecondhandOrderTerms(HttpServletRequest request) {
        V2Requests.tenant(request);
        return new OrderAgreementTermsResponse(
                trades.currentOrderTerms().stream().map(OrderAgreementTerm::of).toList(), null, null);
    }

    @GetMapping("/{id}/terms")
    public OrderAgreementTermsResponse getSecondhandOrderTerms(@PathVariable String id, HttpServletRequest request,
                                                              HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        ActiveTenant actor = V2Requests.tenant(request);
        var evidence = trades.orderEvidence(actor, requireId(id));
        return new OrderAgreementTermsResponse(
                evidence.terms().stream().map(term -> OrderAgreementTerm.of(term, agreementRendering)).toList(),
                evidence.listingSnapshot().map(snapshot -> listingSnapshotRendering.render(actor.tenantId(), snapshot))
                        .orElse(null), SellerPublicationView.of(evidence.sellerPublication(), agreementRendering));
    }

    public record OrderAgreementTermsResponse(List<OrderAgreementTerm> terms,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            OrderListingSnapshotRendering.View listingSnapshot,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            SellerPublicationView sellerPublication) { }

    public record OrderAgreementTerm(String revisionId, String docKey, String version, String title,
            String content, String contentSha256, Instant publishedAt, boolean explicitConsentRequired,
            Instant boundAt, Instant buyerConsentedAt, String previewContent) {
        public static OrderAgreementTerm of(SecondhandOrderTermsPort.Evidence evidence) {
            return of(evidence, null);
        }

        public static OrderAgreementTerm of(SecondhandOrderTermsPort.Evidence evidence,
                com.feige.v2.web.rest.AgreementArchiveRendering rendering) {
            var term = evidence.term();
            String previewContent = rendering == null ? null
                    : rendering.render(term.revisionId(), evidence.content());
            return new OrderAgreementTerm(term.revisionId(), term.docKey(), term.version(), term.title(),
                    evidence.content(), term.contentSha256(), term.publishedAt(), term.explicitConsentRequired(),
                    evidence.boundAt(), evidence.buyerConsentedAt(),
                    evidence.content().equals(previewContent) ? null : previewContent);
        }
    }

    /**
     * 我买到的 / 我卖出的（契约 {@code GET /api/v2/secondhand/orders}）。
     *
     * <p>作用域两把锁都在服务端：租户与当事人 ID 取自已验签的 {@link ActiveTenant}，查询参数只能选
     * "买方视角还是卖方视角"。{@code state} 参数按契约 {@code SecondhandOrderState} 同名解析后
     * 映射为多轴谓词（映射与 {@code stateOf} 派生规则互逆，见仓储实现），非法取值 400。
     */
    @GetMapping
    public SecondhandOrderPage listSecondhandOrders(@RequestParam(required = false) String cursor,
                                                    @RequestParam(defaultValue = "20") int limit,
                                                    @RequestParam(required = false) String role,
                                                    @RequestParam(required = false) String state,
                                                    HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<SecondhandOrder> page = trades.listMine(actor,
                new ListOrders(partyRole(role), parseListState(state), requireCursor(cursor), limit));
        // 封面批量收口：一页订单一次查询，禁止逐单 N+1
        java.util.Map<PublicId, PublicId> covers = listings.coverMediaIdsIn(actor.tenantId(),
                page.items().stream().map(SecondhandOrder::listingId).toList());
        // 买卖双方身份一把 IN 查询批量取（此前每单两次 findAuthor，一页 20 单放大成 40 次身份查询）
        java.util.List<PublicId> partyIds = page.items().stream()
                .flatMap(order -> java.util.stream.Stream.of(order.buyerId(), order.sellerId()))
                .distinct().toList();
        java.util.Map<PublicId, com.feige.v2.contracts.identity.AuthorSnapshot> parties = new java.util.HashMap<>();
        for (com.feige.v2.contracts.identity.AuthorSnapshot snapshot : authors.findAuthors(partyIds)) {
            parties.put(snapshot.authorId(), snapshot);
        }
        // V179 到账期投影：一页一次 IN 查询（禁止逐单点查），卖方能看见"货款到账期至某时、期满可提现"
        java.util.Map<PublicId, Instant> holdUntil = trades.payoutHoldUntilOf(actor.tenantId(),
                page.items().stream().map(SecondhandOrder::orderId).toList());
        return new SecondhandOrderPage(page.items().stream()
                .map(order -> viewOf(order, covers, parties, null, holdUntil)).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 订单详情（契约 {@code GET /api/v2/secondhand/orders/{id}}）。
     *
     * <p>三段语义由用例给出，本类不改写：不存在或属别校 → 404（跨校不能用 403，否则订单号本身
     * 就成了"这单在另一所学校存在"的判据）；同校但非当事人 → 403；管理员可读（客诉与仲裁处置）。
     */
    @GetMapping("/{id}")
    public SecondhandOrderView getSecondhandOrder(@PathVariable String id, HttpServletRequest request) {
        SecondhandOrder order = trades.findForActor(V2Requests.tenant(request), requireId(id));
        java.util.Map<PublicId, PublicId> covers =
                listings.coverMediaIdsIn(order.tenantId(), java.util.List.of(order.listingId()));
        return viewOf(order, covers, null, errandLinkOf(order), holdUntilOf(order));
    }

    // ------------------------------------------------------------------ 履约与售后动作

    /**
     * 卖家发货（契约 {@code POST /api/v2/secondhand/orders/{id}/ship}）。
     *
     * <p>契约的 {@code deliveryMode} 落到领域的 {@code carrierCode}（同一个事实：这一单按什么方式交付），
     * 随发货 CAS 冻结进订单并在视图中回显。{@code note}（发货留言）自 V80 起同样随发货冻结落库并
     * 在订单视图回显——在此之前它"收下但不向领域传任何一处"，卖家写了以为买家看得到。
     *
     * <p>交付凭证口径（V73 起）：{@code EXPRESS} 必须带运单号（客户端缺陷 → 400）；
     * {@code CAMPUS_PICKUP}/{@code IN_PERSON} 是无运单交付，运单号可省——配合 V70 的
     * 买家自取地点（{@code pickupAddress}）构成校园当面交付闭环，不逼客户端填假单号。
     */
    @PostMapping("/{id}/ship")
    public SecondhandOrderView shipSecondhandOrder(@PathVariable String id,
                                                   @RequestBody @Valid SecondhandShipRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        requireTrackedDelivery(body);
        requireErrandOnTheWay(actor.tenantId(), requireId(id), body);
        SecondhandOrder shipped = trades.ship(new ShipOrder(actor.tenantId(), requireId(id),
                body.deliveryMode().name(), body.trackingNo() == null ? null : body.trackingNo().trim(),
                body.note(), null, TraceIdFilter.of(request)), actor);
        return viewOf(shipped);
    }

    /**
     * 买家确认收货（契约 {@code POST /api/v2/secondhand/orders/{id}/confirm}）。
     *
     * <p>无请求体，但契约仍要求 {@code Idempotency-Key}：确认收货会把担保资金推进到"可放款"，
     * 一次网络重试变成两次迁移就只能靠 CAS 兜底，而 CAS 冲突对外是 409、对内是重复劳动。
     */
    @PostMapping("/{id}/confirm")
    public SecondhandOrderView confirmSecondhandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        SecondhandOrder received = trades.confirmReceipt(new ConfirmReceipt(actor.tenantId(), requireId(id), null,
                null, TraceIdFilter.of(request)), actor);
        return viewOf(received);
    }

    /**
     * 卖家登记退货（契约 {@code POST /api/v2/secondhand/orders/{id}/return-goods}）。
     *
     * <p><b>为什么必须有这个端点</b>：领域层 {@code executeArbitration} 对 {@code REFUND_FULL}
     * 硬性要求 {@code shippingState == RETURNED}（"裁决全额退款需先完成退货登记"）——货没回到
     * 卖家手里就退全款，等于平台替买家保底。而把发货轴推到 {@code RETURNED} 的
     * {@code SecondhandOrder#markReturned} 此前**没有任何控制器调用、契约里也没有路径**：
     * 管理员点"执行裁决"只会反复拿到 409，且页面里没有任何办法完成退货登记，
     * 整条"全额退款"裁决分支在生产环境是死路。本端点补上的就是这一格。
     *
     * <p>授权沿用领域口径：只有卖家本人（买家/第三人 403）；管理员如需代登记，走管理端动作面，
     * 不在本端点开口子。无请求体——登记的是物理事实，不留客户端文本（留痕由操作审计承担）。
     */
    @PostMapping("/{id}/return-goods")
    public SecondhandOrderView returnSecondhandGoods(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        SecondhandOrder returned = trades.returnGoods(new ReturnGoods(actor.tenantId(), requireId(id), null,
                TraceIdFilter.of(request)), actor);
        return viewOf(returned);
    }

    /**
     * 买家取消未支付订单（契约 {@code POST /api/v2/secondhand/orders/{id}/cancel}）。
     *
     * <p>仅限<b>本人买家</b>且未支付（{@code awaitingPayment} 含 CREATED/RESERVED 语义）：
     * 已支付订单的退出路径是退款流程，对它调用取消一律 409，绝不顺手生成退款工单；
     * 卖家与管理员没有本端点（管理员强制取消走 {@code /admin/orders#FORCE_CANCEL}）。
     * 读-检-取消之间被并发支付的竞态由取消的期望态 CAS 收口：迁移失败对外是 409。
     * 取消在同一工作单元内释放库存预占，未付款订单不再无限期占住商品。
     */
    @PostMapping("/{id}/cancel")
    public SecondhandOrderView cancelSecondhandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        SecondhandOrder order = trades.findForActor(actor, orderId);
        if (!order.buyerId().equals(actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("只有买家能取消订单");
        }
        if (!order.orderState().awaitingPayment()) {
            throw ErrorCode.CONFLICT.of("已支付订单不能取消，请走退款流程: " + order.orderState());
        }
        SecondhandOrder cancelled = trades.cancel(new CancelOrder(actor.tenantId(), orderId, null,
                "买家取消未支付订单", TraceIdFilter.of(request)), actor);
        return viewOf(cancelled);
    }

    /**
     * 卖家同意退款（契约 {@code POST /api/v2/secondhand/orders/{id}/refund/approve}）。
     * 工单号与金额取订单聚合里的待审批事实，不接受客户端自称；审批后仍等待资金回执。
     */
    @PostMapping("/{id}/refund/approve")
    public SecondhandOrderView approveSellerRefund(@PathVariable String id,
                                                   @RequestBody(required = false) @Valid SellerRefundApproveRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        trades.approveSellerRefund(actor, orderId, body == null ? null : body.reason(),
                TraceIdFilter.of(request));
        return viewOf(trades.findForActor(actor, orderId));
    }

    /**
     * 卖家拒绝退款申请（契约 {@code POST /api/v2/secondhand/orders/{id}/refund/reject}）。
     *
     * <p>拒绝不是"再开一条反向退款"：钱尚在担保户，订单回到"已付款待发货"，买家可改金额重提
     * 或对拒绝发起仲裁。理由必填——买家页把它原样展示，作为后续仲裁的事实起点。
     */
    @PostMapping("/{id}/refund/reject")
    public SecondhandOrderView rejectSellerRefund(@PathVariable String id,
                                                  @RequestBody @Valid SellerRefundRejectRequest body,
                                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        trades.rejectSellerRefund(actor, orderId, body.reason().trim(), TraceIdFilter.of(request));
        return viewOf(trades.findForActor(actor, orderId));
    }

    /**
     * 买家撤销退款申请（契约 {@code POST /api/v2/secondhand/orders/{id}/refund/withdraw}）。
     * 与卖家拒绝同一条回到 PAID 的迁移；退款命令一旦投出（已同意待回执）就不可撤销。
     */
    @PostMapping("/{id}/refund/withdraw")
    public SecondhandOrderView withdrawRefund(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        trades.withdrawRefund(actor, orderId, TraceIdFilter.of(request));
        return viewOf(trades.findForActor(actor, orderId));
    }

    /**
     * 申请退款（契约 {@code POST /api/v2/secondhand/orders/{id}/refund}，202 受理）。
     *
     * <p>{@code RequestRefund.ticketId} 契约从不提交，这里<b>服务端现造</b>一个 UUIDv7：退款命令的
     * 幂等键是 {@code <orderId>:ESCROW_REFUND:<ticketId>}，工单号一旦由客户端提交，两次"换个工单号"的
     * 重放就能对同一笔可退余额投出两条退款命令。工单号不回出现在响应里（订单不持有工单事实），
     * 因此也不存在"泄露给对手方"的问题。
     *
     * <p>{@code evidenceMediaIds} 已从契约的退款请求体移除（V80 契约修正）：退款申请在领域里
     * 没有证据槽位，举证只属于仲裁案。契约此前声明了这两格而实现一律 503，等于"声明即承诺"的
     * 反面——用户以为凭证已提交，卖家看到的却只有一句理由。要带凭证请先立案再走
     * {@code POST /{id}/arbitration/{caseId}/evidence}，那是唯一有证据槽位的入口。
     */
    @PostMapping("/{id}/refund")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SecondhandOrderView requestSecondhandRefund(@PathVariable String id,
                                                       @RequestBody @Valid SecondhandRefundRequest body,
                                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        SecondhandOrder requested = trades.requestRefund(new RequestRefund(actor.tenantId(), requireId(id),
                PublicId.random(), money(body.refundAmountMinor(), body.currency()), refundReason(body), null,
                TraceIdFilter.of(request)), actor);
        return viewOf(requested);
    }

    /**
     * 完成订单并放款（契约 {@code POST /api/v2/secondhand/orders/{id}/complete}）。
     *
     * <p>调的是 {@link TradeApplicationService#releaseEscrow}（理由见类注释）：它推进担保/结算两轴并
     * 投递 {@code ESCROW_RELEASE} 命令，返回的是投递结果而不是订单。放款是否真的到账由资金上下文的
     * 回执决定（{@code settlementState} → {@code SETTLED}），因此响应里的 {@code escrowReleased}
     * 在刚投出去的那一刻仍是 {@code false}——这是事实，不是缺陷，客户端据此显示"放款处理中"。
     */
    @PostMapping("/{id}/complete")
    public SecondhandOrderView completeSecondhandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        trades.findForActor(actor, orderId);
        trades.releaseEscrow(new ReleaseEscrow(actor.tenantId(), orderId, null, TraceIdFilter.of(request)), actor);
        return viewOf(trades.findForActor(actor, orderId));
    }

    /**
     * 发起仲裁（契约 {@code POST /api/v2/secondhand/orders/{id}/arbitration}，202 受理）。
     *
     * <p>被申请人从订单事实里取（当事人之一是被核验的当前账号 → 对方即被申请人），不接受客户端指名：
     * 那会让任一方把第三人拖进一场与自己无关的争议。 {@code claimType} 与 {@code claimedAmountMinor}
     * 是<b>诉求</b>，领域里主张只有 {@code claim} 一段文本，因此把类型并进主张前缀原样留痕；
     * 裁决金额由管理员在 {@code ruleArbitration} 处独立给出，绝不由申索赔的数决定。
     * 立案时没有证据槽位：举证是立案之后的独立用例 {@code submitArbitrationEvidence}
     * （契约 {@code POST /{id}/arbitration/{caseId}/evidence}），见 {@link #submitArbitrationEvidence}。
     */
    @PostMapping("/{id}/arbitration")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SecondhandOrderView openSecondhandArbitration(@PathVariable String id,
                                                         @RequestBody @Valid ArbitrationRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        SecondhandOrder order = trades.findForActor(actor, orderId);
        PublicId respondent = order.buyerId().equals(actor.actorId()) ? order.sellerId() : order.buyerId();
        SecondhandOrder filed = trades.fileArbitration(new FileArbitration(actor.tenantId(), orderId, respondent,
                body.claimType().name() + "：" + body.description(), TraceIdFilter.of(request)), actor);
        return viewOf(filed);
    }

    /**
     * 提交仲裁证据（契约 {@code POST /api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence}）。
     *
     * <p>这是纠纷闭环里此前缺掉的一环：立案入口自始可用，但"立案之后怎么举证"没有任何端点——
     * 立案/退款的 503 文案却叫用户"先立案再提交证据"，指向一个并不存在的路由。本端点补上它，
     * 并把契约里那两处"声明了却永远 503"的 {@code evidenceMediaIds} 一并移除（见各类注释）。
     *
     * <p>访问控制三段语义全部由领域给出、本类不改写：案号不属于本单 → 404（{@code requireCase}）；
     * 跨校订单 → 404（{@code findForActor}）；非本案当事人或举证窗口已关 → 403/409
     * （{@code submitArbitrationEvidence} 的当事人判定与 {@code evidenceClosed} 校验）。
     * 证据正文按密文落案卷，PII 不进日志。
     *
     * <p>证据<b>不另建一张物流事件表</b>：它属于仲裁案卷的加密值列表，一旦拆成独立表，
     * "这一条证据属于哪一个案、举证窗口是否已关"就要靠两张表对账才能判——而案号与窗口
     * 恰恰是判定能否举证的唯一依据。真要落地物流轨迹事实，请按"迁移 + 读写路径一起交付"
     * 成体系地建，不要在这里顺手写一行。
     */
    @PostMapping("/{id}/arbitration/{caseId}/evidence")
    @ResponseStatus(HttpStatus.CREATED)
    public SecondhandOrderView submitArbitrationEvidence(@PathVariable String id,
                                                         @PathVariable String caseId,
                                                         @RequestBody @Valid ArbitrationEvidenceRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        SecondhandOrder updated = trades.submitArbitrationEvidence(
                new TradeApplicationService.SubmitArbitrationEvidence(actor.tenantId(), orderId, requireId(caseId),
                        body.fileReference(), body.description(), TraceIdFilter.of(request)), actor);
        return viewOf(trades.findForActor(actor, updated.orderId()));
    }

    // ------------------------------------------------------------------ 支付编排

    /**
     * 买家发起支付（契约 {@code POST /api/v2/secondhand/orders/{id}/pay}，201 + 契约
     * {@code PaymentOrder} 视图）。
     *
     * <p>修的缺口：订单停在 {@code AWAITING_PAYMENT}（域内 RESERVED）后没有任何客户端可走的
     * 支付入口。本路由镜像钱包充值（{@code POST /wallet/top-up}）的<b>支付意图</b>模式：
     * 建的是 {@code payment_order}（金额 = 订单应付的服务端权威价，{@code bizType=SECONDHAND}、
     * {@code bizId=订单号}，入账账户 = 平台担保户），<b>不是入账</b>——钱有没有真收到由渠道回调
     * 与 {@code PAYMENT_SUCCEEDED} 事件链决定，本路由绝不推进订单状态、绝不伪装成功。
     *
     * <p>守卫顺序（与充值同口径）：401 → 400（缺 {@code Idempotency-Key}）→ 404/403
     * （{@code findForActor}：跨校 404，非当事人 403）→ 403（管理员/卖家读得到订单但支付意图
     * 只能由买方发起）→ 409（非待支付）→ <b>503</b>（渠道未装配）。503 刻意放在任何写之前：
     * {@code payments.merchantIdOf} 解析不出收单主体时（{@code feige.v2.payment.wechat.*} 未配置，
     * 即本环境没有任何支付渠道），既不开钱包户也不建支付单——反过来先写再失败，会留下一批
     * 永远等不到渠道的假单。这与钱包充值的 TIANQUE 未装配 503 同一条 fail-closed 口径。
     *
     * <p>担保户按"缺才开"解析（与 {@code openWalletAccount} 同一纪律）：首单前该租户可能还没有
     * PLATFORM_ESCROW 账户，币种不符或缺失时现开 LIABILITY 账户——capture 落账（贷担保户）
     * 与后续放款都依赖它存在，让租户首单自我完备比"要求预置脚本跑过"可靠。
     *
     * <p>幂等：同一把 {@code Idempotency-Key} 重放返回首次那笔支付单的真实状态
     * （{@code createPayment} 的摘要含 bizType/bizId，换业务对象的键复用会被识别为
     * {@code IDEMPOTENT_KEY_REUSED}）。订单锁覆盖金额读取到支付单创建；不同键的重复受理由
     * 资金域的同业务非终态支付单检查与唯一键裁决。
     */
    @PostMapping("/{id}/pay")
    @ResponseStatus(HttpStatus.CREATED)
    public com.feige.v2.web.rest.money.V2PaymentController.PaymentView paySecondhandOrder(
            @PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        return unitOfWork.inTransaction(() -> createPaymentForLockedOrder(actor, key, orderId, request));
    }

    private com.feige.v2.web.rest.money.V2PaymentController.PaymentView createPaymentForLockedOrder(
            ActiveTenant actor, IdempotencyKey key, PublicId orderId, HttpServletRequest request) {
        SecondhandOrder order = trades.findForActorForUpdate(actor, orderId);
        if (!order.buyerId().equals(actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("支付意图只能由买方发起");
        }
        if (!order.paymentRequired()) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("零元赠送订单无需支付，不能创建支付意图");
        }
        var previous = payments.completedTradePayment(actor.tenantId(), actor.actorId(),
                com.feige.v2.contracts.money.PaymentBizType.SECONDHAND, orderId, key);
        if (previous.isPresent()) {
            return com.feige.v2.web.rest.money.V2PaymentController.viewOf(previous.get());
        }
        if (order.orderState() != TradeOrderState.RESERVED) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("订单当前不可支付: "
                    + stateOf(order) + "（仅待支付的订单可以发起）");
        }
        requireAction(actor, orderId, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_ORDER_PAY);
        // 收单渠道按租户解析（学校收款账号可挂天阙收单），付款人 openid 缺绑定即拒绝建单。
        PaymentChannel channel = channelSupport.channelOf(actor.tenantId(), PaymentChannel.WECHAT);
        String merchantId = payments.merchantIdOf(actor.tenantId(), channel);
        var frozenRoute = trades.feeSnapshot(order.tenantId(), order.orderId())
                .map(SecondhandFeeSnapshot::paymentRoute).orElse(null);
        if (frozenRoute != null
                && (!channel.name().equals(frozenRoute.channel()) || !merchantId.equals(frozenRoute.merchantId()))) {
            throw ErrorCode.CONFLICT.of("收款渠道或商户已变更，请取消未付款订单后重新下单");
        }
        String payerOpenid = channelSupport.payerOpenidOf(actor.tenantId(), actor.actorId());
        Money amount = order.price();
        LedgerAccount wallet = wallets.findWalletAccount(actor.tenantId(), actor.actorId(), amount.currency())
                .orElseGet(() -> wallets.openWalletAccount(actor.tenantId(), actor.actorId(), amount.currency()));
        LedgerAccount escrow = escrowAccountOf(actor.tenantId(), amount.currency());
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(actor.tenantId(), actor.actorId(),
                        wallet.accountId(), escrow.accountId(), merchantId, channel, amount,
                        com.feige.v2.contracts.money.PaymentBizType.SECONDHAND.name(), orderId, key,
                        TraceIdFilter.of(request), payerOpenid, actor));
        return com.feige.v2.web.rest.money.V2PaymentController.viewOf(
                payments.findForTenant(actor.tenantId(), created.paymentOrderId()));
    }

    private void requireAction(ActiveTenant actor, PublicId objectId,
                               com.feige.v2.contracts.access.BusinessAction action) {
        if (actionDecisions != null) actionDecisions.require(actor, objectId, null, action);
    }

    /**
     * 订单状态轨迹（契约 {@code GET /api/v2/secondhand/orders/{id}/timeline}）：买卖双方可见的脱敏投影。
     *
     * <p>数据源是 {@code trade_order_move} 的 append-only 事实；租户与当事人校验沿用
     * {@code TradeApplicationService#orderTimeline} 的 {@code findForActor}（非当事人 403、跨校 404）。
     * 只下发动作/三轴前后值/执行者角色/时间/版本：{@code reason}、{@code approvalRef}、
     * {@code operatorId}、{@code traceId} 一律不下发——其中可能含管理端处置备注与内部引用。
     */
    @GetMapping("/{id}/timeline")
    public OrderTimelineResponse orderTimeline(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<com.feige.v2.commerce.domain.support.StateMove> moves =
                trades.orderTimeline(actor, requireId(id));
        return new OrderTimelineResponse(moves.stream()
                .map(V2SecondhandOrderController::timelineEntry)
                .toList());
    }

    private static OrderTimelineEntry timelineEntry(com.feige.v2.commerce.domain.support.StateMove move) {
        return new OrderTimelineEntry(move.action(), move.orderStateFrom(), move.orderStateTo(),
                move.paymentStateFrom(), move.paymentStateTo(), move.shippingStateFrom(),
                move.shippingStateTo(), move.operatorRole().name(), move.at(), move.toVersion());
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code SecondhandOrderTimelineEntry}：当事人可见的脱敏状态迁移事实。 */
    public record OrderTimelineEntry(String action, String orderStateFrom, String orderStateTo,
                                     String paymentStateFrom, String paymentStateTo,
                                     String shippingStateFrom, String shippingStateTo,
                                     String operatorRole, java.time.Instant movedAt, long toVersion) {
    }

    /** 契约 {@code SecondhandOrderTimelineResponse}：一单的迁移事实有界，不设游标。 */
    public record OrderTimelineResponse(List<OrderTimelineEntry> items) {
    }

    /** 契约 {@code SecondhandOrderCreateRequest}；未声明字段由 {@code fail-on-unknown-properties} 拒成 400。 */
    public record SecondhandOrderCreateRequest(@NotNull PublicId listingId, @NotNull @PositiveOrZero Long amountMinor,
                                               @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                               @PositiveOrZero Long listingVersion,
                                               @Pattern(regexp = "^[0-9a-f]{64}$") String quoteFingerprint,
                                               @Size(max = 200) String pickupAddress,
                                               @Size(max = 200) String remark, PublicId offerId,
                                               @Size(max = 20) List<@NotBlank @Size(max = 36)
                                                       String> consentedAgreementRevisionIds,
                                               @Valid MeetingSelectionRequest meeting) {
    }

    public record MeetingSelectionRequest(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,31}") String placeCode,
                                          @NotNull @jakarta.validation.constraints.Positive Long policyVersion,
                                          @NotNull Instant at) {
        com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection toDomain() {
            return new com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection(placeCode, policyVersion, at);
        }
    }

    /** 契约 {@code SecondhandShipRequest}。 */
    public record SecondhandShipRequest(@NotNull DeliveryMode deliveryMode, @Size(max = 64) String trackingNo,
                                        @Size(max = 200) String note) {

        /**
         * 契约 {@code SecondhandShipRequest.deliveryMode}。
         *
         * <p>{@code ERRAND}（2026-11-09）：卖家叫了跑腿、骑手把这货送到买家手上。它是**无运单交付**，
         * 但比自取更严格：必须已经有一笔挂在<b>本单</b>名下的跑腿单，且那笔跑腿单已收到钱——
         * 否则买家会看到"已发货·跑腿送达"而根本没人在跑（见 {@code requireErrandOnTheWay}）。
         */
        public enum DeliveryMode {
            CAMPUS_PICKUP, EXPRESS, IN_PERSON, ERRAND
        }
    }

    /** 契约 {@code SecondhandRefundRequest}。 */
    /** 卖家同意退款的可选说明（不传/空白由服务端落默认理由）。 */
    public record SellerRefundApproveRequest(@Size(max = 512) String reason) {
    }

    /** 卖家拒绝退款：理由必填，买家页原样展示（2~512 字，前后空白由服务端折叠）。 */
    public record SellerRefundRejectRequest(@NotBlank @Size(min = 2, max = 512) String reason) {
    }

    public record SecondhandRefundRequest(@NotNull @PositiveOrZero Long refundAmountMinor,
                                          @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                          @NotNull RefundReason reason, @Size(max = 1000) String detail) {

        /** 契约 {@code SecondhandRefundRequest.reason}。 */
        public enum RefundReason {
            NOT_AS_DESCRIBED, DAMAGED, NOT_RECEIVED, CHANGE_MIND, SELLER_CANCEL, OTHER
        }
    }

    /** 契约 {@code ArbitrationRequest}；举证不在立案里，见 {@link #submitArbitrationEvidence}。 */
    public record ArbitrationRequest(@NotNull ClaimType claimType,
                                     @NotNull @Size(min = 5, max = 2000) String description,
                                     @PositiveOrZero Long claimedAmountMinor,
                                     @Pattern(regexp = "^[A-Z]{3}$") String currency) {

        /** 契约 {@code ArbitrationRequest.claimType}。 */
        public enum ClaimType {
            REFUND_FOR_ME, REFUND_FOR_SELLER, SPLIT, COMPENSATION
        }
    }

    /** 契约 {@code ArbitrationEvidenceRequest}。 */
    public record ArbitrationEvidenceRequest(@NotNull @Size(min = 1, max = 512) String fileReference,
                                             @Size(max = 500) String description) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code SecondhandOrderListResponse}。 */
    public record SecondhandOrderPage(List<SecondhandOrderView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code SecondhandOrder}。
     *
     * <p>{@code state} 是五轴（订单/付款/物流/担保/结算）的<b>展示派生值</b>，映射见 {@link #stateOf}：
     * 契约没有 CANCELLED 位，取消中的订单按其付款进度落到 REFUND_REQUESTED / REFUNDED / CLOSED 三档。
     */
    public record SecondhandOrderView(PublicId id, PublicId listingId, String orderNo, String listingTitle,
                                      PublicId coverMediaId, PartyView buyer, PartyView seller,
                                      State state, Long amountMinor, Long refundAmountMinor, String currency,
                                      boolean escrowReleased, ArbitrationState arbitrationState,
                                      PublicId arbitrationCaseId, String deliveryMode, String trackingNo,
                                      String remark, String shipNote,
                                      Long version, Instant createdAt, Instant paidAt, Instant shippedAt,
                                      Instant confirmedAt, Instant completedAt, String pickupAddress,
                                      Instant autoConfirmDeadlineAt, FeeBreakdownView feeBreakdown,
                                      Instant refundDecisionDeadlineAt, Instant refundRejectedAt,
                                      String refundRejectReason, ErrandLinkView errand,
                                      /**
                                       * 货款到账期截止时刻（V179）：{@code null} = 这单没有到账期
                                       * （还没放款 / 已解冻 / 未接线）。有值时表示"这笔钱已进卖家账户、
                                       * 到这一刻前不可提现，期内可原路退款"，期满后平台只调解。
                                       */
                                      Instant payoutHoldUntil,
                                      /**
                                       * 仲裁举证截止时刻（V183）：举证时长按后台配置（1~168 小时，默认 48），
                                       * 立案那一刻算死、随案件落库，事后改配置不回改已开案件。
                                       * 只在最近一件案子仍处于举证中（{@code arbitrationState=OPEN}）时出现；
                                       * 从未立案/已结案一律 {@code null}——不给当事人一个已经过去的倒计时。
                                       */
                                      Instant evidenceDeadline,
                                      /**
                                       * 买方付款截止时刻（V184）：窗口按后台配置（{@code commerce.trade.paymentWindowMinutes}，
                                       * 默认 30 分钟）。只在待付款时给值；配置成"不自动关单"时为 {@code null}，
                                       * 客户端据此不显示一个到点也不会发生任何事的倒计时。
                                       */
                                      Instant paymentDeadlineAt,
                                      /**
                                       * 卖家发货截止时刻：窗口按后台配置（{@code commerce.trade.shipDeadlineHours}，默认 72 小时）。
                                       * 只在"已付款未发货"给值；配置成 0（不自动关单）时为 {@code null}。
                                       */
                                      Instant shipmentDeadlineAt,
                                      /**
                                       * 兜底放款截止时刻（V183 的"兜底放款等待"对外可读版）：确认收货后钱仍压在担保里时，
                                       * 卖家最迟何时会被系统自动放款 = {@code receivedAt + 后台配置天数（默认 7 天）}。
                                       * 钱已放款 / 退款在途 / 结算已提交时为 {@code null}。
                                       */
                                      Instant autoReleaseDeadlineAt,
                                      /**
                                       * 二手评价截止时刻（2026-11-14）：订单完结后，后台配置的窗口
                                       *（{@code commerce.trade.ratingWindowDays}，默认 15 天，0=不设限）走完就不可再评。
                                       * 未完结点或窗口设成 0 时为 {@code null}；有值时客户端提示当事人"在此刻前可评价"。
                                       */
                                      Instant ratingDeadlineAt, boolean freeGift, Instant giftClaimDeadlineAt) {

        /** 契约 {@code SecondhandOrderState}。 */
        public enum State {
            CREATED, AWAITING_PAYMENT, PAID, SHIPPED, CONFIRMED, REFUND_REQUESTED, REFUNDED, COMPLETED, CLOSED
        }

        /** 契约 {@code SecondhandOrder.arbitrationState}。 */
        public enum ArbitrationState {
            NONE, OPEN, RESOLVED, REJECTED
        }
    }

    /** 契约 {@code SecondhandFeeBreakdown}：费用快照的真实分项（分）。 */
    public record FeeBreakdownView(long itemAmountMinor, long buyerServiceFeeMinor, long sellerCommissionMinor,
                                   long buyerTotalMinor, long sellerNetMinor, long platformRevenueMinor,
                                   long errandFeeMinor, String currency) {
    }

    /**
     * 契约 {@code SecondhandOrderErrandLink}：这笔二手交易叫过的跑腿单（V155 只读投影）。
     *
     * <p>只有三个事实：单号、{@code ErrandOrderState} 原词、发起时刻。**不**带骑手、手机号、
     * 收货码、赏金——那是跑腿单自己的可见性口径，不因为"是这笔交易的当事人"就顺带下发。
     */
    public record ErrandLinkView(String orderNo, String state, Instant createdAt) {
    }

    /**
     * 契约 {@code AuthorSnapshotPublic} 的可用子集：只有 {@code authorId}。
     *
     * <p>{@code handle}/{@code verification}/{@code avatarUrl} 在身份域没有"按账号 ID 读展示事实"的出口，
     * 一律省略——尤其不按"交易对手多半已认证"猜一个 {@code verification}。
     */
    public record PartyView(PublicId authorId, String handle, String verification) {

        /** 契约 {@code AuthorSnapshotPublic} 要求 handle/verification 必填：由身份侧作者快照供给真实事实。 */
        public static PartyView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId accountId) {
            return ofSnapshot(accountId, authors.findAuthor(accountId).orElse(null));
        }

        /** 批量路径直构（订单列表 N+1 收口）：快照由调用方 {@code findAuthors} 一把取齐。 */
        public static PartyView ofSnapshot(PublicId accountId,
                                           com.feige.v2.contracts.identity.AuthorSnapshot snapshot) {
            return snapshot == null
                    ? new PartyView(accountId, null, null)
                    : new PartyView(accountId, snapshot.handle(), snapshot.verification().name());
        }
    }

    // ------------------------------------------------------------------ 映射

    /** 订单聚合 → 契约视图：只搬事实，派生值只有 {@code state} 与 {@code arbitrationState} 两处。 */
    SecondhandOrderView viewOf(SecondhandOrder order) {
        return viewOf(order, listings.coverMediaIdsIn(order.tenantId(), java.util.List.of(order.listingId())));
    }

    /** 单订单的到账期查法：走同一批量口子，只是这批发一条——不另写一份 SQL 口径。 */
    private java.util.Map<PublicId, Instant> holdUntilOf(SecondhandOrder order) {
        return trades.payoutHoldUntilOf(order.tenantId(), java.util.List.of(order.orderId()));
    }

    /**
     * 领域订单 → 契约 {@code SecondhandOrder}。订单卡/详情直接展示商品标题快照
     * （{@code itemTitle}，下单时冻结）与封面（批量取，软删/无图缺席即"无图占位"）——
     * 买家点开历史订单时不因商品下架而失去"这单买过什么"的事实。
     */
    SecondhandOrderView viewOf(SecondhandOrder order, java.util.Map<PublicId, PublicId> covers) {
        return viewOf(order, covers, null, null, holdUntilOf(order));
    }

    /**
     * 来源反查（V155）：这笔交易"最新一张"跑腿单，拿不到就是没有（不猜、不造）。
     *
     * <p>关闭入口后前端仍在旧版本时这里照样能读（三列为 NULL 的历史单直接缺席），因此不需要
     * 功能开关；跨域失败不应该把整张订单详情打成错误态——反查是附加事实，读写分离在这里
     * 是刻意的：查询异常向上抛反而会让"订单详情"不可用。
     */
    private ErrandLinkView errandLinkOf(SecondhandOrder order) {
        if (errands == null) {
            return null; // 旧测试构造器没有跑腿域，视图如实省略整格
        }
        return errands.sourceLink(order.tenantId(),
                        com.feige.v2.commerce.domain.errand.ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        order.orderId())
                .map(link -> new ErrandLinkView(link.orderNo(), link.state(), link.createdAt()))
                .orElse(null);
    }

    private SecondhandOrderView viewOf(SecondhandOrder order, java.util.Map<PublicId, PublicId> covers,
                                       java.util.Map<PublicId, com.feige.v2.contracts.identity.AuthorSnapshot> parties,
                                       ErrandLinkView errand,
                                       java.util.Map<PublicId, Instant> holdUntil) {
        Money price = order.price();
        // 自动确认收货截止时刻：仅发货后（shippedAt 非空）才有意义；未发货/已终态缺席（领域方法本身已守卫）。
        Instant autoConfirmDeadline = trades.autoConfirmDeadline(order).orElse(null);
        // 付款截止（V184）与发货截止：与超时扫描同一口径（读后台热值），配置成"不自动"时缺席。
        Instant paymentDeadline = trades.paymentDeadline(order).orElse(null);
        Instant shipmentDeadline = trades.shipmentDeadline(order).orElse(null);
        Instant autoReleaseDeadline = trades.autoReleaseDeadline(order).orElse(null);
        // 评价截止（2026-11-14）：完结才有；窗口设成 0（不设限）或缺席时不外显
        Instant ratingDeadline = trades.ratingDeadline(order).orElse(null);
        PartyView buyer = parties == null
                ? PartyView.of(authors, order.buyerId())
                : PartyView.ofSnapshot(order.buyerId(), parties.get(order.buyerId()));
        PartyView seller = parties == null
                ? PartyView.of(authors, order.sellerId())
                : PartyView.ofSnapshot(order.sellerId(), parties.get(order.sellerId()));
        return new SecondhandOrderView(order.orderId(), order.listingId(), order.orderNo(), order.itemTitle(),
                covers.get(order.listingId()), buyer, seller, stateOf(order), price.minor(),
                order.refundedAmount().isPositive() ? order.refundedAmount().minor() : null, price.currency(),
                order.escrowState() == TradeEscrowState.RELEASED, arbitrationStateOf(order),
                order.latestArbitrationCaseId(), order.carrierCode(), order.trackingNo(),
                order.remark(), order.shipNote(), order.version(), order.createdAt(), order.paidAt(),
                order.shippedAt(), order.receivedAt(), order.completedAt(), order.pickupAddress(),
                autoConfirmDeadline, feeBreakdownOf(order), refundDecisionDeadlineOf(order),
                order.refundRejectedAt(), order.refundRejectReason(), errand,
                holdUntil == null ? null : holdUntil.get(order.orderId()), evidenceDeadlineOf(order),
                paymentDeadline, shipmentDeadline, autoReleaseDeadline, ratingDeadline,
                order.freeGift(), order.giftClaimDeadlineAt());
    }

    /**
     * 举证截止：只有案子还在举证中才有意义。
     *
     * <p>取 {@code arbitrations} 末项（最近一件）的 {@code evidenceDeadline}：案子已裁决/已执行时该时刻
     * 成为历史事实，不下发——否则当事人会看到一个早已过去、也早已不再约束任何人的"倒计时"。
     * 直接从值列表取而不是走 {@code latestArbitrationCaseId()} + {@code arbitration(caseId)}：
     * 视图映射在测试里跑在订单替身上，聚合方法拿不到真实现，用访问器更稳。
     */
    private Instant evidenceDeadlineOf(SecondhandOrder order) {
        List<ArbitrationCase> cases = order.arbitrations();
        if (cases == null || cases.isEmpty()) {
            return null;
        }
        ArbitrationCase latest = cases.get(cases.size() - 1);
        return latest.state() == ArbitrationCase.State.FILED ? latest.evidenceDeadline() : null;
    }

    /**
     * 退款协商倒计时：仅"退款在途"时有值，基准是申请时刻（取消轴）而非发货/完成轴。
     * 与超时自动审批共用 {@code settlementRetryDelay} 一个窗口——客户看到的截止时刻
     * 必须就是调度器据以自动通过的同一个时刻，不能各写一份。
     */
    private Instant refundDecisionDeadlineOf(SecondhandOrder order) {
        return trades.refundDecisionDeadline(order).orElse(null);
    }

    /** 费用快照 → 契约明细；历史无快照的订单省略整格，不用当前费率补算。 */
    private FeeBreakdownView feeBreakdownOf(SecondhandOrder order) {
        return trades.feeSnapshot(order.tenantId(), order.orderId())
                .map(snapshot -> new FeeBreakdownView(snapshot.itemAmount().minor(),
                        snapshot.buyerServiceFee().minor(), snapshot.sellerCommission().minor(),
                        snapshot.buyerTotal().minor(), snapshot.sellerNet().minor(),
                        snapshot.platformRevenue().minor(), snapshot.errandFee().minor(),
                        snapshot.itemAmount().currency()))
                .orElse(null);
    }

    /**
     * 五轴 → 契约单值状态。优先级按"钱在哪"最要紧排：退款在途/已退完时，主流程走到哪一步都只是背景。
     *
     * <p>域内 {@code CANCELLED} 在契约里没有枚举位：已捕获资金的取消单必然是"待退款"或"已退款"
     * （领域不变量如此要求，资金不得悬空），未付款的取消/关闭都落到 {@code CLOSED}。
     */
    static SecondhandOrderView.State stateOf(SecondhandOrder order) {
        PaymentState payment = order.paymentState();
        if (payment == PaymentState.REFUND_REQUESTED) {
            return SecondhandOrderView.State.REFUND_REQUESTED;
        }
        if (payment == PaymentState.REFUNDED_FULL) {
            return SecondhandOrderView.State.REFUNDED;
        }
        TradeOrderState state = order.orderState();
        return switch (state) {
            case CREATED -> SecondhandOrderView.State.CREATED;
            case RESERVED -> SecondhandOrderView.State.AWAITING_PAYMENT;
            case PAID -> SecondhandOrderView.State.PAID;
            case SHIPPED -> SecondhandOrderView.State.SHIPPED;
            case COMPLETED -> order.escrowState() == TradeEscrowState.RELEASED
                    ? SecondhandOrderView.State.COMPLETED : SecondhandOrderView.State.CONFIRMED;
            case CANCELLED, CLOSED -> SecondhandOrderView.State.CLOSED;
        };
    }

    /** 仲裁案列表 → 契约四值：未执行完的案子对当事人来说仍然"在争议中"。 */
    static SecondhandOrderView.ArbitrationState arbitrationStateOf(SecondhandOrder order) {
        List<ArbitrationCase> cases = order.arbitrations();
        if (cases.isEmpty()) {
            return SecondhandOrderView.ArbitrationState.NONE;
        }
        SecondhandOrderView.ArbitrationState latest = SecondhandOrderView.ArbitrationState.NONE;
        for (ArbitrationCase caseItem : cases) {
            if (!caseItem.executed()) {
                return SecondhandOrderView.ArbitrationState.OPEN;
            }
            latest = caseItem.ruling() == ArbitrationCase.Ruling.DISMISS_CLAIM
                    ? SecondhandOrderView.ArbitrationState.REJECTED : SecondhandOrderView.ArbitrationState.RESOLVED;
        }
        return latest;
    }

    // ------------------------------------------------------------------ 私有

    /** 平台担保户按"缺才开"解析，币种必须与订单应付一致（见 {@link #paySecondhandOrder}）。 */
    private LedgerAccount escrowAccountOf(long tenantId, String currency) {
        return ledger.findPlatformAccount(tenantId, LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY,
                        currency)
                .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), tenantId,
                        LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY, currency)));
    }

    /** 契约 {@code role} 只有两个取值；其它值判 400 而不是退回默认视角——静默换视角会返回错集。 */
    private static PartyRole partyRole(String raw) {
        String value = raw == null || raw.isBlank() ? PartyRole.BUYER.name() : raw.trim().toUpperCase(Locale.ROOT);
        try {
            return PartyRole.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("role 只支持 BUYER/SELLER，收到 " + raw);
        }
    }

    /**
     * 游标对外是<b>不透明</b>字符串（契约 pattern 允许非 UUID 形态），但当前仓储的游标语义就是
     * "上一页最后一条订单的 UUIDv7"（{@code WHERE id > cursor}）。不先判形状会在解析处抛
     * {@code IllegalArgumentException} → 500，把一个客户端缺陷报成服务端故障。
     */
    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return raw;
    }

    private static Money money(Long minor, String currency) {
        if (minor == null) {
            throw ErrorCode.VALIDATION_FAILED.of("金额必填（单位：分）");
        }
        return Money.ofMinor(minor, currency == null ? Money.CNY : currency);
    }

    /** 契约的枚举理由与自由文本 detail 合并成领域的一段主张文本，两项都是用户自己写的事实。 */
    private static String refundReason(SecondhandRefundRequest body) {
        String detail = body.detail();
        return detail == null || detail.isBlank() ? body.reason().name() : body.reason().name() + "：" + detail.trim();
    }

    /**
     * 写操作缺 Idempotency-Key 直接 400：状态机靠它区分"重放"与"二次执行"，放 {@code null} 进领域
     * 只会在 {@code Objects.requireNonNull} 处炸成无法定位的 500。下单要把同一个键交给用例，故返回它。
     */
    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("二手订单写操作必须携带 Idempotency-Key 头");
        }
        return key;
    }

    /**
     * 可售判定调用商品聚合自己的谓词 {@link SecondhandListing#purchasable()}：{@code detail} 作为读用例
     * 故意允许买家翻看 LOCKED/SOLD 的商品（"这单曾经买过什么"是用户自己的事实），但下单只能打在
     * 在架商品上。不判这一步的话，对已售出的商品下单会一路走到库存预占才以"库存被抢完"失败——
     * 那是把一个状态问题报成另一个问题。
     */
    private static void requirePurchasable(SecondhandListing listing) {
        if (!listing.purchasable()) {
            throw ErrorCode.CONFLICT.of("商品当前不可下单: " + listing.state());
        }
    }

    /**
     * 客户端提交价与商品价必须<b>完全相等</b>（分位与币种两项）：契约把 amountMinor 定义成"与服务端
     * 商品价的核对值"，不等即 409。只比分位不够——12800 日元与 12800 元在数值上相同，
     * 而订单金额与担保资金都只认 CNY。
     */
    /**
     * 买家承担时这一趟的跑腿费（合票，owner 2026-11-09）：商品详情里<b>卖家填的重量</b> +
     * 后台按公斤档位配置的价格；卖家承担或商品没标重量则不收（0）。
     *
     * <p>跑腿费是"预估"而不是客户输入：重量是商品事实、档位是后台配置，两者都在服务端，
     * 客户端只拿到合票金额，无从影响其中任何一项。超最重档/后台未开启 ⇒ 本次不收（0），
     * 由卖家发货时再走人工报价——这与"超重不给价、提示人工报价"的既有口径一致。
     */
    private SecondhandErrandFeeQuote errandFeeFor(long tenantId, SecondhandListing listing) {
        if (errandPricing == null || listing.weightGrams() <= 0) {
            return new SecondhandErrandFeeQuote(Money.ZERO_CNY, null);
        }
        SecondhandErrandPricingService.PricingSnapshot snapshot = errandPricing.snapshot(tenantId);
        FeeBearer bearer = errandBearers == null
                ? snapshot.pricing().defaultFeeBearer()
                : errandBearers.bearerOr(tenantId, listing.listingId(),
                        snapshot.pricing().defaultFeeBearer());
        if (bearer != FeeBearer.BUYER) return new SecondhandErrandFeeQuote(Money.ZERO_CNY, null);
        return errandPricing.resolveFee(snapshot, listing.weightGrams())
                .map(priced -> new SecondhandErrandFeeQuote(priced.fee(), priced.revision()))
                .orElseGet(() -> new SecondhandErrandFeeQuote(Money.ZERO_CNY, null));
    }

    private record SecondhandErrandFeeQuote(Money fee, Integer pricingRevision) {
    }

    private static void requireClientPriceMatches(SecondhandOrderCreateRequest body, Money price,
                                                  boolean fromOffer) {
        Money quoted = Money.ofMinor(body.amountMinor(), body.currency());
        if (!quoted.equals(price)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("客户端提交价 " + quoted + " 与"
                    + (fromOffer ? "已接受还价 " : "商品价 ") + price
                    + " 不一致：成交金额只认服务端读到的价格，请按当前价格重新下单");
        }
    }

    /**
     * 契约 {@code state} 查询参数 → 端口派生状态过滤：与 {@code SecondhandOrderState} 同名校验，
     * 非法取值 400（拼错的 Tab 不能静默变成"全部"）。null/空白 = 不过滤。
     */
    private static SecondhandOrderRepository.ListState parseListState(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SecondhandOrderRepository.ListState.valueOf(raw.strip());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("state 取值不在契约 SecondhandOrderState 之内: " + raw.strip());
        }
    }

    /**
     * EXPRESS 必须有运单号；当面交付/校内自取无运单，运单号可省（V73 起随 CAS 落库并回显）。
     *
     * <p>反向也拒：无运单交付携带非空单号 ⇒ 400。自取交接点位自 V70 起有 {@code pickup_address} 自己的列
     * （见 {@link #create} 的注释"不逼客户端填假单号"），把别的字符串塞进 {@code tracking_no} 会被
     * 小程序与管理端档案按"运单号"显示，运营据此去追一条并不存在的快递；列注释与
     * {@code SecondhandOrder.ShipmentProof} 的口径都是"无运单交付保持 NULL"。
     */
    /**
     * 「跑腿送达」发货闸门：跑腿单必须已存在且已付。
     *
     * <p>这一档最容易撒谎：卖家点一下就能把订单标成已发货，而货还在宿舍里。所以不放行"先标已发、
     * 再慢慢叫骑手"——要求来源单上最新一张跑腿单的 {@code paymentState} 已真实持款（{@code PAID} 或已捕获）。
     * 合票（V170）买家承担时，那笔钱在二手担保户里，本闸门暂时仍要求跑腿单自身已付：
     * 跨单代收到账（V171+）落地后这里才放宽，绝不在闸门上先假设"钱已经在了"。
     */
    private void requireErrandOnTheWay(long tenantId, PublicId orderId, SecondhandShipRequest body) {
        if (body.deliveryMode() != SecondhandShipRequest.DeliveryMode.ERRAND) {
            return;
        }
        Invariant.check(errands != null, ErrorCode.CAPABILITY_NOT_CONFIGURED,
                "跑腿能力未装配，不能按「跑腿送达」发货");
        var link = errands.sourceLink(tenantId,
                        com.feige.v2.commerce.domain.errand.ErrandOrder.ErrandSource.SECONDHAND_ORDER, orderId)
                .orElseThrow(() -> ErrorCode.CONFLICT.of(
                        "这笔订单还没有跑腿任务：请先叫跑腿（带 source=本单）再按「跑腿送达」发货"));
        Invariant.check(link.paid(), ErrorCode.CONFLICT,
                "跑腿单 " + link.orderNo() + " 还没收到跑腿费，不能先标「跑腿送达」");
    }

    private static void requireTrackedDelivery(SecondhandShipRequest body) {
        if (body.deliveryMode() == SecondhandShipRequest.DeliveryMode.EXPRESS
                && (body.trackingNo() == null || body.trackingNo().isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("EXPRESS 发货必须提供运单号（快递单号）");
        }
        if (body.deliveryMode() != SecondhandShipRequest.DeliveryMode.EXPRESS
                && body.trackingNo() != null && !body.trackingNo().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(body.deliveryMode() + " 是无运单交付，不能填运单号："
                    + "自取交接点位请写 pickupAddress，写进 trackingNo 会被显示成快递单号");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
