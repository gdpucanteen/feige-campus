package com.feige.v2.web.rest.trade;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.feige.v2.commerce.application.SecondhandMembershipApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.rest.commerce.V2SecondhandPolicyController;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.web.rest.money.V2PaymentController;

/**
 * 二手资格/会员/信用分交付面（V2SecondhandPolicyController）：每条路由 happy path +
 * 缺幂等键 400 + 渠道未装配 503 fail-closed。领域判定全部在应用服务（Mockito 替身），
 * 本类只验契约形状与守卫顺序。
 */
@DisplayName("二手资格与会员的 REST 交付面")
class V2SecondhandPolicyControllerTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");

    private final SecondhandPolicyApplicationService policy =
            Mockito.mock(SecondhandPolicyApplicationService.class);
    private final SecondhandMembershipApplicationService membership =
            Mockito.mock(SecondhandMembershipApplicationService.class);
    private final WalletApplicationService wallets = Mockito.mock(WalletApplicationService.class);
    private final LedgerApplicationService ledger = Mockito.mock(LedgerApplicationService.class);
    private final PaymentApplicationService payments = Mockito.mock(PaymentApplicationService.class);

    private org.springframework.test.web.servlet.MockMvc mvc;


    @BeforeEach
    void setUp() {
        Mockito.reset(policy, membership, wallets, ledger, payments);
        mvc = V2TradeEndpointHarness.mvc(new V2SecondhandPolicyController(policy, membership,
                wallets, ledger, payments,
                com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L), null, null, null));
    }

    private ActiveTenant actor() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private PublishDecision.Result okDecision() {
        return new PublishDecision.Result(VerificationStatus.VERIFIED, 1L, 4, 0, 4, false, false,
                "\\u6BD5\\u4E1A\\u5B63\\u6E05\\u4ED3", "\\u6BD5\\u4E1A\\u5B63\\u6D3B\\u52A8\\u8FDB\\u884C\\u4E2D", null, true, "OK");
    }

    @Test
    @DisplayName("GET publish-policy：已认证+额度内 => canPublish=true 契约形状（含两枚开关外显）")
    void publishPolicyOk() throws Exception {
        when(policy.publishPolicy(any())).thenReturn(okDecision());
        // 2026-11-15 外显补齐：publishEnabled/reviewRequired 随同一响应下发
        when(policy.publishSwitches(anyLong()))
                .thenReturn(new SecondhandPolicyApplicationService.PublishSwitches(true, false));

        mvc.perform(get("/api/v2/secondhand/publish-policy")
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.certification").value("VERIFIED"))
                .andExpect(jsonPath("$.quota.onlineCount").value(1))
                .andExpect(jsonPath("$.quota.freeQuota").value(4))
                .andExpect(jsonPath("$.quota.graduationTitle").value("\\u6BD5\\u4E1A\\u5B63\\u6E05\\u4ED3"))
                .andExpect(jsonPath("$.quota.graduationAnnouncement").value("\\u6BD5\\u4E1A\\u5B63\\u6D3B\\u52A8\\u8FDB\\u884C\\u4E2D"))
                .andExpect(jsonPath("$.canPublish").value(true))
                .andExpect(jsonPath("$.publishEnabled").value(true))
                .andExpect(jsonPath("$.reviewRequired").value(false));
    }

    @Test
    @DisplayName("GET publish-policy：未认证 => canPublish=false + reasonCode，不抛 5xx")
    void publishPolicyNotCertified() throws Exception {
        when(policy.publishPolicy(any())).thenReturn(new PublishDecision.Result(
                VerificationStatus.UNVERIFIED, 0L, 4, 0, 4, false, false,
                "\\u6BD5\\u4E1A\\u5B63\\u6E05\\u4ED3", "\\u6BD5\\u4E1A\\u5B63\\u6D3B\\u52A8\\u8FDB\\u884C\\u4E2D", null, false, "NOT_CERTIFIED"));
        when(policy.publishSwitches(anyLong()))
                .thenReturn(new SecondhandPolicyApplicationService.PublishSwitches(true, true));

        mvc.perform(get("/api/v2/secondhand/publish-policy")
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canPublish").value(false))
                .andExpect(jsonPath("$.reasonCode").value("NOT_CERTIFIED"))
                .andExpect(jsonPath("$.reviewRequired").value(true));
    }

    @Test
    @DisplayName("GET membership：配置驱动套餐 + 当前权益")
    void membershipView() throws Exception {
        Instant start = T0.minusSeconds(3600);
        when(membership.plans(any())).thenReturn(List.of(
                new SecondhandGlobalSettings.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, true, 800, 10, 30)));
        when(membership.activeEntitlement(any())).thenReturn(java.util.Optional.of(
                new Entitlement(PublicId.random(), TENANT, PublicId.random(),
                        new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                        Entitlement.State.ACTIVE, 800, "CNY", 10, start, start.plusSeconds(30L * 24 * 3600),
                        PublicId.random(), start, start, 2L)));
        when(membership.feeBenefits(any())).thenReturn(
                new SecondhandMembershipApplicationService.MemberFeeBenefits(2_000, 2_000));

        mvc.perform(get("/api/v2/secondhand/membership")
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plans[0].planCode").value("MONTHLY"))
                .andExpect(jsonPath("$.entitlement.status").value("ACTIVE"))
                .andExpect(jsonPath("$.benefits.memberServiceFeeDiscountBps").value(2000))
                .andExpect(jsonPath("$.benefits.memberCommissionDiscountBps").value(2000));
    }

    @Test
    @DisplayName("二手信用分接口已下线，不再对外提供独立信用分")
    void creditScoreEndpointIsRemoved() throws Exception {
        mvc.perform(get("/api/v2/secondhand/credit-score")
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET expiry-preview：到期时刻与受影响清单契约形状")
    void expiryPreviewShape() throws Exception {
        when(policy.expiryPreview(any())).thenReturn(new SecondhandPolicyApplicationService.ExpiryPreview(
                "KEEP_ALL", T0.plusSeconds(3600), 4, 2, List.of()));

        mvc.perform(get("/api/v2/secondhand/membership/expiry-preview")
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("KEEP_ALL"))
                .andExpect(jsonPath("$.freeQuotaAfterExpiry").value(4))
                .andExpect(jsonPath("$.affected").isEmpty());
    }

    @Test
    @DisplayName("POST membership/orders：缺 Idempotency-Key 400，且不触碰支付编排")
    void purchaseRequiresKey() throws Exception {
        mvc.perform(post("/api/v2/secondhand/membership/orders")
                        .header("Authorization", "Bearer seller-token")
                        .contentType("application/json")
                        .content("{\"planCode\":\"MONTHLY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        Mockito.verifyNoInteractions(payments);
    }

    @Test
    @DisplayName("POST membership/orders：201 支付意图（bizType=VIP），未入账不伪装生效")
    void purchaseCreatesPaymentIntent() throws Exception {
        PublicId entitlementId = PublicId.random();
        Instant start = T0.minusSeconds(60);
        // userId 必须与令牌主体一致：控制器按 actor.actorId() 解析钱包户
        ActiveTenant actor = V2TradeEndpointHarness.seller(TENANT);
        Entitlement pending = new Entitlement(entitlementId, TENANT, actor.actorId(),
                new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                Entitlement.State.PENDING, 800, "CNY", 10, null, null, null, null, start, 1L);
        when(membership.openPurchase(any(), any(), any())).thenReturn(pending);
        when(payments.merchantIdOf(TENANT, com.feige.v2.money.domain.payment.PaymentChannel.WECHAT))
                .thenReturn("mock-merchant");
        when(wallets.findWalletAccount(TENANT, pending.userId(), "CNY")).thenReturn(java.util.Optional.empty());
        when(wallets.openWalletAccount(TENANT, pending.userId(), "CNY"))
                .thenReturn(LedgerAccount.openPlatformAccount(PublicId.random(), TENANT,
                        com.feige.v2.money.domain.ledger.LedgerAccountType.USER_WALLET,
                        com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));
        when(ledger.findPlatformAccount(TENANT, com.feige.v2.money.domain.ledger.LedgerAccountType.VIP_LIABILITY,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"))
                .thenReturn(java.util.Optional.empty());
        when(ledger.openAccount(any())).thenReturn(LedgerAccount.openPlatformAccount(PublicId.random(), TENANT,
                com.feige.v2.money.domain.ledger.LedgerAccountType.VIP_LIABILITY,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        PublicId paymentOrderId = PublicId.random();
        when(payments.createPayment(any())).thenReturn(
                new PaymentApplicationService.CreatePaymentResult(paymentOrderId, PaymentState.AUTHORIZED, false, null));
        PaymentOrder intent = PaymentOrder.restore(paymentOrderId, TENANT, pending.userId(),
                PublicId.random(), PublicId.random(), "mock-merchant",
                com.feige.v2.money.domain.payment.PaymentChannel.WECHAT,
                com.feige.v2.kernel.money.Money.ofCnyMinor(800L), PaymentState.AUTHORIZED,
                com.feige.v2.kernel.money.Money.ZERO_CNY, null, null, "trace-it",
                T0, T0.plusSeconds(900), null, T0, 1L, java.util.Map.of(),
                com.feige.v2.contracts.money.PaymentBizType.VIP.name(), entitlementId, null);
        when(payments.findForTenant(TENANT, paymentOrderId)).thenReturn(intent);

        mvc.perform(post("/api/v2/secondhand/membership/orders")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "member-buy-e2e-0001")
                        .contentType("application/json")
                        .content("{\"planCode\":\"MONTHLY\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bizType").value("VIP"))
                .andExpect(jsonPath("$.status").value("PAYING"));
        Mockito.verify(membership).attachPayment(any(), any(), any());
    }

    @Test
    @DisplayName("POST membership/orders：渠道未装配 503 fail-closed，不伪装成功")
    void purchaseFailClosedWhenChannelMissing() throws Exception {
        Instant start = T0.minusSeconds(60);
        when(membership.openPurchase(any(), any(), any())).thenReturn(new Entitlement(
                PublicId.random(), TENANT, PublicId.random(),
                new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                Entitlement.State.PENDING, 800, "CNY", 10, null, null, null, null, start, 1L));
        when(payments.merchantIdOf(TENANT, com.feige.v2.money.domain.payment.PaymentChannel.WECHAT))
                .thenThrow(ErrorCode.CAPABILITY_NOT_CONFIGURED.of("未配置"));

        mvc.perform(post("/api/v2/secondhand/membership/orders")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "member-buy-fc-0001")
                        .contentType("application/json")
                        .content("{\"planCode\":\"MONTHLY\"}"))
                .andExpect(status().isServiceUnavailable());
    }
}
