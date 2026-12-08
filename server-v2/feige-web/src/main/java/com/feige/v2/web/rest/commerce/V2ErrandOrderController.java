package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminComplete;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.ErrandApplicationService.ListErrands;
import com.feige.v2.commerce.application.ErrandApplicationService.OpenDispute;
import com.feige.v2.commerce.application.ErrandApplicationService.PlacementRequest;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.application.ErrandApplicationService.ReleaseErrand;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.ErrandOrderRepository.PartyRole;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿订单的交付面（V4 履约）。
 *
 * <p>交付层只做四件事：已验签的租户与身份、契约字段绑成命令、调用应用服务、聚合事实翻成契约视图。
 * 谁能接单（资质+定位同意+首点）、谁能取货/送达（证据快照）、谁能完成（收货码/到期/管理员），全部
 * 留在状态机与各应用服务里。V4 词汇：{@code state} 直接使用 11 值词表，不再做三轴派生折叠。
 *
 * <h2>V4 动作路由</h2>
 * <ul>
 *   <li>{@code /accept} → 携带定位同意（版本+文本版本+首点）；未同意/无有效首点 422；</li>
 *   <li>{@code /location} → 履约期定位上报（幂等键 providerEventId）；</li>
 *   <li>{@code /pickup}/{@code /deliver} → 阶段证据随动作提交（按订单快照策略校验）；</li>
 *   <li>{@code /receipt-code} → 骑手提交四位收货码完成（{@code COMPLETED_MANUAL}）；发布者查看走
 *       {@code GET /receipt-code}；V4 起"用户确认完成"入口移除（自动完结/收货码/管理员三种方式）；</li>
 *   <li>{@code /dispute} → 待确认期异议（阻断自动完结）或售后期争议（不改写完成事实）；</li>
 *   <li>{@code /cancel} → 仅发布者（未接单）与超时入口；管理员取消走 {@code POST /api/v2/admin/orders}。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/errand/orders")
public class V2ErrandOrderController {

    private final ErrandApplicationService errands;
    private final ErrandEvidenceService evidence;
    private final ErrandLocationService locations;
    private final ErrandReceiptCodeService receiptCodes;
    private final ErrandFulfillmentConfigService fulfillmentConfigs;
    private final PaymentApplicationService payments;
    private final WalletApplicationService wallets;
    private final LedgerApplicationService ledger;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;
    private volatile com.feige.v2.commerce.application.ErrandRiderInviteService riderInvites;

    @org.springframework.beans.factory.annotation.Autowired
    void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setRiderInvites(com.feige.v2.commerce.application.ErrandRiderInviteService riderInvites) {
        this.riderInvites = Objects.requireNonNull(riderInvites, "riderInvites");
    }

    public V2ErrandOrderController(ErrandApplicationService errands,
                                   ErrandEvidenceService evidence,
                                   ErrandLocationService locations,
                                   ErrandReceiptCodeService receiptCodes,
                                   ErrandFulfillmentConfigService fulfillmentConfigs,
                                   PaymentApplicationService payments,
                                   WalletApplicationService wallets,
                                   LedgerApplicationService ledger,
                                   com.feige.v2.content.port.AuthorQueryPort authors,
                                   com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.fulfillmentConfigs = Objects.requireNonNull(fulfillmentConfigs, "fulfillmentConfigs");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.channelSupport = Objects.requireNonNull(channelSupport, "channelSupport");
    }

    // ------------------------------------------------------------------ 列表

    /** 我发布的 / 我接的。V4 起状态是单值词表，{@code state} 过滤在仓储谓词层兑现。 */
    @GetMapping
    public ErrandOrderPage listErrandOrders(@RequestParam(required = false) String cursor,
                                            @RequestParam(defaultValue = "20") int limit,
                                            @RequestParam(required = false) String role,
                                            @RequestParam(required = false) ErrandOrderState state,
                                            HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<ErrandOrder> page = errands.listMine(actor,
                new ListErrands(partyRole(role), requireCursor(cursor), limit, state));
        return new ErrandOrderPage(viewsOf(page.items()),
                page.nextCursor(), page.hasMore());
    }

    /** 本人订单页按当前页参与者集合批量加载资料，避免每条订单分别查账号与认证事实。 */
    private List<ErrandOrderView> viewsOf(List<ErrandOrder> orders) {
        List<PublicId> partyIds = orders.stream()
                .flatMap(order -> Stream.of(order.publisherId(), order.riderId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<PublicId, com.feige.v2.contracts.identity.AuthorSnapshot> parties = authors.findAuthors(partyIds)
                .stream()
                .collect(Collectors.toMap(com.feige.v2.contracts.identity.AuthorSnapshot::authorId,
                        Function.identity(), (first, ignored) -> first));
        return orders.stream().map(order -> viewOf(order, true, id -> PartyView.of(parties, id))).toList();
    }

    /** 骑手接单广场：本校 {@code PAID 且无骑手} 的订单池。**不下发收件地址**（见 {@link #viewOf(ErrandOrder, boolean)}）。 */
    @GetMapping("/open")
    public ErrandOrderPage listOpenOrders(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<ErrandOrder> page = errands.openPool(actor, requireCursor(cursor), limit);
        return new ErrandOrderPage(page.items().stream().map(order -> viewOf(order, false)).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 任务关键词搜索（用户侧）：本校"可接单（PAID 无骑手）+ 进行中（ACCEPTED/PICKED_UP/
     * DELIVERED_AWAITING_CONFIRMATION）"任务池按取货点/物品描述模糊匹配，游标分页与接单广场同口径。
     * **不下发收件地址**（进行中的单同样只发取货点，收件地址只在详情/履约上下文解锁）。
     */
    @GetMapping("/search")
    public ErrandOrderPage searchErrandOrders(@RequestParam String q,
                                              @RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              HttpServletRequest request) {
        if (q == null || q.trim().isEmpty() || q.trim().length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("q 为必填且长度须在 1~64 码点之间");
        }
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<ErrandOrder> page = errands.searchVisibleTasks(actor, q, requireCursor(cursor), limit);
        return new ErrandOrderPage(page.items().stream().map(order -> viewOf(order, false)).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 单订单详情（参与方/管理员）；详情时间线、证据、定位摘要由各子资源端点提供。 */
    @GetMapping("/{id}")
    public ErrandOrderView getErrandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(errands.findForParticipant(actor.tenantId(), requireId(id), actor));
    }

    // ------------------------------------------------------------------ 发布

    /**
     * 发布跑腿单：发布者/租户只取令牌，履约策略快照按本校已发布配置由服务端冻结
     * （未发布策略 503 fail-closed），币种锁 CNY。创建成功 = UNPAID 待支付；
     * 支付渠道接入前不会进入接单广场，客户端必须如实呈现待支付状态。
     */
    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ErrandOrderView createErrandOrder(@RequestBody @Valid ErrandOrderCreateRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireAction(actor, null, com.feige.v2.contracts.access.BusinessAction.ERRAND_ORDER_PLACE);
        IdempotencyKey key = requireIdempotencyKey(request);
        var placement = new PlacementRequest(actor.tenantId(),
                requireCampusId(actor, body.campusId()),
                body.requiredRiderTier() == null ? 1 : body.requiredRiderTier(),
                body.distanceMeters() == null ? 0 : body.distanceMeters(),
                body.serviceWindowStart(), body.serviceWindowEnd(),
                body.pickUpPoint().trim(), body.deliverToPoint().trim(),
                requireItemType(body.itemType()), body.itemDescription(), body.itemValueMinor(),
                Money.ofMinor(body.feeAmountMinor(), body.currency()),
                body.source() == null ? null : body.source().kind(),
                body.source() == null ? null : requireId(body.source().id()));
        var previous = errands.completedPlacement(placement, actor, key);
        if (previous.isPresent()) return viewOf(previous.get());
        ErrandFulfillmentPolicy policy = fulfillmentConfigs.publishedPolicy(actor.tenantId())
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of("本校尚未发布跑腿履约策略，暂不能发单"));
        // 费用闸门与策略同源同行（V98）：起送价/上限来自本校当前发布配置，不再用平台常量。
        ErrandFulfillmentConfigService.FeeBounds feeBounds = fulfillmentConfigs
                .publishedFeeBounds(actor.tenantId())
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of("本校尚未发布跑腿履约策略，暂不能发单"));
        // 价值声明上限与费用区间同源同行（V147）：本校当前发布配置，平台上限由 DTO 与领域兜底。
        long itemValueCeiling = fulfillmentConfigs.operationsOf(actor.tenantId()).itemValueCeilingMinor();
        ErrandOrder placed = errands.placeOrder(placement.withPolicy(policy, TraceIdFilter.of(request),
                feeBounds.minFeeMinor(), feeBounds.maxFeeMinor(), itemValueCeiling), actor, key);
        return viewOf(placed);
    }

    /**
     * 校区标识只认服务端事实（M2-2）：省略 = 使用本校学校级校区；显式提交时必须是同一个标识。
     *
     * <p>此前客户端硬编码一个常量 UUID，后台按真实校区配置的区域永远匹配不上。让客户端
     * "自报一个 UUID"不是兼容性，而是把区域闸的钥匙交给了调用方：换一个 UUID 就能绕过
     * 已经配置的服务区限制。多校区实体落地后，本方法改为"从本校校区目录校验"。
     */
    private static PublicId requireCampusId(ActiveTenant actor, PublicId requested) {
        PublicId schoolCampus = com.feige.v2.kernel.id.SchoolCampusId.of(actor.tenantId());
        if (requested == null || requested.equals(schoolCampus)) {
            return schoolCampus;
        }
        throw ErrorCode.VALIDATION_FAILED.of("campusId 不是本校校区标识；请省略该字段由服务端解析"
                + "（GET /api/v2/errand/campus 可读取当前值）");
    }

    /** 物品类型词表闸：契约外取值 400（词表是公开词表，直接点名不合法值）。 */
    private static String requireItemType(String raw) {
        try {
            return ErrandOrderCreateRequest.ItemType.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("itemType 不在契约词表内: " + raw
                    + "（可选 CATERING/DOCUMENT/FRESH/CAKE/FLOWER/DIGITAL/CLOTHING/EXPRESS/OTHER）");
        }
    }

    /**
     * 发布者为待支付订单发起支付（契约 {@code POST /errand/orders/{id}/pay}，201 + PaymentOrder）。
     *
     * <p>镜像二手 {@code paySecondhandOrder} 的<b>支付意图</b>模式与守卫顺序：
     * 401 → 400（缺 {@code Idempotency-Key}）→ 404/403（非参与方）→ 403（仅发布者）→
     * 409（非 UNPAID）→ <b>503</b>（渠道未装配，刻意放在任何写之前：既不开钱包户也不建支付单，
     * 不留永远等不到渠道的假单）。建的是 {@code payment_order}（金额 = 跑腿费服务端权威价，
     * {@code bizType=ERRAND}、{@code bizId=订单号}，入账账户 = 平台担保户），<b>不是入账</b>——
     * 钱有没有真收到由渠道回调与 {@code PAYMENT_SUCCEEDED} 事件链决定，本路由绝不推进订单状态。
     * 担保户按"缺才开"解析（与二手同纪律）。幂等：同一键重放返回首次那笔支付单。
     */
    @PostMapping("/{id}/pay")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public com.feige.v2.web.rest.money.V2PaymentController.PaymentView payErrandOrder(
            @PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        ErrandOrder order = errands.findForParticipant(actor.tenantId(), requireId(id), actor);
        if (!order.publisherId().equals(actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("支付意图只能由发布者发起");
        }
        var previous = payments.completedTradePayment(actor.tenantId(), actor.actorId(),
                com.feige.v2.contracts.money.PaymentBizType.ERRAND, order.orderId(), key);
        if (previous.isPresent()) {
            return com.feige.v2.web.rest.money.V2PaymentController.viewOf(previous.get());
        }
        if (order.orderState() != ErrandOrderState.UNPAID) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("订单当前不可支付: " + order.orderState()
                    + "（仅待支付的订单可以发起）");
        }
        requireAction(actor, order.orderId(), com.feige.v2.contracts.access.BusinessAction.ERRAND_ORDER_PAY);
        // 收单渠道按租户解析（学校收款账号可挂天阙收单），付款人 openid 缺绑定即拒绝建单。
        com.feige.v2.money.domain.payment.PaymentChannel channel =
                channelSupport.channelOf(actor.tenantId(), com.feige.v2.money.domain.payment.PaymentChannel.WECHAT);
        String merchantId = payments.merchantIdOf(actor.tenantId(), channel);
        String payerOpenid = channelSupport.payerOpenidOf(actor.tenantId(), actor.actorId());
        Money amount = order.fee();
        LedgerAccount wallet = wallets.findWalletAccount(actor.tenantId(), actor.actorId(), amount.currency())
                .orElseGet(() -> wallets.openWalletAccount(actor.tenantId(), actor.actorId(), amount.currency()));
        LedgerAccount escrow = escrowAccountOf(actor.tenantId(), amount.currency());
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(actor.tenantId(), actor.actorId(),
                        wallet.accountId(), escrow.accountId(), merchantId, channel, amount,
                        com.feige.v2.contracts.money.PaymentBizType.ERRAND.name(), order.orderId(), key,
                        TraceIdFilter.of(request), payerOpenid, actor));
        return com.feige.v2.web.rest.money.V2PaymentController.viewOf(
                payments.findForTenant(actor.tenantId(), created.paymentOrderId()));
    }

    private void requireAction(ActiveTenant actor, PublicId objectId,
                               com.feige.v2.contracts.access.BusinessAction action) {
        if (actionDecisions != null) actionDecisions.require(actor, objectId, null, action);
    }

    /** 平台担保户按"缺才开"解析，币种必须与跑腿费一致（与二手同口径）。 */
    private LedgerAccount escrowAccountOf(long tenantId, String currency) {
        return ledger.findPlatformAccount(tenantId, LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY,
                        currency)
                .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), tenantId,
                        LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY, currency)));
    }

    // ------------------------------------------------------------------ 骑手履约

    /** 骑手接单：携带定位同意与首点；并发抢单由条件更新裁决（409 ERRAND_ALREADY_TAKEN）。 */
    @PostMapping("/{id}/accept")
    public ErrandOrderView acceptErrandOrder(@PathVariable String id, @RequestBody @Valid AcceptRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        boolean invited = riderInvites != null && riderInvites.hasActiveInvite(actor.tenantId(), orderId,
                actor.actorId());
        requireAction(actor, orderId, invited
                ? com.feige.v2.contracts.access.BusinessAction.ERRAND_ACCEPT_INVITE
                : com.feige.v2.contracts.access.BusinessAction.ERRAND_ACCEPT_POOL);
        var consent = locations.buildConsentForAccept(actor.tenantId(), orderId, body.consentVersion(),
                body.consentTextVersion(), body.latitude(), body.longitude(), body.accuracyMeters(),
                body.capturedAt());
        return viewOf(errands.acceptOwnOrder(orderId, consent, actor, TraceIdFilter.of(request)));
    }

    /**
     * 骑手放弃接单（P2-31）：订单退回接单广场，发布者不必重新下单付款；不涉及任何资金动作。
     *
     * <p>只接受"接单骑手本人 + 订单处于 ACCEPTED"：已取货（PICKED_UP）走中转交接或联系管理员
     * （放回池子会让同一单被两位骑手同时持有）；管理员走取消/违约回退（那两条才退款）。
     * 拒绝口径：非本人 403；已取货或状态不符 409。
     */
    @PostMapping("/{id}/release")
    public ErrandOrderView releaseErrandOrder(@PathVariable String id,
                                              @RequestBody @Valid OrderReleaseRequest body,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder released = errands.releaseByRider(new ReleaseErrand(actor.tenantId(), requireId(id),
                body.note(), TraceIdFilter.of(request)), actor);
        return viewOf(released);
    }

    /** 履约期定位上报：幂等键为 providerEventId（请求体），重复上报幂等返回当前轨迹。 */
    @PostMapping("/{id}/location")
    public LocationReportView reportLocation(@PathVariable String id,
                                             @RequestBody @Valid LocationReportRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        var track = locations.recordLocation(actor.tenantId(), requireId(id), actor.actorId(), body.latitude(),
                body.longitude(), body.accuracyMeters(), body.capturedAt(), body.providerEventId(),
                Boolean.TRUE.equals(body.networkUnavailable()));
        return new LocationReportView(track.status().name(), track.anomalyReason(),
                track.lastPoint() == null ? null : track.lastPoint().capturedAt(), Instant.now());
    }

    /**
     * 发布者/管理员只读查看骑手位置摘要（GET /{id}/location）。
     *
     * <p>坐标由 {@link ErrandLocationService#summary} 按展示精度取整后下发，精确坐标永不出服务端；
     * 参与方与管理员资格在应用服务内一次判掉（非参与方 403、订单不存在 404）。只读无副作用，不要求幂等键。
     */
    @GetMapping("/{id}/location")
    public ErrandLocationSummaryView getErrandLocation(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        var summary = locations.summary(actor.tenantId(), requireId(id), actor);
        return new ErrandLocationSummaryView(summary.status(), summary.anomalyReason(),
                summary.displayLatitude(), summary.displayLongitude(), summary.lastReportAt(),
                summary.consented(), Instant.now());
    }

    /** 骑手取货：阶段证据随动作提交（REQUIRED 缺照片 422；DISABLED 上传 422）。 */
    @PostMapping("/{id}/pickup")
    public ErrandOrderView pickupErrandOrder(@PathVariable String id, @RequestBody @Valid StageEvidenceRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        String traceId = TraceIdFilter.of(request);
        submitEvidence(actor, orderId, ErrandEvidenceStage.PICKUP, body, key, traceId);
        return viewOf(errands.markPickedUp(new RecordPickup(actor.tenantId(), orderId,
                evidenceReference(body.evidence() == null ? null : body.evidence().mediaIds()), body.note(),
                traceId), actor));
    }

    /** 骑手送达：送达证据门禁 → 待确认（生成收货码、停止实时定位、计算自动完结截止）。 */
    @PostMapping("/{id}/deliver")
    public ErrandOrderView deliverErrandOrder(@PathVariable String id, @RequestBody @Valid StageEvidenceRequest body,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        String traceId = TraceIdFilter.of(request);
        submitEvidence(actor, orderId, ErrandEvidenceStage.DELIVERY, body, key, traceId);
        return viewOf(errands.markDelivered(new RecordDelivery(actor.tenantId(), orderId,
                evidenceReference(body.evidence() == null ? null : body.evidence().mediaIds()), body.note(),
                traceId), actor));
    }

    /** 骑手提交四位收货码完成订单（COMPLETED_MANUAL）；错误 422 + 剩余次数，锁定 429。 */
    @PostMapping("/{id}/receipt-code")
    public ErrandOrderView submitReceiptCode(@PathVariable String id,
                                             @RequestBody @Valid ReceiptCodeRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        CompletionResult result = errands.finishReceiptCodeCompletion(actor.tenantId(), requireId(id), body.code(),
                actor, key, TraceIdFilter.of(request));
        return viewOf(result.order());
    }

    /**
     * 用户异议：待确认期阻断自动完结；完成后走售后期争议（不改写完成事实）。
     *
     * <p>"已有打开中的异议"必须在按状态分流<b>之前</b>拦下（P2-38）：订单一旦进入 {@code DISPUTED}
     * 就不再是 {@code awaitingConfirmation}，会被分流到售后期分支，在那里撞上
     * {@code DISPUTED → POST_COMPLETION_DISPUTE} 的状态机拒绝，对外表现为
     * {@code TRADE_STATE_TRANSITION_DENIED}（还暴露内部状态名）。那样契约承诺的
     * {@code ERRAND_DISPUTE_ALREADY_OPEN}(60018, 409) 就成了永不出现的死码，前端为它写的专属文案
     * 也成了死分支。这里复用聚合根的同一判据（{@code dispute().status() == OPEN}）提前给出该码。
     */
    @PostMapping("/{id}/dispute")
    public ErrandOrderView openDispute(@PathVariable String id, @RequestBody @Valid DisputeRequest body,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder order = errands.findForParticipant(actor.tenantId(), requireId(id), actor);
        Invariant.check(order.dispute().status() != ErrandDisputeStatus.OPEN,
                ErrorCode.ERRAND_DISPUTE_ALREADY_OPEN, "异议已打开，请等待裁决");
        ErrandOrder disputed = order.orderState().awaitingConfirmation()
                ? errands.openDispute(new OpenDispute(actor.tenantId(), order.orderId(), body.category(),
                body.description(), TraceIdFilter.of(request)), actor)
                : errands.openPostCompletionDispute(new OpenDispute(actor.tenantId(), order.orderId(),
                body.category(), body.description(), TraceIdFilter.of(request)), actor);
        return viewOf(disputed);
    }

    /** 取消订单（发布者未接单）；接单后的取消/违约回退走客服与管理员入口。 */
    @PostMapping("/{id}/cancel")
    public ErrandOrderView cancelErrandOrder(@PathVariable String id, @RequestBody @Valid OrderCancelRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder cancelled = errands.cancel(new CancelErrand(actor.tenantId(), requireId(id),
                ErrandCloseKind.USER_CANCEL, null, cancelReason(body), TraceIdFilter.of(request)), actor);
        return viewOf(cancelled);
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /**
     * 契约 {@code ErrandOrderCreateRequest}：campusId 领域必填；币种必须 CNY（feeAmountMinor 为分，
     * 起送价 ¥2 由服务端强制）；物品类型必填（受控词表），价值声明选填——只是丢损参考，平台不提供保价；
     * 这里只钉平台上限，本校上限（V147，缺省 ¥5000）在下单用例里按发布配置判。
     * serviceWindowEnd 即"要求送达时间"（下单时冻结的绝对时限）。
     */
    public record ErrandOrderCreateRequest(PublicId campusId,
                                           @Min(1) Integer requiredRiderTier,
                                           @Min(0) Integer distanceMeters,
                                           @NotNull Instant serviceWindowStart,
                                           @NotNull Instant serviceWindowEnd,
                                           @NotBlank @Size(max = 120) String pickUpPoint,
                                           @NotBlank @Size(max = 120) String deliverToPoint,
                                           @NotBlank String itemType,
                                           @Size(max = 120) String itemDescription,
                                           @Min(0) @Max(10_000_000) Long itemValueMinor,
                                           @NotNull @Positive @Max(10_000_000) Long feeAmountMinor,
                                           @NotBlank @Size(max = 8) String currency,
                                           ErrandSourceRequest source) {

        /** 契约 {@code ErrandItemType} 词表：校园场景九类，与前端物品网格一一对应。 */
        public enum ItemType {
            CATERING, DOCUMENT, FRESH, CAKE, FLOWER, DIGITAL, CLOTHING, EXPRESS, OTHER
        }
    }

    /**
     * 契约 {@code ErrandOrderSourceRef}：本单服务的是哪一笔别的业务（V154，当前只有二手订单）。
     *
     * <p>只声明「类型 + 来源单号」：对手方由服务端从来源单事实读取，客户端自报的对手方
     * 等于把反作弊闸门交给被拦截的人。{@code null} = 直接发单（历史行为）。
     */
    public record ErrandSourceRequest(String kind, String id) {
    }

    /** 契约 {@code ErrandAcceptRequest}：定位同意 + 首点。 */
    public record AcceptRequest(
            @NotNull Integer consentVersion,
            @NotBlank @Size(max = 32) String consentTextVersion,
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude,
            @NotNull @Min(0) Integer accuracyMeters,
            @NotNull Instant capturedAt) {
    }

    /** 契约 {@code ErrandLocationReportRequest}。 */
    public record LocationReportRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude,
            @NotNull @Min(0) Integer accuracyMeters,
            @NotNull Instant capturedAt,
            @NotBlank @Size(max = 64) String providerEventId,
            Boolean networkUnavailable) {
    }

    /** 契约 {@code ErrandStageEvidenceRequest}：阶段证据（媒体 ID + 拍摄时刻）。 */
    public record StageEvidenceRequest(EvidencePayload evidence, @Size(max = 200) String note) {

        public record EvidencePayload(@NotEmpty @Size(max = 9) List<PublicId> mediaIds, Instant capturedAt) {
        }
    }

    /** 契约 {@code ErrandReceiptCodeRequest}：四位数字（校验在服务端，格式不泄露存在性）。 */
    public record ReceiptCodeRequest(@NotBlank @Size(max = 8) String code) {
    }

    /** 契约 {@code ErrandDisputeRequest}。 */
    public record DisputeRequest(@NotBlank @Size(max = 32) String category,
                                 @NotBlank @Size(max = 500) String description) {
    }

    /** 契约 {@code OrderCancelRequest}。 */
    public record OrderCancelRequest(@NotNull CancelReason reason, @Size(max = 500) String note) {

        /** 契约 {@code OrderCancelRequest.reason}。 */
        public enum CancelReason {
            PUBLISHER_CANCEL, NO_RIDER, WRONG_INFO, DUPLICATE, RIDER_UNAVAILABLE, OTHER
        }
    }

    /**
     * 契约 {@code OrderReleaseRequest}：骑手放弃接单的请求体。
     *
     * <p>没有必填分量——放弃不需要理由才能成立（误接本身已是充分理由）；{@code note} 只用于
     * 让审计行更可读。保留请求体而不是走"无请求体动作"，是为了与全部状态迁移动作同规格
     * （契约明确不允许无请求体的状态迁移）。
     */
    public record OrderReleaseRequest(@Size(max = 200) String note) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code ErrandOrderListResponse}。 */
    public record ErrandOrderPage(List<ErrandOrderView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code ErrandOrder}（V4）。{@code state} 直接是 11 值词表；{@code rider} 未接单时整个省略。
     * 物品事实（V74）：{@code itemType} 必发（新单）；{@code itemDescription}/{@code itemValueMinor}
     * 选填缺席即"没填"；{@code expectedWindowEnd} 即发单时冻结的"要求送达时间"。
     */
    public record ErrandOrderView(PublicId id, PartyView publisher, PartyView rider, String serviceType,
                                  ErrandOrderState state, String pickupLocation, String dropoffLocation,
                                  String itemType, String itemDescription, Long itemValueMinor,
                                  Long rewardAmountMinor, Long riderEarningAmountMinor,
                                  String riderEarningSettlementState, String currency,
                                  Instant autoCompleteDeadlineAt, String autoCompletionBlockReason,
                                  String riskLevel, String closeKind, String disputeStatus,
                                  Instant expectedWindowStart, Instant expectedWindowEnd, Long version,
                                  Instant createdAt, Instant acceptedAt, Instant pickedUpAt, Instant deliveredAt,
                                  Instant completedAt, Instant cancelledAt, Instant serverNow,
                                  ErrandOrderSourceView source,
                                  ErrandOrderEvidencePolicyView evidencePolicy,
                                  /**
                                   * 接单截止：付款时刻 + 接单窗口。到点无人接单 → 超时扫描自动过期并全额退款，
                                   * 所以发布者必须看得到（否则"我的单怎么突然退了"）。未付款为 {@code null}。
                                   */
                                  Instant acceptanceDeadlineAt,
                                  /**
                                   * 取货义务截止：接单时刻 + 取货窗口。逾期按 PICKUP_TIMEOUT 判骑手违约
                                   * （自动全额退款 + 违约回退链接），是骑手这一侧唯一会被扣的时钟。未接单为 {@code null}。
                                   */
                                  Instant pickupDeadlineAt,
                                  /**
                                   * 送达义务截止：取货时刻 + 送达窗口。逾期不进自动退款（货可能真在路上），
                                   * 而是进"送达超时救援队列"。未取货为 {@code null}。
                                   */
                                  Instant deliveryDeadlineAt,
                                  /**
                                   * 售后期截止：完成时刻 + 快照天数；{@code null} = 该单没有售后期
                                   * （快照天数为 0 或尚未完成），此时不对外承诺任何售后时限。
                                   */
                                  Instant postSaleDeadlineAt,
                                  /**
                                   * 付款截止：创建时刻 + 后台配置的支付超时窗口（V186，与二手 `paymentDeadlineAt` 同一枚键）。
                                   * 到点仍未付款 → 超时扫描自动关单（{@code EXPIRED_NO_PAYMENT}）。
                                   * 后台设成"不自动关单"时为 {@code null}，客户端据此不播倒计时；非 {@code UNPAID} 也为 {@code null}。
                                   */
                                  Instant paymentDeadlineAt) {
    }

    /** 契约 {@code ErrandOrderSource}：来源事实投影（V154），直接发单时整个省略。 */
    public record ErrandOrderSourceView(String kind, PublicId sourceOrderId) {
    }

    /** 订单创建时冻结、供骑手界面执行的取送证据策略。 */
    public record ErrandOrderEvidencePolicyView(ErrandEvidencePolicyView pickup,
                                               ErrandEvidencePolicyView delivery) {
    }

    public record ErrandEvidencePolicyView(String requirement, int minCount, int maxCount) {
    }

    /** 契约 {@code ErrandLocationReportResponse}。 */
    public record LocationReportView(String status, String anomalyReason, Instant lastPointCapturedAt,
                                     Instant serverNow) {
    }

    /** 契约 {@code ErrandLocationSummary}：发布者只读位置摘要，坐标已按展示精度取整。 */
    public record ErrandLocationSummaryView(String status, String anomalyReason, Double displayLatitude,
                                            Double displayLongitude, Instant lastReportAt, boolean consented,
                                            Instant serverNow) {
    }

    /** 契约 {@code AuthorSnapshotPublic} 的可用子集。 */
    public record PartyView(PublicId authorId, String handle, String verification) {

        public static PartyView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId accountId) {
            return authors.findAuthor(accountId)
                    .map(snapshot -> new PartyView(accountId, snapshot.handle(), snapshot.verification().name()))
                    .orElseGet(() -> new PartyView(accountId, null, null));
        }

        private static PartyView of(
                Map<PublicId, com.feige.v2.contracts.identity.AuthorSnapshot> parties, PublicId accountId) {
            var snapshot = parties.get(accountId);
            return snapshot == null ? new PartyView(accountId, null, null)
                    : new PartyView(accountId, snapshot.handle(), snapshot.verification().name());
        }
    }

    // ------------------------------------------------------------------ 映射

    ErrandOrderView viewOf(ErrandOrder order) {
        return viewOf(order, true);
    }

    /**
     * 订单视图，{@code includeDropoff} 决定是否下发**收件地址**。
     *
     * <p>接单广场传 {@code false}（ER-10）：接单前骑手只需要知道"去哪取、多远、什么东西"，
     * 收件地址是下单人与收件人的隐私，接单成功后才通过详情/接单响应下发——与美团跑腿
     * "接单前只给区域"同一口径。
     *
     * <p>此前广场下发全文，靠小程序 {@code squareAddress()} 截前 10 字符"遮蔽"：那是**客户端遮蔽**，
     * 抓包即全文；而且 10 个汉字对中文地址（"东区宿舍12栋305室"）几乎等于不遮。安全判断放在
     * 客户端，等于没有——客户端是攻击者可以完全控制的。
     */
    ErrandOrderView viewOf(ErrandOrder order, boolean includeDropoff) {
        return viewOf(order, includeDropoff, id -> PartyView.of(authors, id));
    }

    private ErrandOrderView viewOf(ErrandOrder order, boolean includeDropoff,
                                   Function<PublicId, PartyView> partyViewOf) {
        return new ErrandOrderView(order.orderId(), partyViewOf.apply(order.publisherId()),
                order.riderId() == null ? null : partyViewOf.apply(order.riderId()), null,
                order.orderState(), order.pickUpPoint(), includeDropoff ? order.deliverToPoint() : null,
                order.itemType(), order.itemDescription(), order.itemValueMinor(),
                order.fee().minor(),
                order.riderEarning() == null ? null : order.riderEarning().minor(),
                order.settlementState().name(), order.fee().currency(),
                order.autoCompleteDeadlineAt(), order.blockReason().name(), order.riskLevel().name(),
                order.closeKind() == null ? null : order.closeKind().name(), order.dispute().status().name(),
                order.serviceWindowStart(), order.serviceWindowEnd(), order.version(), order.createdAt(),
                order.acceptedAt(), order.pickedUpAt(), order.deliveredAt(), order.completedAt(),
                order.cancelledAt(), java.time.Instant.now(),
                order.source() == null ? null
                        : new ErrandOrderSourceView(order.source().kind(), order.source().sourceOrderId()),
                new ErrandOrderEvidencePolicyView(evidencePolicyOf(order.policy().pickupEvidence()),
                        evidencePolicyOf(order.policy().deliveryEvidence())),
                order.acceptanceDeadline(), order.pickupDeadline(), order.deliveryDeadline(),
                order.postSaleDeadline(), errands.paymentDeadline(order).orElse(null));
    }

    private static ErrandEvidencePolicyView evidencePolicyOf(
            com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy policy) {
        return new ErrandEvidencePolicyView(policy.requirement().name(), policy.minCount(), policy.maxCount());
    }

    // ------------------------------------------------------------------ 私有

    private void submitEvidence(ActiveTenant actor, PublicId orderId, ErrandEvidenceStage stage,
                                StageEvidenceRequest body, IdempotencyKey key, String traceId) {
        if (body.evidence() == null || body.evidence().mediaIds() == null || body.evidence().mediaIds().isEmpty()) {
            // 无媒体提交交给策略评估拒绝（REQUIRED 阶段 422）；OPTIONAL/DISABLED 阶段放行到迁移门槛
            return;
        }
        evidence.submit(new EvidenceSubmission(actor.tenantId(), orderId, stage, body.evidence().mediaIds(),
                body.evidence().capturedAt(), traceId), actor, key);
    }

    private static String evidenceReference(List<PublicId> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return "no-evidence";
        }
        return mediaIds.stream().map(PublicId::value)
                .collect(java.util.stream.Collectors.joining(","));
    }

    private static String cancelReason(OrderCancelRequest body) {
        String note = body.note();
        return note == null || note.isBlank() ? body.reason().name() : body.reason().name() + "：" + note.trim();
    }

    private static PartyRole partyRole(String raw) {
        String value = raw == null || raw.isBlank() ? PartyRole.PUBLISHER.name() : raw.trim().toUpperCase(Locale.ROOT);
        try {
            return PartyRole.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("role 只支持 PUBLISHER/RIDER，收到 " + raw);
        }
    }

    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return raw;
    }

    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("跑腿订单写操作必须携带 Idempotency-Key 头");
        }
        return key;
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
