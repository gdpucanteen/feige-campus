package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.application.SecondhandTradeTimingService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    private final SecondhandPolicyApplicationService policy;
    private final SecondhandSettingsApplicationService settings;
    /** 售后冻结天数（V173）：运营自己填，0..30；不写在代码里也不写在部署配置里。 */
    private final SecondhandPayoutHoldService payoutHolds;
    /** 议价时限（V182）：还价有效期与接受后下单窗口，运营自己填。 */
    private final SecondhandTradeTimingService tradeTimings;
    /** 交易节点时限（V183）：兜底放款等待与仲裁举证窗，运营自己填。 */
    private final SecondhandTradeNodeSettingsService tradeNodes;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;

    public V2AdminSecondhandSettingsController(SecondhandPolicyApplicationService policy,
                                               SecondhandSettingsApplicationService settings,
                                               SecondhandPayoutHoldService payoutHolds,
                                               SecondhandTradeTimingService tradeTimings,
                                               SecondhandTradeNodeSettingsService tradeNodes,
                                               AdminAuditService adminAudit, TimeProvider time) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.payoutHolds = Objects.requireNonNull(payoutHolds, "payoutHolds");
        this.tradeTimings = Objects.requireNonNull(tradeTimings, "tradeTimings");
        this.tradeNodes = Objects.requireNonNull(tradeNodes, "tradeNodes");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
    }

    @GetMapping("/settings")
    public SettingsView getSettings(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        return viewOf(operator.tenantId());
    }

    @PutMapping("/settings")
    public SettingsView updateSettings(@RequestBody @Valid SettingsUpdateRequest body,
                                       HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新全局设置必须携带 Idempotency-Key 头");
        }
        // 请求体即新配置全量；乐观锁冲突与审计由 settings.save / adminAudit 负责
        SecondhandGlobalSettings next = new SecondhandGlobalSettings(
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
                new SecondhandGlobalSettings.ImRetention(body.imRetention().retentionDays(),
                        body.imRetention().destroyEnabled()),
                new SecondhandGlobalSettings.Moderation(body.moderation().reviewEnabled()),
                new SecondhandGlobalSettings.ExpiryHandling(
                        SecondhandGlobalSettings.ExpiryHandling.Strategy.valueOf(
                                body.expiryHandling().overQuotaStrategy()),
                        body.expiryHandling().keepRecentN()),
                new SecondhandGlobalSettings.NotificationTemplates(
                        body.notificationTemplates() == null ? java.util.List.of()
                                : body.notificationTemplates().stream()
                                        .map(TemplatePayload::toDomain).toList()),
                new SecondhandGlobalSettings.FeePolicy(
                        body.feePolicy().buyerServiceFeeBps(),
                        body.feePolicy().sellerCommissionBps(),
                        body.feePolicy().memberServiceFeeDiscountBps(),
                        body.feePolicy().memberCommissionDiscountBps()));

        int expectedVersion = body.expectedVersion();
        var saved = settings.save(operator.tenantId(), next, operator.actorId(), expectedVersion, time.now());
        if (saved.isEmpty()) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("全局设置已被并发修改：期望版本 " + expectedVersion
                    + "，当前 " + settings.currentVersion(operator.tenantId()) + "，请刷新后重试");
        }
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                "secondhand_global_setting", null, body.reason(), null,
                "version=" + body.expectedVersion(), "version=" + saved.get().version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(operator.tenantId());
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
        return new PayoutHoldView(payoutHolds.settings(operator.tenantId()).holdDays(),
                payoutHolds.configured(operator.tenantId()));
    }

    /**
     * 改售后冻结天数（契约 {@code PUT /api/v2/admin/secondhand/payout-hold}）。
     *
     * <p>只影响之后确认收货的单；已经在冻结里的按入冻时算死的解冻时刻走完，
     * 不会因为这里改小而提前放款（详见设计文档 §12.2）。
     */
    @PutMapping("/payout-hold")
    PayoutHoldView updatePayoutHold(@RequestBody @Valid PayoutHoldUpdateRequest body,
                                    HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        // 契约 3：所有写操作必须带 Idempotency-Key（重放由前端复用同键，服务端只做形状校验）。
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新售后冻结天数必须携带 Idempotency-Key 头");
        }
        int before = payoutHolds.settings(operator.tenantId()).holdDays();
        var saved = payoutHolds.saveSettings(operator.tenantId(), body.holdDays(), operator.actorId(), time.now());
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                "secondhand_payout_hold_setting", null, body.reason(), null,
                "holdDays=" + before, "holdDays=" + saved.holdDays(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new PayoutHoldView(saved.holdDays(), true);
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
        var current = tradeTimings.settings(operator.tenantId());
        return new TradeTimingView(current.offerTtlHours(), current.acceptedTtlHours(),
                tradeTimings.configured(operator.tenantId()));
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
        var before = tradeTimings.settings(operator.tenantId());
        var saved = tradeTimings.saveSettings(operator.tenantId(), body.offerTtlHours(), body.acceptedTtlHours(),
                operator.actorId(), time.now());
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                "secondhand_trade_timing", null, body.reason(), null,
                "offerTtlHours=" + before.offerTtlHours() + ", acceptedTtlHours=" + before.acceptedTtlHours(),
                "offerTtlHours=" + saved.offerTtlHours() + ", acceptedTtlHours=" + saved.acceptedTtlHours(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new TradeTimingView(saved.offerTtlHours(), saved.acceptedTtlHours(), true);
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
        var current = tradeNodes.settings(operator.tenantId());
        return new TradeNodeView(current.autoReleaseGraceDays(), current.evidenceHours(),
                tradeNodes.configured(operator.tenantId()));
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
        var before = tradeNodes.settings(operator.tenantId());
        var saved = tradeNodes.saveSettings(operator.tenantId(), body.autoReleaseGraceDays(), body.evidenceHours(),
                operator.actorId(), time.now());
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                "secondhand_trade_node_setting", null, body.reason(), null,
                "autoReleaseGraceDays=" + before.autoReleaseGraceDays() + ", evidenceHours="
                        + before.evidenceHours(),
                "autoReleaseGraceDays=" + saved.autoReleaseGraceDays() + ", evidenceHours="
                        + saved.evidenceHours(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new TradeNodeView(saved.autoReleaseGraceDays(), saved.evidenceHours(), true);
    }

    // ------------------------------------------------------------------ 契约形状


    /** 契约 {@code SecondhandPayoutHoldSettings}。 */
    public record PayoutHoldView(@NotNull @Min(0) @Max(30) Integer holdDays, boolean configured) {
    }

    /** 契约 {@code SecondhandTradeTiming}。 */
    public record TradeTimingView(@NotNull @Min(1) @Max(72) Integer offerTtlHours,
                                  @NotNull @Min(1) @Max(24) Integer acceptedTtlHours,
                                  boolean configured) {
    }

    /** 契约 {@code SecondhandTradeNodeSettings}。 */
    public record TradeNodeView(@NotNull @Min(1) @Max(30) Integer autoReleaseGraceDays,
                                @NotNull @Min(1) @Max(168) Integer evidenceHours,
                                boolean configured) {
    }

    /** 契约 {@code SecondhandTradeNodeSettingsUpdateRequest}。 */
    public record TradeNodeUpdateRequest(@NotNull @Min(1) @Max(30) Integer autoReleaseGraceDays,
                                         @NotNull @Min(1) @Max(168) Integer evidenceHours,
                                         @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /** 契约 {@code SecondhandTradeTimingUpdateRequest}。 */
    public record TradeTimingUpdateRequest(@NotNull @Min(1) @Max(72) Integer offerTtlHours,
                                           @NotNull @Min(1) @Max(24) Integer acceptedTtlHours,
                                           @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /** 契约 {@code SecondhandPayoutHoldSettingsUpdateRequest}。 */
    public record PayoutHoldUpdateRequest(@NotNull @Min(0) @Max(30) Integer holdDays,
                                          @NotBlank @Size(min = 4, max = 200) String reason) {
    }

    /** 契约 {@code SecondhandGlobalSettings}。 */
    public record SettingsView(long version, Instant updatedAt, QuotaPayload quota, MembershipPayload membership,
                               GraduationSeasonPayload graduationSeason, ImRetentionPayload imRetention,
                               ModerationPayload moderation, ExpiryHandlingPayload expiryHandling,
                               @Size(max = 8) List<TemplatePayload> notificationTemplates,
                               @NotNull @Valid FeePolicyPayload feePolicy) {
    }

    /** 契约 {@code SecondhandGlobalSettingsUpdateRequest}。 */
    public record SettingsUpdateRequest(@NotNull Integer expectedVersion,
                                        @NotBlank @Size(min = 4, max = 200) String reason,
                                        @NotNull QuotaPayload quota, @NotNull MembershipPayload membership,
                                        @NotNull GraduationSeasonPayload graduationSeason,
                                        @NotNull ImRetentionPayload imRetention,
                                        @NotNull ModerationPayload moderation,
                                        @NotNull ExpiryHandlingPayload expiryHandling,
                                        @Size(max = 8) List<TemplatePayload> notificationTemplates,
                                        @NotNull @Valid FeePolicyPayload feePolicy) {
    }

    public record QuotaPayload(int freeListingQuota, boolean freeUnlimited, boolean membershipTriggerEnabled) {
    }

    public record MembershipPayload(@NotNull @Size(max = 4) List<PlanPayload> plans) {
    }

    public record PlanPayload(@NotBlank String planCode, boolean enabled, @NotNull Long priceAmountMinor,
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

    public record GraduationSeasonPayload(boolean enabled, Instant startsAt, Instant endsAt, int quota,
                                          boolean unlimited, @NotBlank @Size(max = 64) String title,
                                          @Size(max = 500) String announcement) {
    }

    public record ImRetentionPayload(int retentionDays, boolean destroyEnabled) {
    }

    public record ModerationPayload(boolean reviewEnabled) {
    }

    public record ExpiryHandlingPayload(String overQuotaStrategy, int keepRecentN) {
    }
public record FeePolicyPayload(@NotNull @Min(0) @Max(10_000) Integer buyerServiceFeeBps,
                                  @NotNull @Min(0) @Max(10_000) Integer sellerCommissionBps,
                                  @NotNull @Min(0) @Max(10_000) Integer memberServiceFeeDiscountBps,
                                  @NotNull @Min(0) @Max(10_000) Integer memberCommissionDiscountBps) {
    }

    public record TemplatePayload(@NotBlank @Size(min = 4, max = 40) String templateKey,
                                  @NotBlank @Size(max = 120) String title,
                                  @Size(max = 300) String body) {

        SecondhandGlobalSettings.TemplateOverride toDomain() {
            return new SecondhandGlobalSettings.TemplateOverride(templateKey(), title(), body());
        }
    }

    // ------------------------------------------------------------------ 内部

    private SettingsView viewOf(long tenantId) {
        // 未配置 = 文档默认口径（version=0，updatedAt 缺席）；仓储异常直接向上（fail-closed）
        SecondhandGlobalSettings global = policy.settings(tenantId);
        var saved = settings.find(tenantId).orElse(null);
        return new SettingsView(saved == null ? 0L : saved.version(),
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
                        global.imRetention().destroyEnabled()),
                new ModerationPayload(global.moderation().reviewEnabled()),
                new ExpiryHandlingPayload(global.expiryHandling().overQuotaStrategy().name(),
                        global.expiryHandling().keepRecentN()),
                global.notificationTemplates().overrides().stream()
                        .map(o -> new TemplatePayload(o.templateKey(), o.title(), o.body())).toList(),
                new FeePolicyPayload(global.feePolicy().buyerServiceFeeBps(),
                        global.feePolicy().sellerCommissionBps(),
                        global.feePolicy().memberServiceFeeDiscountBps(),
                        global.feePolicy().memberCommissionDiscountBps()));
    }
}
