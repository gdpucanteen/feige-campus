package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandMembershipApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.CommerceFakes.MembershipEntitlements;
import com.feige.v2.commerce.fakes.CommerceFakes.SecondhandSettings;
import com.feige.v2.commerce.fakes.CommerceFakes.Verifications;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 会员购买与激活（V41）：开单幂等、回执激活恰好一次、金额复核、续费叠加。
 */
class SecondhandMembershipApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();

    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandMembershipApplicationService service = new SecondhandMembershipApplicationService(
            policy, settings, entitlements, idempotency, identifiers, time,
            com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private ActiveTenant actor;

    @BeforeEach
    void setUp() {
        actor = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
        settings.put(1, new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(4, false, true),
                new SecondhandGlobalSettings.Membership(List.of(
                        new SecondhandGlobalSettings.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, true, 800, 10, 30),
                        new SecondhandGlobalSettings.Plan(SecondhandGlobalSettings.PlanCode.QUARTERLY, false, 2000, 30, 90))),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of())));
    }

    @Test
    @DisplayName("未认证购买被拒（错误码 35xxx）")
    void purchaseRequiresCertification() {
        SecondhandPolicyApplicationService unverified = new SecondhandPolicyApplicationService(listings, settings,
                entitlements, new Verifications(false), time);
        SecondhandMembershipApplicationService gated = new SecondhandMembershipApplicationService(unverified,
                settings, entitlements, idempotency, identifiers, time,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());

        Throwable thrown = catchThrowable(() -> gated.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-unverified")));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
    }

    @Test
    @DisplayName("未启用/未知周期拒绝（CAPABILITY_NOT_CONFIGURED），价格配置驱动")
    void disabledPlanRejected() {
        Throwable thrown = catchThrowable(() -> service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.QUARTERLY,
                IdempotencyKey.of("member-buy-disabled")));
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    @Test
    @DisplayName("同一幂等键重放返回同一条 PENDING 权益，不重复建单")
    void replayReturnsSamePendingEntitlement() {
        Entitlement first = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-replay-01"));
        Entitlement replay = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-replay-01"));

        assertThat(replay.entitlementId()).isEqualTo(first.entitlementId());
        assertThat(entitlements.findPending(TENANT, actor.actorId())).hasValue(first);
    }

    @Test
    @DisplayName("支付回执激活恰好一次；重复回执被幂等吸收；金额不符按坏事实拒绝")
    void paymentReceiptActivatesExactlyOnce() {
        Entitlement pending = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-activate-01"));
        PublicId paymentOrderId = PublicId.random();
        service.attachPayment(actor, pending.entitlementId(), paymentOrderId);

        Entitlement activated = service.consumePaymentSucceeded(
                new PaymentSucceededNotice(TENANT, paymentOrderId, 800, T0.plusSeconds(60)));
        assertThat(activated.state()).isEqualTo(Entitlement.State.ACTIVE);
        assertThat(activated.expiresAt()).isEqualTo(T0.plusSeconds(60).plusSeconds(30L * 24 * 3600));

        // 重复回执：幂等吸收，不重复续期
        Entitlement replayed = service.consumePaymentSucceeded(
                new PaymentSucceededNotice(TENANT, paymentOrderId, 800, T0.plusSeconds(120)));
        assertThat(replayed.expiresAt()).isEqualTo(activated.expiresAt());

        // 金额不符：坏事实拒绝（防止少收多开）
        PublicId otherPayment = PublicId.random();
        Entitlement second = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-activate-02"));
        service.attachPayment(actor, second.entitlementId(), otherPayment);
        Throwable mismatch = catchThrowable(() -> service.consumePaymentSucceeded(
                new PaymentSucceededNotice(TENANT, otherPayment, 1, T0.plusSeconds(180))));
        assertThat(((V2Exception) mismatch).errorCode()).isEqualTo(ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
    }

    @Test
    @DisplayName("续费叠加：新权益从旧到期时间起算，不折损已购时长")
    void renewalStacksAfterPreviousExpiry() {
        Entitlement pending = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-stack-01"));
        PublicId paymentOrderId = PublicId.random();
        service.attachPayment(actor, pending.entitlementId(), paymentOrderId);
        Entitlement first = service.consumePaymentSucceeded(
                new PaymentSucceededNotice(TENANT, paymentOrderId, 800, T0));

        // 旧权益 ACTIVE 未到期，再买一份：激活时以旧 expiresAt 为起点
        Entitlement secondPending = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-stack-02"));
        PublicId secondPayment = PublicId.random();
        service.attachPayment(actor, secondPending.entitlementId(), secondPayment);
        Entitlement second = service.consumePaymentSucceeded(
                new PaymentSucceededNotice(TENANT, secondPayment, 800, T0.plusSeconds(60)));

        assertThat(first.expiresAt()).isNotNull();
        assertThat(second.expiresAt()).isEqualTo(first.expiresAt().plusSeconds(30L * 24 * 3600));
    }

    @Test
    @DisplayName("attachPayment 拒绝把权益钉到第二张支付单")
    void attachRejectsSecondPaymentOrder() {
        Entitlement pending = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-attach-01"));
        service.attachPayment(actor, pending.entitlementId(), PublicId.random());
        Throwable thrown = catchThrowable(() -> service.attachPayment(actor, pending.entitlementId(), PublicId.random()));
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("额度口径：policy 服务把会员快照计入发布额度（组合冒烟）")
    void policySeesMembershipBonus() {
        Entitlement pending = service.openPurchase(actor, SecondhandGlobalSettings.PlanCode.MONTHLY,
                IdempotencyKey.of("member-buy-policy-01"));
        PublicId paymentOrderId = PublicId.random();
        service.attachPayment(actor, pending.entitlementId(), paymentOrderId);
        service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, paymentOrderId, 800, T0));

        var decision = policy.publishPolicy(actor);
        assertThat(decision.membership()).isNotNull();
        assertThat(decision.memberBonusQuota()).isEqualTo(10);
    }
}
