package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandMembershipApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.money.V2PaymentController;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手闲置的资格与会员交付面（契约 {@code GET /secondhand/publish-policy}、
 * {@code GET /secondhand/membership}、{@code POST /secondhand/membership/orders}）。
 *
 * <p>本类只做三件事：取服务端身份、调用策略/会员应用服务、把领域决策翻成契约形状。
 * 额度、认证、会员权益的解释权全部在服务端（执行文档 §0：前端不得自行推导），
 * 前端拿到的 {@code SecondhandPublishPolicy} 就是渲染弹窗所需的全部事实。
 *
 * <p>购买会员的编排与订单支付意图同一模式：先在交易域建立 PENDING 权益（幂等键防重复建单），
 * 再建 {@code payment_order}（{@code bizType=VIP}、{@code bizId=权益 ID}、入账 = 平台 VIP 负债户）。
 * 渠道未装配时 503 且<b>不落任何写</b>；回执激活由 {@code PAYMENT_SUCCEEDED} 事件链完成，
 * 重复回调不会重复开通。
 */
@RestController
@RequestMapping("/api/v2/secondhand")
public class V2SecondhandPolicyController {

    private final SecondhandPolicyApplicationService policy;
    private final SecondhandMembershipApplicationService membership;
    private final WalletApplicationService wallets;
    private final LedgerApplicationService ledger;
    private final PaymentApplicationService payments;
    private final com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport;
    private final com.feige.v2.commerce.application.SecondhandListingApplicationService listings;
    private final com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms;
    private final com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering;

    public V2SecondhandPolicyController(SecondhandPolicyApplicationService policy,
                                        SecondhandMembershipApplicationService membership,
                                        WalletApplicationService wallets,
                                        LedgerApplicationService ledger,
                                        PaymentApplicationService payments,
                                        com.feige.v2.web.rest.money.ChannelPaymentSupport channelSupport,
                                        com.feige.v2.commerce.application.SecondhandListingApplicationService listings,
                                        com.feige.v2.commerce.port.SecondhandSellerTermsPort sellerTerms,
                                        com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.channelSupport = Objects.requireNonNull(channelSupport, "channelSupport");
        this.listings = listings;
        this.sellerTerms = sellerTerms;
        this.agreementRendering = agreementRendering;
    }

    // ------------------------------------------------------------------ 发布资格

    @GetMapping("/publish-policy")
    public PublishPolicyView publishPolicy(HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response) {
        ActiveTenant actor = V2Requests.tenant(request);
        response.setHeader("Cache-Control", "private, no-store");
        PublishDecision.Result decision = policy.publishPolicy(actor);
        // 2026-11-15 外显补齐：两枚开关（总开关/审核）随同一响应下发，前端据此前置禁用表单
        // 与预提示审核，而不是提交后才吃 409/事后 toast。查询失败按 fail-closed 兜底在服务内裁决。
        SecondhandPolicyApplicationService.PublishSwitches switches = policy.publishSwitches(actor.tenantId());
        var current = listings == null ? null : listings.currentSellerTerms();
        var terms = current == null ? null : new SellerTermsPolicyView(current.revision(), current.terms().stream()
                .map(term -> SellerPublicationView.SellerTerm.of(term, sellerTerms.content(term), null, agreementRendering))
                .toList());
        return PublishPolicyView.of(decision, switches.publishEnabled(), switches.reviewRequired(), terms);
    }

    /** 契约 {@code SecondhandPublishPolicy}。 */
    public record PublishPolicyView(String certification, QuotaView quota, MembershipView membership,
                                    boolean canPublish, String reasonCode,
                                    boolean publishEnabled, boolean reviewRequired, SellerTermsPolicyView sellerTerms) {

        static PublishPolicyView of(PublishDecision.Result decision, boolean publishEnabled,
                                    boolean reviewRequired, SellerTermsPolicyView sellerTerms) {
            Entitlement active = decision.membership();
            return new PublishPolicyView(decision.certification().name(),
                    new QuotaView(decision.onlineCount(), decision.freeQuota(), decision.memberBonusQuota(),
                            decision.effectiveQuota(), decision.unlimited(), decision.graduationSeasonActive(),
                            decision.graduationTitle(), decision.graduationAnnouncement()),
                    active == null ? null
                            : new MembershipView(active.plan().planCode().name(), active.expiresAt()),
                    decision.canPublish(),
                    "OK".equals(decision.reasonCode()) ? null : decision.reasonCode(),
                    publishEnabled, reviewRequired, sellerTerms);
        }
    }

    public record SellerTermsPolicyView(long policyRevision, java.util.List<SellerPublicationView.SellerTerm> terms) { }

    /** 契约 {@code SecondhandPublishPolicy.quota}。 */
    public record QuotaView(long onlineCount, int freeQuota, int memberBonusQuota, int effectiveQuota,
                            boolean unlimited, boolean graduationSeasonActive,
                            String graduationTitle, String graduationAnnouncement) {
    }

    /** 契约 {@code SecondhandPublishPolicy.membership}。 */
    public record MembershipView(String planCode, Instant expiresAt) {
    }

    // ------------------------------------------------------------------ 会员

    @GetMapping("/membership")
    public MembershipPageView membership(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<PlanView> plans = membership.plans(actor).stream().map(PlanView::of).toList();
        Entitlement active = membership.activeEntitlement(actor).orElse(null);
        SecondhandMembershipApplicationService.MemberFeeBenefits benefits = membership.feeBenefits(actor);
        return new MembershipPageView(plans, active == null ? null : EntitlementView.of(active),
                new BenefitsView(benefits.memberServiceFeeDiscountBps(), benefits.memberCommissionDiscountBps()));
    }

    /** 契约 {@code SecondhandMembershipView}。 */
    public record MembershipPageView(List<PlanView> plans, EntitlementView entitlement, BenefitsView benefits) {
    }

    /** 会员费率减免权益（只读）；0 = 该项未配置，生效会员同普通用户价。 */
    public record BenefitsView(int memberServiceFeeDiscountBps, int memberCommissionDiscountBps) {
    }

    /** 契约 {@code SecondhandMembershipPlan}。 */
    public record PlanView(String planCode, boolean enabled, Long priceAmountMinor, String currency, int bonusQuota,
                           int durationDays) {

        static PlanView of(SecondhandGlobalSettings.Plan plan) {
            return new PlanView(plan.planCode().name(), plan.enabled(), plan.priceAmountMinor(), "CNY",
                    plan.bonusQuota(), plan.durationDays());
        }
    }

    /** 契约 {@code SecondhandMembershipView.entitlement}。 */
    public record EntitlementView(String planCode, Instant startsAt, Instant expiresAt, String status) {

        static EntitlementView of(Entitlement entitlement) {
            return new EntitlementView(entitlement.plan().planCode().name(), entitlement.startsAt(),
                    entitlement.expiresAt(), entitlement.state().name());
        }
    }

    /**
     * 购买会员（契约 {@code POST /api/v2/secondhand/membership/orders}，201）。
     *
     * <p>守卫顺序：401 → 400（缺幂等键）→ 403（未认证）→ 400（未知/未启用周期）→
     * 201 PENDING 权益 + 支付意图。渠道未装配（{@code merchantIdOf} 抛错）时整条失败，
     * 权益保持 PENDING 但不会拿到支付单——同一幂等键重试会复用同一条权益，不产生第二单。
     */
    @PostMapping("/membership/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public V2PaymentController.PaymentView purchaseMembership(@RequestBody @Valid PurchaseRequest body,
                                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        SecondhandGlobalSettings.PlanCode planCode = SecondhandGlobalSettings.PlanCode.parse(body.planCode());
        Entitlement pending = membership.openPurchase(actor, planCode, key);
        if (pending.paymentOrderId() != null) {
            // 同一幂等键的重放：直接返回首次那笔支付意图的真实状态
            return V2PaymentController.viewOf(payments.findForTenant(actor.tenantId(), pending.paymentOrderId()));
        }
        // 收单渠道按租户解析（学校收款账号可挂天阙收单），付款人 openid 缺绑定即拒绝建单。
        com.feige.v2.money.domain.payment.PaymentChannel channel =
                channelSupport.channelOf(actor.tenantId(), com.feige.v2.money.domain.payment.PaymentChannel.WECHAT);
        String merchantId = payments.merchantIdOf(actor.tenantId(), channel);
        String payerOpenid = channelSupport.payerOpenidOf(actor.tenantId(), actor.actorId());
        Money amount = Money.ofMinor(pending.priceMinor(), pending.currency());
        LedgerAccount wallet = wallets.findWalletAccount(actor.tenantId(), actor.actorId(), amount.currency())
                .orElseGet(() -> wallets.openWalletAccount(actor.tenantId(), actor.actorId(), amount.currency()));
        LedgerAccount vipLiability = platformAccountOf(actor.tenantId(), amount.currency());
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(actor.tenantId(), actor.actorId(),
                        wallet.accountId(), vipLiability.accountId(), merchantId, channel, amount,
                        com.feige.v2.contracts.money.PaymentBizType.VIP.name(), pending.entitlementId(), key,
                        TraceIdFilter.of(request), payerOpenid, actor));
        membership.attachPayment(actor, pending.entitlementId(), created.paymentOrderId());
        return V2PaymentController.viewOf(payments.findForTenant(actor.tenantId(), created.paymentOrderId()));
    }

    /** 契约 {@code SecondhandMembershipPurchaseRequest}。 */
    public record PurchaseRequest(@NotNull String planCode) {
    }

    // ------------------------------------------------------------------ 到期预览

    @GetMapping("/membership/expiry-preview")
    public ExpiryPreviewView expiryPreview(HttpServletRequest request) {
        var preview = policy.expiryPreview(V2Requests.tenant(request));
        return new ExpiryPreviewView(preview.strategy(), preview.membershipExpiresAt(),
                preview.freeQuotaAfterExpiry(), preview.onlineCount(),
                preview.affected().stream().map(affected -> new AffectedView(affected.id().value(),
                        affected.title(), affected.state().name(), affected.createdAt())).toList());
    }

    /** 契约 {@code SecondhandExpiryPreview}。 */
    public record ExpiryPreviewView(String strategy, Instant membershipExpiresAt, int freeQuotaAfterExpiry,
                                    long onlineCount, List<AffectedView> affected) {
    }

    /** 契约 {@code SecondhandExpiryPreview.affected[]}。 */
    public record AffectedView(String id, String title, String state, Instant createdAt) {
    }

    // ------------------------------------------------------------------ 私有

    /** 平台 VIP 负债户按"缺才开"解析：会员费先挂负债，核销口径由资金域账本规则负责。 */
    private LedgerAccount platformAccountOf(long tenantId, String currency) {
        return ledger.findPlatformAccount(tenantId, LedgerAccountType.VIP_LIABILITY, AccountNature.LIABILITY,
                        currency)
                .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), tenantId,
                        LedgerAccountType.VIP_LIABILITY, AccountNature.LIABILITY, currency)));
    }

    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("购买会员必须携带 Idempotency-Key 头");
        }
        return key;
    }
}
