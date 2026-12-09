package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule;
import com.feige.v2.commerce.application.SecondhandSellerCountPreviewService;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.application.SecondhandTradeTimingService;
import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy;
import com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy;
import com.feige.v2.commerce.domain.policy.SecondhandHomeDisplay;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases;
import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 二手闲置全局设置的交付面（契约 {@code GET/PUT /api/v2/admin/secondhand/settings}）。
 *
 * <p>学校/校区准入之外的额度、会员产品、毕业季活动、IM 保留口径全部在这里配置（执行文档阶段 5）。
 * 语义：
 * <ul>
 *   <li>GET：返回当前版本；租户从未配置时返回文档默认口径（version=0 标识"未初始化"，
 *       PUT 时 expectedVersion=0 完成首次初始化）——读取失败（IO/载荷损坏）直接失败，
 *       绝不回退未知默认值（fail-closed）；</li>
 *   <li>PUT：expectedVersion 乐观锁，并发更新 409；每次成功更新落一条操作审计
 *       （变更理由必填，before/after 摘要进 operation_audit）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public class V2AdminSecondhandSettingsController {

    private static final long MAX_PREVIEW_MINOR = 9_007_199_254_740_991L;

    private final SecondhandPolicyApplicationService policy;
    private final SecondhandSettingsApplicationService settings;
    private final SecondhandSellerCountPreviewService sellerCountPreview;
    /** 售后冻结天数（V173）：运营自己填，0..30；不写在代码里也不写在部署配置里。 */
    private final SecondhandPayoutHoldService payoutHolds;
    /** 议价时限（V182）：还价有效期与接受后下单窗口，运营自己填。 */
    private final SecondhandTradeTimingService tradeTimings;
    /** 交易节点时限（V183）：兜底放款等待与仲裁举证窗，运营自己填。 */
    private final SecondhandTradeNodeSettingsService tradeNodes;
    private final SecondhandLegacyNoticePolicyService legacyNoticePolicies;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final SecondhandCampaignSubsidyService campaignSubsidies;

    @Autowired
    public V2AdminSecondhandSettingsController(SecondhandPolicyApplicationService policy,
                                               SecondhandSettingsApplicationService settings,
                                               SecondhandSellerCountPreviewService sellerCountPreview,
                                               SecondhandPayoutHoldService payoutHolds,
                                               SecondhandTradeTimingService tradeTimings,
                                               SecondhandTradeNodeSettingsService tradeNodes,
                                               SecondhandLegacyNoticePolicyService legacyNoticePolicies,
                                               AdminAuditService adminAudit, TimeProvider time,
                                               UnitOfWork unitOfWork,
                                               SecondhandCampaignSubsidyService campaignSubsidies) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.sellerCountPreview = Objects.requireNonNull(sellerCountPreview, "sellerCountPreview");
        this.payoutHolds = Objects.requireNonNull(payoutHolds, "payoutHolds");
        this.tradeTimings = Objects.requireNonNull(tradeTimings, "tradeTimings");
        this.tradeNodes = Objects.requireNonNull(tradeNodes, "tradeNodes");
        this.legacyNoticePolicies = Objects.requireNonNull(legacyNoticePolicies, "legacyNoticePolicies");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.campaignSubsidies = campaignSubsidies;
    }

    public V2AdminSecondhandSettingsController(SecondhandPolicyApplicationService policy,
                                               SecondhandSettingsApplicationService settings,
                                               SecondhandSellerCountPreviewService sellerCountPreview,
                                               SecondhandPayoutHoldService payoutHolds,
                                               SecondhandTradeTimingService tradeTimings,
                                               SecondhandTradeNodeSettingsService tradeNodes,
                                               SecondhandLegacyNoticePolicyService legacyNoticePolicies,
                                               AdminAuditService adminAudit, TimeProvider time,
                                               UnitOfWork unitOfWork) {
        this(policy, settings, sellerCountPreview, payoutHolds, tradeTimings, tradeNodes,
                legacyNoticePolicies, adminAudit, time, unitOfWork, null);
    }

    @GetMapping("/settings")
    public SettingsView getSettings(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        return viewOf(operator.tenantId());
    }

    @GetMapping("/settings/seller-count-preview")
    public SellerCountPreviewView previewSellerCount(@RequestParam long expectedVersion,
                                                     @RequestParam boolean includeFullyRefunded,
                                                     @RequestParam boolean includePartiallyRefunded,
                                                     @RequestParam boolean includeFreeGifts,
                                                     HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        if (expectedVersion < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("expectedVersion 不得为负");
        }
        var proposed = new SecondhandGlobalSettings.SellerCountPolicy(
                includeFullyRefunded, includePartiallyRefunded, includeFreeGifts);
        var preview = sellerCountPreview.preview(operator.tenantId(), expectedVersion, proposed);
        return new SellerCountPreviewView(preview.version(), preview.counts().currentCount(),
                preview.counts().proposedCount(), preview.counts().affectedOrders());
    }

    public record SellerCountPreviewView(long version, long currentCount, long proposedCount,
                                         long affectedOrders) { }

    @PostMapping("/settings/channel-fee-preview")
    public ChannelFeePreviewView previewChannelFee(@RequestBody @Valid ChannelFeePreviewRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        if (!Money.CNY.equals(body.currency())) {
            throw ErrorCode.VALIDATION_FAILED.of("二手渠道费试算仅支持 CNY");
        }
        var policy = body.feePolicy().toDomain();
        // 试算可以选择未启用的草稿规则。
        var rule = policy.channelFeeRules().stream()
                .filter(candidate -> candidate.channel().equals(body.channel()))
                .findFirst()
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of("所选支付渠道没有配置试算规则"));
        var fees = SecondhandFeeCalculator.calculate(Money.ofCnyMinor(body.itemAmountMinor()), body.member(), policy)
                .withErrandFee(Money.ofCnyMinor(body.errandFeeMinor()));
        var quote = SecondhandChannelFeeCalculator.quote(
                fees.buyerTotal(), fees.sellerNet(), fees.platformRevenue(), rule.contract());
        if (quote.buyerCharge().minor() > MAX_PREVIEW_MINOR
                || quote.channelCost().minor() > MAX_PREVIEW_MINOR
                || quote.platformMargin().minor() > MAX_PREVIEW_MINOR) {
            throw ErrorCode.CONFLICT.of("试算结果超过网页可精确显示的分金额上限");
        }
        return new ChannelFeePreviewView(Money.CNY, fees.buyerServiceFee().minor(), fees.sellerCommission().minor(),
                quote.channelCost().minor(), quote.shares().buyer().minor(), quote.shares().seller().minor(),
                quote.shares().platform().minor(), quote.buyerCharge().minor(), quote.sellerReceives().minor(),
                quote.platformMargin().minor(), body.campaignSubsidy() == null ? null
                        : previewCampaignSubsidy(operator.tenantId(), body.campaignSubsidy(), fees, quote,
                                rule.contract().minimumPlatformMargin()));
    }

    private CampaignSubsidyPreviewView previewCampaignSubsidy(long tenantId, CampaignSubsidyPreviewRequest draft,
            SecondhandFeeBreakdown fees, SecondhandChannelFeeCalculator.Quote quote, Money marginFloor) {
        if (campaignSubsidies == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("专题补贴试算尚未配置");
        }
        var budget = campaignSubsidies.previewDraft(tenantId, draft.campaignKey(), draft.rule().toDomain(),
                fees.itemAmount(), fees.sellerNet());
        Money platformNet = quote.platformMargin().subtractOrNegative(budget.discount());
        return new CampaignSubsidyPreviewView(Money.CNY, safePreviewMinor(budget.discount()),
                safePreviewMinor(quote.buyerCharge().subtract(budget.discount())),
                safePreviewMinor(quote.sellerReceives()), safePreviewMinor(platformNet), safePreviewMinor(marginFloor),
                platformNet.isLessThan(marginFloor), safePreviewMinor(budget.confirmedRevenueAvailable()),
                safePreviewMinor(budget.confirmedRevenueShortfall()), safePreviewMinor(budget.remainingBudget()),
                safePreviewMinor(budget.orderBudgetShortfall()), safePreviewMinor(budget.committedBudgetShortfall()));
    }

    private static long safePreviewMinor(Money amount) {
        if (amount.minor() < -MAX_PREVIEW_MINOR || amount.minor() > MAX_PREVIEW_MINOR) {
            throw ErrorCode.CONFLICT.of("试算结果超过网页可精确显示的分金额上限");
        }
        return amount.minor();
    }

    public record ChannelFeePreviewRequest(@NotNull @Min(1) @Max(MAX_PREVIEW_MINOR) Long itemAmountMinor,
                                           @NotNull @Min(0) @Max(MAX_PREVIEW_MINOR) Long errandFeeMinor,
                                           @NotBlank String currency,
                                           @NotNull Boolean member,
                                           @NotBlank String channel,
                                           @NotNull @Valid FeePolicyPayload feePolicy,
                                           @Valid CampaignSubsidyPreviewRequest campaignSubsidy) { }

    public record CampaignSubsidyPreviewRequest(
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "[a-z][a-z0-9-]{0,31}") String campaignKey,
            @NotNull @Valid SecondhandCampaignPayload.SubsidyPayload rule) { }

    public record ChannelFeePreviewView(String currency, long buyerServiceFeeMinor, long sellerCommissionMinor,
                                        long channelCostMinor, long buyerShareMinor, long sellerShareMinor,
                                        long platformShareMinor, long buyerChargeMinor, long sellerReceivesMinor,
                                        long platformMarginMinor,
                                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                                        CampaignSubsidyPreviewView campaignSubsidy) { }

    public record CampaignSubsidyPreviewView(String currency, long discountMinor, long buyerChargeMinor, long sellerReceivesMinor,
            long platformNetMinor, long minimumPlatformMarginMinor, boolean belowMinimumMargin,
            long confirmedRevenueAvailableMinor, long confirmedRevenueShortfallMinor, long remainingBudgetMinor,
            long orderBudgetShortfallMinor, long committedBudgetShortfallMinor) { }

    @PutMapping("/settings")
    public SettingsView updateSettings(@RequestBody @Valid SettingsUpdateRequest body,
                                       HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新全局设置必须携带 Idempotency-Key 头");
        }
        var operational = body.operational();
        var validatedOperational = operational.toDomain(SecondhandGlobalSettings.OperationalSettings.defaults());
        var validatedTemplates = new SecondhandGlobalSettings.NotificationTemplates(
                body.notificationTemplates().stream().map(TemplatePayload::toDomain).toList());
        validatedTemplates.validate();
        var validatedCampaignSchedule = body.campaigns() == null ? SecondhandCampaignSchedule.empty()
                : new SecondhandCampaignSchedule(body.campaigns().stream()
                        .map(SecondhandCampaignPayload::toDomain).toList());
        var priorSettings = settings.find(operator.tenantId());
        var previousDisclosureSettings = body.categoryDisclosureTemplates() == null
                ? java.util.Optional.<SecondhandSettingsApplicationService.Saved>empty()
                : priorSettings;
        var categoryDisclosureTemplates = body.categoryDisclosureTemplates() == null
                ? SecondhandGlobalSettings.CategoryDisclosureTemplates.defaults()
                : body.categoryDisclosureTemplates().toDomain(previousDisclosureSettings
                        .map(SecondhandSettingsApplicationService.Saved::settings)
                        .map(SecondhandGlobalSettings::categoryDisclosureTemplates)
                        .orElse(SecondhandGlobalSettings.CategoryDisclosureTemplates.defaults()),
                        previousDisclosureSettings.map(saved -> (long) saved.version()).orElse(0L));
        int expectedVersion = body.expectedVersion();
        // 请求体即新配置全量；乐观锁冲突与审计由 settings.save / adminAudit 负责
        SecondhandGlobalSettings validated = new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(body.quota().freeListingQuota(), body.quota().freeUnlimited(),
                        body.quota().membershipTriggerEnabled()),
                new SecondhandGlobalSettings.Membership(body.membership().plans().stream()
                        .map(PlanPayload::toDomain).toList()),
                new SecondhandGlobalSettings.GraduationSeason(body.graduationSeason().enabled(),
                        body.graduationSeason().startsAt(), body.graduationSeason().endsAt(),
                        body.graduationSeason().quota(), body.graduationSeason().unlimited(),
                        body.graduationSeason().title(), body.graduationSeason().announcement()),
                // 原样下传：写死 (90, true) 会把请求里的其它取值静默覆盖成"保存成功"，
                // 而聚合的 validate() 本来就会把域外配置拒成 400——透传才让拒绝真正发生
                body.imRetention().toDomain(new SecondhandGlobalSettings.ImRetention(90, true)),
                body.moderation().toDomain(SecondhandPhotoReviewPolicy.DEFAULT,
                        SecondhandLowPriceReviewPolicy.DEFAULT),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.valueOf(
                                body.expiryHandling().overQuotaStrategy()),
                        body.expiryHandling().keepRecentN()),
                validatedTemplates, body.feePolicy().toDomain(), validatedOperational,
                categoryDisclosureTemplates,
                validatedCampaignSchedule,
                body.handoffPolicy() == null ? SecondhandGlobalSettings.HandoffPolicy.disabled()
                        : body.handoffPolicy().toDomain(SecondhandGlobalSettings.HandoffPolicy.disabled(), expectedVersion));

        return unitOfWork.inTransaction(() -> {
            SecondhandGlobalSettings next = validated;
            if (operational.sellerCountPolicy() == null || operational.freeGiftPolicy() == null
                    || operational.buyerReservationLimit() == null
                    || operational.buyerCancellationCooldownMinutes() == null
                    || operational.restockNoticeEnabled() == null
                    || operational.priceDropNoticeEnabled() == null
                    || operational.marketingQuietHours() == null
                    || operational.exclusiveOffersEnabled() == null
                    || operational.searchAliases() == null
                    || operational.homeDisplay() == null
                    || operational.saleReminder() == null
                    || operational.saleReminder().usesStoredOptions()
                    || body.imRetention().usesStoredConsultationSettings()
                    || body.moderation().photoReview() == null
                    || body.moderation().lowPriceReview() == null
                    || body.categoryDisclosureTemplates() == null
                    || body.campaigns() == null
                    || expectedVersion > 0) {
                var previous = settings.find(operator.tenantId()).orElse(null);
                if (previous != null) {
                    next = new SecondhandGlobalSettings(validated.quota(), validated.membership(),
                            validated.graduationSeason(), body.imRetention().toDomain(previous.settings().imRetention()),
                            body.moderation().toDomain(previous.settings().moderation().photoReview(),
                                    previous.settings().moderation().lowPriceReview()),
                            validated.expiryHandling(), validated.notificationTemplates(), validated.feePolicy(),
                            operational.toDomain(previous.settings().operational()),
                            body.categoryDisclosureTemplates() == null
                                    ? previous.settings().categoryDisclosureTemplates()
                                    : validated.categoryDisclosureTemplates(),
                            body.campaigns() == null ? previous.settings().campaignSchedule() : validated.campaignSchedule(),
                            body.handoffPolicy() == null ? previous.settings().handoffPolicy()
                                    : body.handoffPolicy().toDomain(previous.settings().handoffPolicy(), expectedVersion));
                }
            }
            var saved = settings.save(operator.tenantId(), next, operator.actorId(), expectedVersion,
                    time.now());
            if (saved.isEmpty()) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("全局设置已被并发修改：期望版本 " + expectedVersion
                        + "，当前 " + settings.currentVersion(operator.tenantId()) + "，请刷新后重试");
            }
            if (campaignSubsidies != null) {
                var prior = priorSettings.map(SecondhandSettingsApplicationService.Saved::settings).orElse(null);
                TreeSet<String> campaignKeys = new TreeSet<>();
                if (prior != null) {
                    prior.campaignSchedule().campaigns().stream()
                            .map(SecondhandCampaignSchedule.Campaign::key).forEach(campaignKeys::add);
                }
                next.campaignSchedule().campaigns().stream()
                        .map(SecondhandCampaignSchedule.Campaign::key).forEach(campaignKeys::add);
                for (String campaignKey : campaignKeys) {
                    var campaign = next.campaignSchedule().campaigns().stream()
                            .filter(row -> row.key().equals(campaignKey)).findFirst().orElse(null);
                    long targetMinor = campaign == null ? 0 : campaign.subsidy().totalBudgetMinor();
                    campaignSubsidies.configureForSettings(operator.tenantId(), campaignKey, saved.get().version(),
                            Money.ofCnyMinor(targetMinor), "secondhand.settings.subsidy:" + saved.get().version()
                                    + ":" + campaignKey);
                }
            }
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_global_setting", null, body.reason(), null,
                    "version=" + body.expectedVersion(), "version=" + saved.get().version(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return viewOf(saved.get(), operator.tenantId());
        });
    }

    // ------------------------------------------------------- 售后冻结天数（V173）

    /**
     * 读当前生效的售后冻结天数（契约 {@code GET /api/v2/admin/secondhand/payout-hold}）。
     *
     * <p>没配过返回默认 1 天并标 {@code configured=false}——运营能一眼看出这是系统默认还是自己设的。
     */
    @GetMapping("/payout-hold")
    PayoutHoldView payoutHold(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        var snapshot = payoutHolds.versioned(operator.tenantId());
        return new PayoutHoldView(snapshot.settings().holdDays(), snapshot.configured(), snapshot.version());
    }

    /**
     * 改售后冻结天数（契约 {@code PUT /api/v2/admin/secondhand/payout-hold}）。
     *
     * <p>只影响之后确认收货的单；已经在冻结里的按入冻时算死的解冻时刻走完，
     * 不会因为这里改小而提前放款（详见设计文档 §12.2）。
     */
    @PutMapping("/payout-hold")
    public PayoutHoldView updatePayoutHold(@RequestBody @Valid PayoutHoldUpdateRequest body,
                                    HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        // 契约 3：所有写操作必须带 Idempotency-Key（重放由前端复用同键，服务端只做形状校验）。
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新售后冻结天数必须携带 Idempotency-Key 头");
        }
        return unitOfWork.inTransaction(() -> {
            var before = payoutHolds.versioned(operator.tenantId());
            var saved = payoutHolds.saveSettings(operator.tenantId(), body.holdDays(), operator.actorId(), time.now(),
                    body.expectedVersion());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_payout_hold_setting", null, body.reason(), null,
                    "version=" + before.version() + ",holdDays=" + before.settings().holdDays(),
                    "version=" + (body.expectedVersion() + 1) + ",holdDays=" + saved.holdDays(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new PayoutHoldView(saved.holdDays(), true, body.expectedVersion() + 1);
        });
    }

    // ---------------------------------------------------- 议价时限（V182）

    /**
     * 读当前生效的议价时限（契约 {@code GET /api/v2/admin/secondhand/trade-timing}）。
     *
     * <p>没配过返回默认 24 小时 / 2 小时并标 {@code configured=false}——运营能一眼看出这是系统默认还是自己设的。
     */
    @GetMapping("/trade-timing")
    TradeTimingView tradeTiming(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        var current = tradeTimings.versioned(operator.tenantId());
        return new TradeTimingView(current.settings().offerTtlHours(), current.settings().acceptedTtlHours(),
                current.configured(), current.version());
    }

    /**
     * 改议价时限（契约 {@code PUT /api/v2/admin/secondhand/trade-timing}）。
     *
     * <p>只影响之后发出的报价；已发出/已接受的按入单时算死的 {@code expiresAt} 走完，不会因为这里改小而
     * 让倒计时凭空跳变（与售后冻结的"入单即定死"同一口径）。
     */
    @PutMapping("/trade-timing")
    TradeTimingView updateTradeTiming(@RequestBody @Valid TradeTimingUpdateRequest body,
                                      HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新议价时限必须携带 Idempotency-Key 头");
        }
        return unitOfWork.inTransaction(() -> {
            var before = tradeTimings.versioned(operator.tenantId());
            var saved = tradeTimings.saveSettings(operator.tenantId(), body.offerTtlHours(), body.acceptedTtlHours(),
                    operator.actorId(), time.now(), body.expectedVersion());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_trade_timing", null, body.reason(), null,
                    "version=" + before.version() + ",offerTtlHours=" + before.settings().offerTtlHours()
                            + ", acceptedTtlHours=" + before.settings().acceptedTtlHours(),
                    "version=" + (body.expectedVersion() + 1) + ",offerTtlHours=" + saved.offerTtlHours()
                            + ", acceptedTtlHours=" + saved.acceptedTtlHours(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new TradeTimingView(saved.offerTtlHours(), saved.acceptedTtlHours(), true,
                    body.expectedVersion() + 1);
        });
    }

    // ---------------------------------------------------- 交易节点时限（V183）

    /**
     * 读当前生效的交易节点时限（契约 {@code GET /api/v2/admin/secondhand/trade-nodes}）。
     *
     * <p>没配过返回默认 7 天 / 48 小时并标 {@code configured=false}——运营能一眼看出这是系统默认还是自己设的。
     */
    @GetMapping("/trade-nodes")
    TradeNodeView tradeNodes(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        var current = tradeNodes.versioned(operator.tenantId());
        return new TradeNodeView(current.settings().autoReleaseGraceDays(), current.settings().evidenceHours(),
                current.settings().giftClaimHours(), current.settings().checkoutQuoteMinutes(),
                current.configured(), current.version());
    }

    /**
     * 改交易节点时限（契约 {@code PUT /api/v2/admin/secondhand/trade-nodes}）。
     *
     * <p>只影响之后到期的判定：兜底放款等待在扫描/放款时按租户读当前值；举证时限只在立案那一刻
     * 算成 {@code evidenceDeadline} 落库，已开案件不回改（改小当天就让在办案件"举证过期"是不可接受的）。
     */
    @PutMapping("/trade-nodes")
    TradeNodeView updateTradeNodes(@RequestBody @Valid TradeNodeUpdateRequest body,
                                   HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新交易节点时限必须携带 Idempotency-Key 头");
        }
        return unitOfWork.inTransaction(() -> {
            var before = tradeNodes.versioned(operator.tenantId());
            int quoteMinutes = body.checkoutQuoteMinutes() != null
                    ? body.checkoutQuoteMinutes() : before.settings().checkoutQuoteMinutes();
            var saved = tradeNodes.saveSettings(operator.tenantId(), body.autoReleaseGraceDays(), body.evidenceHours(),
                    body.giftClaimHours(), quoteMinutes, operator.actorId(), time.now(), body.expectedVersion());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_trade_node_setting", null, body.reason(), null,
                    "version=" + before.version() + ",autoReleaseGraceDays=" + before.settings().autoReleaseGraceDays()
                            + ", evidenceHours=" + before.settings().evidenceHours()
                            + ", giftClaimHours=" + before.settings().giftClaimHours()
                            + ", checkoutQuoteMinutes=" + before.settings().checkoutQuoteMinutes(),
                    "version=" + (body.expectedVersion() + 1) + ",autoReleaseGraceDays=" + saved.autoReleaseGraceDays()
                            + ", evidenceHours=" + saved.evidenceHours()
                            + ", giftClaimHours=" + saved.giftClaimHours()
                            + ", checkoutQuoteMinutes=" + saved.checkoutQuoteMinutes(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new TradeNodeView(saved.autoReleaseGraceDays(), saved.evidenceHours(), saved.giftClaimHours(),
                    saved.checkoutQuoteMinutes(), true, body.expectedVersion() + 1);
        });
    }

    // ------------------------------------------- 历史匿名内容提醒策略（V229）

    @GetMapping("/legacy-anonymous-notice-policy")
    LegacyNoticePolicyView legacyNoticePolicy(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        var current = legacyNoticePolicies.versioned(operator.tenantId());
        var value = current.policy();
        return new LegacyNoticePolicyView(value.enabled(), value.reminderIntervalHours(), value.maxReminderCount(),
                value.responseWindowDays(),
                AdminStateVocabulary.requireEmitted("SecondhandLegacyNoticePolicy.overdueAction",
                        value.overdueAction().name()),
                current.configured(), current.revision());
    }

    @PutMapping("/legacy-anonymous-notice-policy")
    LegacyNoticePolicyView updateLegacyNoticePolicy(@RequestBody @Valid LegacyNoticePolicyUpdateRequest body,
                                                    HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新历史匿名提醒策略必须携带 Idempotency-Key 头");
        }
        var next = new SecondhandLegacyNoticePolicy(body.enabled(), body.reminderIntervalHours(),
                body.maxReminderCount(), body.responseWindowDays(), body.overdueAction());
        return unitOfWork.inTransaction(() -> {
            var before = legacyNoticePolicies.versioned(operator.tenantId());
            var saved = legacyNoticePolicies.save(operator.tenantId(), next, operator.actorId(), time.now(),
                    body.expectedVersion());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_legacy_notice_policy", null, body.reason(), null,
                    "revision=" + before.revision() + ",policy=" + before.policy(),
                    "revision=" + saved.revision() + ",policy=" + saved.policy(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new LegacyNoticePolicyView(next.enabled(), next.reminderIntervalHours(), next.maxReminderCount(),
                    next.responseWindowDays(),
                    AdminStateVocabulary.requireEmitted("SecondhandLegacyNoticePolicy.overdueAction",
                            next.overdueAction().name()),
                    true, saved.revision());
        });
    }

    // ------------------------------------------------------------------ 契约形状


    /** 契约 {@code SecondhandPayoutHoldSettings}。 */
    public record PayoutHoldView(@NotNull @Min(0) @Max(30) Integer holdDays, boolean configured, long revision) {
    }

    /** 契约 {@code SecondhandTradeTiming}。 */
    public record TradeTimingView(@NotNull @Min(1) @Max(72) Integer offerTtlHours,
                                  @NotNull @Min(1) @Max(24) Integer acceptedTtlHours,
                                  boolean configured, long revision) {
    }

    /** 契约 {@code SecondhandTradeNodeSettings}。 */
    public record TradeNodeView(@NotNull @Min(1) @Max(30) Integer autoReleaseGraceDays,
                                @NotNull @Min(1) @Max(168) Integer evidenceHours,
                                @NotNull @Min(1) @Max(168) Integer giftClaimHours,
                                @NotNull @Min(1) @Max(60) Integer checkoutQuoteMinutes,
                                boolean configured, long revision) {
    }

    /** 契约 {@code SecondhandTradeNodeSettingsUpdateRequest}。 */
    public record TradeNodeUpdateRequest(@NotNull @Min(1) @Max(30) Integer autoReleaseGraceDays,
                                         @NotNull @Min(1) @Max(168) Integer evidenceHours,
                                         @NotNull @Min(1) @Max(168) Integer giftClaimHours,
                                         @Min(1) @Max(60) Integer checkoutQuoteMinutes,
                                         @NotNull @Min(0) Long expectedVersion,
                                         @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    public record LegacyNoticePolicyView(@NotNull Boolean enabled,
                                         @NotNull @Min(1) @Max(720) Integer reminderIntervalHours,
                                         @NotNull @Min(1) @Max(10) Integer maxReminderCount,
                                         @NotNull @Min(1) @Max(365) Integer responseWindowDays,
                                         // 只从 requireEmitted 出口拿值：域外值直接 500，不让页面把枚举标签渲染成空白；
                                         // 用 String 承接，JSON 形态与枚举 name() 一致。
                                         @NotNull String overdueAction,
                                         boolean configured, long revision) { }

    public record LegacyNoticePolicyUpdateRequest(@NotNull Boolean enabled,
                                                  @NotNull @Min(1) @Max(720) Integer reminderIntervalHours,
                                                  @NotNull @Min(1) @Max(10) Integer maxReminderCount,
                                                  @NotNull @Min(1) @Max(365) Integer responseWindowDays,
                                                  @NotNull SecondhandLegacyNoticePolicy.OverdueAction overdueAction,
                                                  @NotNull @Min(0) Long expectedVersion,
                                                  @NotBlank @Size(min = 4, max = 200) String reason) { }

    /** 契约 {@code SecondhandTradeTimingUpdateRequest}。 */
    public record TradeTimingUpdateRequest(@NotNull @Min(1) @Max(72) Integer offerTtlHours,
                                           @NotNull @Min(1) @Max(24) Integer acceptedTtlHours,
                                           @NotNull @Min(0) Long expectedVersion,
                                           @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /** 契约 {@code SecondhandPayoutHoldSettingsUpdateRequest}。 */
    public record PayoutHoldUpdateRequest(@NotNull @Min(0) @Max(30) Integer holdDays,
                                          @NotNull @Min(0) Long expectedVersion,
                                          @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /** 契约 {@code SecondhandGlobalSettings}。 */
    public record SettingsView(long version, String currency, Instant updatedAt, QuotaPayload quota,
                               MembershipPayload membership,
                               GraduationSeasonPayload graduationSeason, ImRetentionPayload imRetention,
                               ModerationPayload moderation, ExpiryHandlingPayload expiryHandling,
                               @NotNull @Size(max = 8) List<@Valid TemplatePayload> notificationTemplates,
                               @NotNull @Valid FeePolicyPayload feePolicy,
                               @NotNull @Valid OperationalPayload operational,
                               @NotNull @Valid CategoryDisclosureTemplatesView categoryDisclosureTemplates,
                               @NotNull List<SecondhandCampaignPayload> campaigns,
                               @NotNull List<CampaignSubsidyBudgetView> campaignSubsidyBudgets,
                               @NotNull Long confirmedPlatformRevenueAvailableMinor,
                               @NotNull @Valid HandoffPolicyPayload handoffPolicy) {
    }

    /** 契约 {@code SecondhandGlobalSettingsUpdateRequest}。 */
    public record SettingsUpdateRequest(@NotNull @Min(0) Integer expectedVersion,
                                        @NotBlank @Size(min = 4, max = 200) String reason,
                                        @NotNull @Valid QuotaPayload quota,
                                        @NotNull @Valid MembershipPayload membership,
                                        @NotNull @Valid GraduationSeasonPayload graduationSeason,
                                        @NotNull @Valid ImRetentionPayload imRetention,
                                        @NotNull @Valid ModerationPayload moderation,
                                        @NotNull @Valid ExpiryHandlingPayload expiryHandling,
                                        @Size(max = 8) List<@Valid TemplatePayload> notificationTemplates,
                                        @NotNull @Valid FeePolicyPayload feePolicy,
                                        @NotNull @Valid OperationalPayload operational,
                                        @Valid CategoryDisclosureTemplatesPayload categoryDisclosureTemplates,
                                        @Size(max = 20) List<@NotNull @Valid SecondhandCampaignPayload> campaigns,
                                        @Valid HandoffPolicyPayload handoffPolicy) {
        public SettingsUpdateRequest(Integer expectedVersion, String reason, QuotaPayload quota,
                MembershipPayload membership, GraduationSeasonPayload graduationSeason, ImRetentionPayload imRetention,
                ModerationPayload moderation, ExpiryHandlingPayload expiryHandling,
                List<TemplatePayload> notificationTemplates, FeePolicyPayload feePolicy, OperationalPayload operational,
                CategoryDisclosureTemplatesPayload categoryDisclosureTemplates) {
            this(expectedVersion, reason, quota, membership, graduationSeason, imRetention, moderation, expiryHandling,
                    notificationTemplates, feePolicy, operational, categoryDisclosureTemplates, null, null);
        }
    }

    public record HandoffPolicyPayload(@NotNull Boolean enabled,
            @NotNull @Size(max = 50) List<@NotBlank @jakarta.validation.constraints.Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}")
                    String> categoryCodes) {
        SecondhandGlobalSettings.HandoffPolicy toDomain(SecondhandGlobalSettings.HandoffPolicy previous,
                int expectedSettingsVersion) {
            var next = new SecondhandGlobalSettings.HandoffPolicy(enabled, categoryCodes,
                    Math.max((long) expectedSettingsVersion + 1, previous.revision() + 1));
            return previous.enabled() == next.enabled() && previous.categoryCodes().equals(next.categoryCodes())
                    ? previous : next;
        }
    }

    public record CategoryDisclosureTemplatesView(
            @NotNull @Size(max = 50) List<@NotNull @Valid CategoryDisclosureTemplateView> categories) { }

    public record CategoryDisclosureTemplatesPayload(
            @NotNull @Size(max = 50) List<@NotNull @Valid CategoryDisclosureTemplatePayload> categories) {
        SecondhandGlobalSettings.CategoryDisclosureTemplates toDomain(
                SecondhandGlobalSettings.CategoryDisclosureTemplates previous, long expectedSettingsVersion) {
            List<SecondhandGlobalSettings.CategoryDisclosureTemplate> templates = categories.stream().map(value -> {
                var old = previous.forCategory(value.categoryCode());
                var candidate = new SecondhandGlobalSettings.CategoryDisclosureTemplate(value.categoryCode(),
                        value.enabled(), old == null ? 1 : old.version(),
                        value.fields().stream().map(DisclosureFieldPayload::toDomain).toList());
                if (old == null || !candidate.equals(old)) {
                    int nextVersion = Math.toIntExact(Math.max(expectedSettingsVersion + 1,
                            old == null ? 1L : (long) old.version() + 1));
                    return new SecondhandGlobalSettings.CategoryDisclosureTemplate(value.categoryCode(),
                            value.enabled(), nextVersion, candidate.fields());
                }
                return old;
            }).toList();
            return new SecondhandGlobalSettings.CategoryDisclosureTemplates(templates);
        }
    }

    public record CategoryDisclosureTemplatePayload(
            @NotBlank @Size(max = 32) @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]*$")
            String categoryCode,
            @NotNull Boolean enabled,
            @NotNull @Size(max = 20) List<@NotNull @Valid DisclosureFieldPayload> fields) { }

    public record CategoryDisclosureTemplateView(String categoryCode, boolean enabled, int version,
                                                List<DisclosureFieldView> fields) { }

    public record DisclosureFieldPayload(
            @NotBlank @Size(max = 32) @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]*$")
            String code,
            @NotBlank @Size(max = 32) String label,
            @NotNull SecondhandGlobalSettings.DisclosureFieldType type,
            @NotNull Boolean required,
            @Size(max = 160) String hint,
            @NotNull @Min(0) @Max(500) Integer maxLength,
            @NotNull @Size(max = 20) List<@NotNull @Valid DisclosureOptionPayload> options,
            @NotNull Boolean requiresPhoto) {
        SecondhandGlobalSettings.DisclosureField toDomain() {
            return new SecondhandGlobalSettings.DisclosureField(code, label, type, required, hint, maxLength,
                    options.stream().map(option -> new SecondhandGlobalSettings.DisclosureOption(
                            option.value(), option.label())).toList(), requiresPhoto);
        }
    }

    public record DisclosureFieldView(String code, String label, SecondhandGlobalSettings.DisclosureFieldType type,
                                      boolean required, String hint, int maxLength,
                                      List<DisclosureOptionView> options, boolean requiresPhoto) { }

    public record DisclosureOptionPayload(@NotBlank @Size(max = 32)
            @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]*$") String value,
            @NotBlank @Size(max = 32) String label) { }

    public record DisclosureOptionView(String value, String label) { }

    public record QuotaPayload(@NotNull @Min(0) @Max(999) Integer freeListingQuota,
                               @NotNull Boolean freeUnlimited,
                               @NotNull Boolean membershipTriggerEnabled) {
    }

    public record MembershipPayload(@NotNull @Size(max = 4) List<@Valid PlanPayload> plans) {
    }

    public record PlanPayload(@NotBlank String planCode, @NotNull Boolean enabled, @NotNull Long priceAmountMinor,
                              @NotBlank @Size(min = 3, max = 3) String currency,
                              @NotNull Integer bonusQuota, @NotNull Integer durationDays) {

        SecondhandGlobalSettings.Plan toDomain() {
            // 二手全链路只支持 CNY（商品聚合与费用明细都在构造期钉死币种）：契约把 currency 列进
            // required，收下再丢弃等于让管理员以为设成了别的币种——显式 400 才不伪装成功
            if (!com.feige.v2.kernel.money.Money.CNY.equals(currency())) {
                throw ErrorCode.VALIDATION_FAILED.of("会员计划当前只支持 CNY 定价，收到 " + currency());
            }
            return new SecondhandGlobalSettings.Plan(SecondhandGlobalSettings.PlanCode.parse(planCode()), enabled(),
                    priceAmountMinor(), bonusQuota(), durationDays());
        }
    }

    public record GraduationSeasonPayload(@NotNull Boolean enabled, Instant startsAt, Instant endsAt,
                                          @NotNull @Min(0) @Max(999) Integer quota,
                                          @NotNull Boolean unlimited, @NotBlank @Size(max = 64) String title,
                                          @Size(max = 500) String announcement) {
    }

    public record ImRetentionPayload(@NotNull @Min(1) @Max(365) Integer retentionDays,
                                     @NotNull Boolean destroyEnabled,
                                     @Min(0) @Max(SecondhandGlobalSettings.ImRetention.MAX_CONSULTATION_FOLLOW_UP_SECONDS)
                                     Integer consultationFollowUpCooldownSeconds,
                                     @Min(0) @Max(SecondhandGlobalSettings.ImRetention.MAX_CONSULTATION_FIRST_CONTACT_DAILY)
                                     Integer consultationFirstContactDailyLimit) {
        public ImRetentionPayload(Integer retentionDays, Boolean destroyEnabled) {
            this(retentionDays, destroyEnabled, null, null);
        }

        boolean usesStoredConsultationSettings() {
            return consultationFollowUpCooldownSeconds == null || consultationFirstContactDailyLimit == null;
        }

        SecondhandGlobalSettings.ImRetention toDomain(SecondhandGlobalSettings.ImRetention stored) {
            return new SecondhandGlobalSettings.ImRetention(retentionDays, destroyEnabled,
                    consultationFollowUpCooldownSeconds == null ? stored.consultationFollowUpCooldownSeconds()
                            : consultationFollowUpCooldownSeconds,
                    consultationFirstContactDailyLimit == null ? stored.consultationFirstContactDailyLimit()
                            : consultationFirstContactDailyLimit);
        }
    }

    public record ModerationPayload(@NotNull Boolean reviewEnabled, @Valid PhotoReviewPayload photoReview,
                                    @Valid LowPriceReviewPayload lowPriceReview) {
        public ModerationPayload(Boolean reviewEnabled, PhotoReviewPayload photoReview) {
            this(reviewEnabled, photoReview, null);
        }

        SecondhandGlobalSettings.Moderation toDomain(SecondhandPhotoReviewPolicy stored,
                SecondhandLowPriceReviewPolicy storedLowPriceReview) {
            return new SecondhandGlobalSettings.Moderation(reviewEnabled,
                    photoReview == null ? stored : photoReview.toDomain(stored),
                    lowPriceReview == null ? storedLowPriceReview : lowPriceReview.toDomain());
        }
    }

    public record LowPriceReviewPayload(@NotNull @Valid LowPriceReviewRulePayload defaults,
            @NotNull @Size(max = SecondhandLowPriceReviewPolicy.MAX_CATEGORY_OVERRIDES)
            List<@NotNull @Valid LowPriceReviewCategoryPayload> categoryOverrides) {
        public LowPriceReviewPayload {
            if (categoryOverrides != null) {
                categoryOverrides = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(categoryOverrides));
            }
        }

        SecondhandLowPriceReviewPolicy toDomain() {
            return new SecondhandLowPriceReviewPolicy(defaults.toDomain(), categoryOverrides.stream()
                    .map(row -> new SecondhandLowPriceReviewPolicy.CategoryOverride(row.categoryCode(),
                            row.rule().toDomain())).toList());
        }

        static LowPriceReviewPayload of(SecondhandLowPriceReviewPolicy policy) {
            return new LowPriceReviewPayload(LowPriceReviewRulePayload.of(policy.defaults()),
                    policy.categoryOverrides().stream().map(row -> new LowPriceReviewCategoryPayload(
                            row.categoryCode(), LowPriceReviewRulePayload.of(row.rule()))).toList());
        }
    }

    public record LowPriceReviewCategoryPayload(
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]{0,31}$") String categoryCode,
            @NotNull @Valid LowPriceReviewRulePayload rule) { }

    public record LowPriceReviewRulePayload(@NotNull Boolean lowPriceEnabled,
            @NotNull @Min(1) @Max(SecondhandLowPriceReviewPolicy.MAX_THRESHOLD_MINOR) Long thresholdMinor,
            @NotNull @Size(max = 10) List<@NotBlank @Size(min = 1, max = 20) String> fullSetPhrases,
            @NotNull String currency) {
        SecondhandLowPriceReviewPolicy.Rule toDomain() {
            return new SecondhandLowPriceReviewPolicy.Rule(lowPriceEnabled, thresholdMinor, fullSetPhrases, currency);
        }

        static LowPriceReviewRulePayload of(SecondhandLowPriceReviewPolicy.Rule rule) {
            return new LowPriceReviewRulePayload(rule.lowPriceEnabled(), rule.thresholdMinor(),
                    rule.fullSetPhrases(), rule.currency());
        }
    }

    public record PhotoReviewPayload(@NotNull @Valid PhotoReviewRulePayload defaults,
            @NotNull @Size(max = SecondhandPhotoReviewPolicy.MAX_CATEGORY_OVERRIDES)
            List<@NotNull @Valid PhotoReviewCategoryPayload> categoryOverrides) {
        public PhotoReviewPayload {
            if (categoryOverrides != null) {
                categoryOverrides = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(categoryOverrides));
            }
        }

        SecondhandPhotoReviewPolicy toDomain(SecondhandPhotoReviewPolicy stored) {
            return new SecondhandPhotoReviewPolicy(defaults.toDomain(stored.defaults()), categoryOverrides.stream()
                    .map(row -> new SecondhandPhotoReviewPolicy.CategoryOverride(row.categoryCode(),
                            row.rule().toDomain(stored.overrideFor(row.categoryCode()))))
                    .toList());
        }

        static PhotoReviewPayload of(SecondhandPhotoReviewPolicy policy) {
            return new PhotoReviewPayload(PhotoReviewRulePayload.of(policy.defaults()),
                    policy.categoryOverrides().stream().map(row -> new PhotoReviewCategoryPayload(row.categoryCode(),
                            PhotoReviewRulePayload.of(row.rule()))).toList());
        }
    }

    public record PhotoReviewCategoryPayload(
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]{0,31}$") String categoryCode,
            @NotNull @Valid PhotoReviewRulePayload rule) { }

    public record PhotoReviewRulePayload(@NotNull Boolean enabled,
            @NotNull @Min(1) @Max(SecondhandPhotoReviewPolicy.MAX_WINDOW_HOURS) Integer windowHours,
            @NotNull @Min(1) @Max(SecondhandPhotoReviewPolicy.MAX_SAMPLE_LIMIT) Integer sampleLimit,
            @Min(1) @Max(SecondhandPhotoReviewPolicy.MAX_SAMPLE_LIMIT) Integer minimumMatches,
            @Size(max = 10) List<@NotBlank @Size(max = 20) String> bundleExclusionPhrases) {
        public PhotoReviewRulePayload {
            if (bundleExclusionPhrases != null) {
                bundleExclusionPhrases = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(bundleExclusionPhrases));
            }
        }

        SecondhandPhotoReviewPolicy.Rule toDomain(SecondhandPhotoReviewPolicy.Rule stored) {
            return new SecondhandPhotoReviewPolicy.Rule(enabled, windowHours, sampleLimit,
                    minimumMatches != null ? minimumMatches : stored == null ? 1 : Math.min(stored.minimumMatches(), sampleLimit),
                    bundleExclusionPhrases != null ? bundleExclusionPhrases
                            : stored == null ? List.of() : stored.bundleExclusionPhrases());
        }

        static PhotoReviewRulePayload of(SecondhandPhotoReviewPolicy.Rule rule) {
            return new PhotoReviewRulePayload(rule.enabled(), rule.windowHours(), rule.sampleLimit(),
                    rule.minimumMatches(), rule.bundleExclusionPhrases());
        }
    }

    public record ExpiryHandlingPayload(@NotBlank String overQuotaStrategy,
                                        @NotNull @Min(0) @Max(99) Integer keepRecentN) {
    }
    public record FeePolicyPayload(@NotNull @Min(0) @Max(10_000) Integer buyerServiceFeeBps,
                                  @NotNull @Min(0) @Max(10_000) Integer sellerCommissionBps,
                                  @NotNull @Min(0) @Max(10_000) Integer memberServiceFeeDiscountBps,
                                  @NotNull @Min(0) @Max(10_000) Integer memberCommissionDiscountBps,
                                  @NotNull @Size(max = 8) List<@NotNull @Valid ChannelFeeRulePayload> channelFeeRules) {
        SecondhandGlobalSettings.FeePolicy toDomain() {
            return new SecondhandGlobalSettings.FeePolicy(buyerServiceFeeBps, sellerCommissionBps,
                    memberServiceFeeDiscountBps, memberCommissionDiscountBps,
                    channelFeeRules.stream().map(ChannelFeeRulePayload::toDomain).toList());
        }
    }

    public record ChannelFeeRulePayload(@NotBlank String channel, @NotNull Boolean enabled,
                                        @NotNull @Min(0) @Max(10_000) Integer rateBps,
                                        @NotNull @Min(0) Long fixedCostMinor,
                                        @NotBlank String feeBasis,
                                        @NotNull @Min(0) @Max(10_000) Integer buyerShareBps,
                                        @NotNull @Min(0) @Max(10_000) Integer sellerShareBps,
                                        @NotNull @Min(0) @Max(10_000) Integer platformShareBps,
                                        @NotNull @Min(0) Long minimumPlatformMarginMinor) {
        SecondhandGlobalSettings.ChannelFeeRule toDomain() {
            return new SecondhandGlobalSettings.ChannelFeeRule(channel(), enabled(), rateBps(), fixedCostMinor(),
                    SecondhandChannelFeeCalculator.FeeBasis.valueOf(feeBasis()),
                    buyerShareBps(), sellerShareBps(), platformShareBps(), minimumPlatformMarginMinor());
        }

        static ChannelFeeRulePayload of(SecondhandGlobalSettings.ChannelFeeRule value) {
            return new ChannelFeeRulePayload(value.channel(), value.enabled(), value.rateBps(),
                    value.fixedCostMinor(), value.feeBasis().name(), value.buyerShareBps(),
                    value.sellerShareBps(), value.platformShareBps(), value.minimumPlatformMarginMinor());
        }
    }

    public record OperationalPayload(@NotNull @Valid CreditRewardsPayload creditRewards,
                                     @NotNull @Valid WantControlsPayload wantControls,
                                     @NotNull @Valid ReviewSlaPayload reviewSla,
                                     @NotNull @Valid PublishBoundsPayload publishBounds,
                                     @Valid SellerCountPolicyPayload sellerCountPolicy,
                                     @Valid SaleReminderPayload saleReminder,
                                     @Valid FreeGiftPolicyPayload freeGiftPolicy,
                                     @Min(0) @Max(1000) Integer buyerReservationLimit,
                                     @Min(0) @Max(1440) Integer buyerCancellationCooldownMinutes,
                                     Boolean restockNoticeEnabled, Boolean exclusiveOffersEnabled,
                                     @Valid SearchAliasesPayload searchAliases, @Valid HomeDisplayPayload homeDisplay,
                                     Boolean priceDropNoticeEnabled,
                                     @Min(1) @Max(SecondhandGlobalSettings.OperationalSettings.MAX_SUPPORT_RESPONSE_HOURS)
                                     Integer supportResponseHours,
                                     @Min(1) @Max(SecondhandGlobalSettings.OperationalSettings.MAX_SUPPORT_RESOLUTION_HOURS)
                                     Integer supportResolutionHours,
                                     @Valid MarketingQuietHoursPayload marketingQuietHours) {
        public OperationalPayload(CreditRewardsPayload creditRewards, WantControlsPayload wantControls,
                                  ReviewSlaPayload reviewSla, PublishBoundsPayload publishBounds) {
            this(creditRewards, wantControls, reviewSla, publishBounds, null, null, null, null, null, null, null, null,
                    null, null, null, null, null);
        }
        SecondhandGlobalSettings.OperationalSettings toDomain(SecondhandGlobalSettings.OperationalSettings previous) {
            return new SecondhandGlobalSettings.OperationalSettings(
                    SecondhandGlobalSettings.CreditRewards.defaults(),
                    new SecondhandGlobalSettings.WantControls(wantControls.enabled(), wantControls.unlimited(),
                            wantControls.dailyLimit(), wantControls.cooldownSeconds()),
                    new SecondhandGlobalSettings.ReviewSla(reviewSla.reviewSlaHours()),
                    new SecondhandGlobalSettings.PublishBounds(publishBounds.priceMinAmountMinor(),
                            publishBounds.priceMaxAmountMinor(), publishBounds.maxMedia(),
                            publishBounds.maxWeightGrams(), publishBounds.maxCommentCodePoints(),
                            publishBounds.maxRatingChars(), publishBounds.maxOfferMessageChars()),
                    sellerCountPolicy == null ? previous.sellerCountPolicy() : sellerCountPolicy.toDomain(),
                    saleReminder == null ? previous.saleReminder() : saleReminder.toDomain(previous.saleReminder()),
                    freeGiftPolicy == null ? previous.freeGiftPolicy() : freeGiftPolicy.toDomain(),
                    buyerReservationLimit == null ? previous.buyerReservationLimit() : buyerReservationLimit,
                    buyerCancellationCooldownMinutes == null ? previous.buyerCancellationCooldownMinutes()
                            : buyerCancellationCooldownMinutes,
                    restockNoticeEnabled == null ? previous.restockNoticeEnabled() : restockNoticeEnabled,
                    exclusiveOffersEnabled == null ? previous.exclusiveOffersEnabled() : exclusiveOffersEnabled,
                    searchAliases == null ? previous.searchAliases() : searchAliases.toDomain(),
                    homeDisplay == null ? previous.homeDisplay() : homeDisplay.toDomain(),
                    priceDropNoticeEnabled == null ? previous.priceDropNoticeEnabled() : priceDropNoticeEnabled,
                    supportResponseHours == null ? previous.supportResponseHours() : supportResponseHours,
                    supportResolutionHours == null ? previous.supportResolutionHours() : supportResolutionHours,
                    marketingQuietHours == null ? previous.marketingQuietHours() : marketingQuietHours.toDomain());
        }
        static OperationalPayload of(SecondhandGlobalSettings.OperationalSettings value) {
            return new OperationalPayload(
                    new CreditRewardsPayload(value.creditRewards().completedDelta(), value.creditRewards().arbitrationLossDelta(),
                            value.creditRewards().ruleVersion()),
                    new WantControlsPayload(value.wantControls().enabled(), value.wantControls().unlimited(),
                            value.wantControls().dailyLimit(), value.wantControls().cooldownSeconds()),
                    new ReviewSlaPayload(value.reviewSla().reviewSlaHours()),
                    new PublishBoundsPayload(value.publishBounds().priceMinAmountMinor(), value.publishBounds().priceMaxAmountMinor(),
                            value.publishBounds().maxMedia(), value.publishBounds().maxWeightGrams(),
                            value.publishBounds().maxCommentCodePoints(), value.publishBounds().maxRatingChars(),
                            value.publishBounds().maxOfferMessageChars()),
                    SellerCountPolicyPayload.of(value.sellerCountPolicy()),
                    SaleReminderPayload.of(value.saleReminder()),
                    new FreeGiftPolicyPayload(value.freeGiftPolicy().enabled(), value.freeGiftPolicy().disabledCategories()),
                    value.buyerReservationLimit(), value.buyerCancellationCooldownMinutes(), value.restockNoticeEnabled(),
                    value.exclusiveOffersEnabled(), SearchAliasesPayload.of(value.searchAliases()),
                    HomeDisplayPayload.of(value.homeDisplay()), value.priceDropNoticeEnabled(),
                    value.supportResponseHours(), value.supportResolutionHours(),
                    MarketingQuietHoursPayload.of(value.marketingQuietHours()));
        }
    }

    public record MarketingQuietHoursPayload(@NotNull Boolean enabled, @NotBlank String startsAt,
                                             @NotBlank String endsAt) {
        com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours toDomain() {
            return new com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours(enabled, startsAt, endsAt);
        }

        static MarketingQuietHoursPayload of(com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours value) {
            return new MarketingQuietHoursPayload(value.enabled(), value.startsAt(), value.endsAt());
        }
    }

    public record HomeDisplayPayload(@NotNull @Min(0) @Max(SecondhandHomeDisplay.MAX_FEATURED) Integer featuredCount,
                                     @NotNull @Min(1) @Max(SecondhandHomeDisplay.MAX_WINDOW) Integer sellerWindow,
                                     @NotNull @Min(0) @Max(SecondhandHomeDisplay.MAX_WINDOW) Integer sellerCap,
                                     @NotNull Boolean fillFeatured) {
        SecondhandHomeDisplay toDomain() {
            return new SecondhandHomeDisplay(featuredCount, sellerWindow, sellerCap, fillFeatured);
        }

        static HomeDisplayPayload of(SecondhandHomeDisplay value) {
            return new HomeDisplayPayload(value.featuredCount(), value.sellerWindow(), value.sellerCap(), value.fillFeatured());
        }
    }

    public record SearchAliasesPayload(@NotNull Boolean enabled,
                                       @NotNull @Size(max = SecondhandSearchAliases.MAX_RULES)
                                       List<@NotNull @Valid SearchAliasPayload> rules) {
        SecondhandSearchAliases toDomain() {
            return new SecondhandSearchAliases(enabled, rules.stream().map(SearchAliasPayload::toDomain).toList());
        }

        static SearchAliasesPayload of(SecondhandSearchAliases policy) {
            return new SearchAliasesPayload(policy.enabled(), policy.rules().stream()
                    .map(rule -> new SearchAliasPayload(rule.alias(), rule.kind(), rule.value(), rule.expiresAt())).toList());
        }
    }

    public record SearchAliasPayload(@NotBlank @Size(max = SecondhandSearchAliases.MAX_TERM_LENGTH) String alias,
                                      @NotNull SecondhandSearchAliases.Kind kind,
                                      @NotBlank @Size(max = SecondhandSearchAliases.MAX_TERM_LENGTH) String value,
                                      Instant expiresAt) {
        SecondhandSearchAliases.Rule toDomain() {
            return new SecondhandSearchAliases.Rule(alias, kind, value, expiresAt);
        }
    }

    public record FreeGiftPolicyPayload(@NotNull Boolean enabled, @NotNull @Size(max = 50)
                                         List<@NotBlank @Size(max = 32) String> disabledCategories) {
        SecondhandGlobalSettings.FreeGiftPolicy toDomain() {
            return new SecondhandGlobalSettings.FreeGiftPolicy(enabled, disabledCategories);
        }
    }

    public record SaleReminderPayload(@NotNull Boolean enabled,
                                      @NotNull @Min(1) @Max(90) Integer firstAfterDays,
                                      @NotNull @Min(1) @Max(30) Integer repeatEveryDays,
                                      @NotNull @Min(1) @Max(10) Integer maxReminders,
                                      @Min(1) @Max(30) Integer graceDays,
                                      SecondhandGlobalSettings.SaleExpiryAction expiryAction,
                                      @Size(max = 50) List<@NotNull @Valid CategorySaleReminderPayload> categories) {
        boolean usesStoredOptions() {
            return graceDays == null || expiryAction == null || categories == null;
        }

        SecondhandGlobalSettings.SaleReminder toDomain(SecondhandGlobalSettings.SaleReminder previous) {
            return new SecondhandGlobalSettings.SaleReminder(enabled, firstAfterDays, repeatEveryDays, maxReminders,
                    graceDays == null ? previous.graceDays() : graceDays,
                    expiryAction == null ? previous.expiryAction() : expiryAction,
                    categories == null ? previous.categories() : categories.stream().map(CategorySaleReminderPayload::toDomain).toList());
        }

        static SaleReminderPayload of(SecondhandGlobalSettings.SaleReminder value) {
            return new SaleReminderPayload(value.enabled(), value.firstAfterDays(), value.repeatEveryDays(),
                    value.maxReminders(), value.graceDays(), value.expiryAction(),
                    value.categories().stream().map(CategorySaleReminderPayload::of).toList());
        }
    }

    public record CategorySaleReminderPayload(@NotBlank @Size(max = 32) String category,
                                              @NotNull @Valid SaleReminderRulePayload rule) {
        SecondhandGlobalSettings.CategorySaleReminder toDomain() {
            return new SecondhandGlobalSettings.CategorySaleReminder(category, rule.toDomain());
        }

        static CategorySaleReminderPayload of(SecondhandGlobalSettings.CategorySaleReminder value) {
            return new CategorySaleReminderPayload(value.category(), SaleReminderRulePayload.of(value.rule()));
        }
    }

    public record SaleReminderRulePayload(@NotNull Boolean enabled, @NotNull @Min(1) @Max(90) Integer firstAfterDays,
                                          @NotNull @Min(1) @Max(30) Integer repeatEveryDays,
                                          @NotNull @Min(1) @Max(10) Integer maxReminders,
                                          @NotNull @Min(1) @Max(30) Integer graceDays,
                                          @NotNull SecondhandGlobalSettings.SaleExpiryAction expiryAction) {
        SecondhandGlobalSettings.SaleReminderRule toDomain() {
            return new SecondhandGlobalSettings.SaleReminderRule(enabled, firstAfterDays, repeatEveryDays,
                    maxReminders, graceDays, expiryAction);
        }

        static SaleReminderRulePayload of(SecondhandGlobalSettings.SaleReminderRule value) {
            return new SaleReminderRulePayload(value.enabled(), value.firstAfterDays(), value.repeatEveryDays(),
                    value.maxReminders(), value.graceDays(), value.expiryAction());
        }
    }

    public record SellerCountPolicyPayload(@NotNull Boolean includeFullyRefunded,
                                           @NotNull Boolean includePartiallyRefunded,
                                           @NotNull Boolean includeFreeGifts) {
        SecondhandGlobalSettings.SellerCountPolicy toDomain() {
            return new SecondhandGlobalSettings.SellerCountPolicy(
                    includeFullyRefunded, includePartiallyRefunded, includeFreeGifts);
        }

        static SellerCountPolicyPayload of(SecondhandGlobalSettings.SellerCountPolicy value) {
            return new SellerCountPolicyPayload(value.includeFullyRefunded(), value.includePartiallyRefunded(),
                    value.includeFreeGifts());
        }
    }

    public record CreditRewardsPayload(@NotNull @Min(0) @Max(1000) Integer completedDelta,
                                       @NotNull @Min(-1000) @Max(0) Integer arbitrationLossDelta,
                                       @NotNull @Min(1) @Max(9999) Integer ruleVersion) { }
    public record WantControlsPayload(@NotNull Boolean enabled, @NotNull Boolean unlimited,
                                      @Min(1) @Max(1000) Integer dailyLimit,
                                      @NotNull @Min(0) @Max(86400) Integer cooldownSeconds) { }
    public record ReviewSlaPayload(@Min(1) @Max(720) Integer reviewSlaHours) { }
    public record PublishBoundsPayload(@NotNull @Min(0) Long priceMinAmountMinor, @Min(0) Long priceMaxAmountMinor,
                                       @NotNull @Min(1) @Max(9) Integer maxMedia,
                                       @NotNull @Min(1) @Max(1000000) Integer maxWeightGrams,
                                       @NotNull @Min(1) @Max(500) Integer maxCommentCodePoints,
                                       @NotNull @Min(1) @Max(500) Integer maxRatingChars,
                                       @NotNull @Min(1) @Max(200) Integer maxOfferMessageChars) { }

    public record TemplatePayload(@NotBlank @Size(min = 4, max = 40) String templateKey,
                                  @NotBlank @Size(max = 120) String title,
                                  @Size(max = 300) String body) {

        SecondhandGlobalSettings.TemplateOverride toDomain() {
            return new SecondhandGlobalSettings.TemplateOverride(templateKey(), title(), body());
        }
    }

    // ------------------------------------------------------------------ 内部

    private SettingsView viewOf(long tenantId) {
        return viewOf(settings.find(tenantId).orElse(null), tenantId);
    }

    private SettingsView viewOf(SecondhandSettingsApplicationService.Saved saved, long tenantId) {
        // 未配置 = 文档默认口径（version=0，updatedAt 缺席）；仓储异常直接向上（fail-closed）。
        // 已配置时版本、时间、内容同取一次仓储快照，禁止 policy 与 settings 双读拼接。
        SecondhandGlobalSettings global = saved == null
                ? SecondhandGlobalSettings.defaults() : saved.settings();
        return new SettingsView(saved == null ? 0L : saved.version(),
                Money.CNY,
                saved == null ? null : saved.updatedAt(),
                new QuotaPayload(global.quota().freeListingQuota(), global.quota().freeUnlimited(),
                        global.quota().membershipTriggerEnabled()),
                new MembershipPayload(global.membership().plans().stream()
                        .map(plan -> new PlanPayload(plan.planCode().name(), plan.enabled(), plan.priceAmountMinor(),
                                com.feige.v2.kernel.money.Money.CNY, plan.bonusQuota(), plan.durationDays())).toList()),
                new GraduationSeasonPayload(global.graduationSeason().enabled(),
                        global.graduationSeason().startsAt(), global.graduationSeason().endsAt(),
                        global.graduationSeason().quota(), global.graduationSeason().unlimited(),
                        global.graduationSeason().title(), global.graduationSeason().announcement()),
                // 回显必须是"读回来的生效配置"，不能写死 90/true——
                // 写死会让保存成功后的页面继续显示平台默认值，与 worker 实际使用的配置脱节（V-63）
                new ImRetentionPayload(global.imRetention().retentionDays(),
                        global.imRetention().destroyEnabled(), global.imRetention().consultationFollowUpCooldownSeconds(),
                        global.imRetention().consultationFirstContactDailyLimit()),
                new ModerationPayload(global.moderation().reviewEnabled(),
                        PhotoReviewPayload.of(global.moderation().photoReview()),
                        LowPriceReviewPayload.of(global.moderation().lowPriceReview())),
                new ExpiryHandlingPayload(global.expiryHandling().overQuotaStrategy().name(),
                        global.expiryHandling().keepRecentN()),
                global.notificationTemplates().overrides().stream()
                        .map(o -> new TemplatePayload(o.templateKey(), o.title(), o.body())).toList(),
                new FeePolicyPayload(global.feePolicy().buyerServiceFeeBps(),
                        global.feePolicy().sellerCommissionBps(),
                        global.feePolicy().memberServiceFeeDiscountBps(),
                        global.feePolicy().memberCommissionDiscountBps(),
                        global.feePolicy().channelFeeRules().stream()
                                .map(ChannelFeeRulePayload::of).toList()),
                OperationalPayload.of(global.operational()),
                new CategoryDisclosureTemplatesView(global.categoryDisclosureTemplates().categories().stream()
                        .map(template -> new CategoryDisclosureTemplateView(template.categoryCode(),
                                template.enabled(), template.version(), template.fields().stream()
                                        .map(field -> new DisclosureFieldView(field.code(), field.label(), field.type(),
                                                field.required(), field.hint(), field.maxLength(),
                                                field.options().stream().map(option -> new DisclosureOptionView(
                                                        option.value(), option.label())).toList(),
                                                field.requiresPhoto())).toList()))
                        .toList()),
                global.campaignSchedule().campaigns().stream().map(SecondhandCampaignPayload::of).toList(),
                campaignSubsidies == null ? List.of() : global.campaignSchedule().campaigns().stream()
                    .map(campaign -> {
                            var budget = campaignSubsidies.budgetSummary(tenantId, campaign.key());
                            return new CampaignSubsidyBudgetView(campaign.key(), Money.CNY,
                                    budget.allocated().minor(),
                                    budget.available().minor(), budget.reserved().minor(), budget.redeemed().minor(),
                                    budget.disbursed().minor(), budget.pendingRestoration().minor());
                        }).toList(),
                campaignSubsidies == null ? 0L : campaignSubsidies
                        .confirmedPlatformRevenueAvailable(tenantId).minor(),
                new HandoffPolicyPayload(global.handoffPolicy().enabled(), global.handoffPolicy().categoryCodes()));
    }

    public record CampaignSubsidyBudgetView(String campaignKey, String currency, long allocatedMinor,
            long availableMinor,
            long reservedMinor, long redeemedMinor, long disbursedMinor, long pendingRestorationMinor) { }

}
