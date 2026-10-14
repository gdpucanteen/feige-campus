package com.feige.v2.commerce;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandContactService.ContactView;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ContactDirectoryPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真实手机号展示窗口（E01）的服务级测试，重点锁 P1-14：
 * 管理端"敏感查看联系方式"是契约承诺的"<b>窗口关闭后的唯一入口</b>"——它必须**绕过展示窗口**
 * 直取真实号码，而不是复用参与方的同一窗口判定（旧实现两处取号逻辑逐字相同，管理员在窗口关闭后
 * 拿到的与普通用户一模一样的脱敏号 ⇒ 角色闸/必填理由/审计这套机制服务于一个永不返回真实号码的端点）。
 *
 * <p>同时锁"userId 须为该订单发布者或骑手"：号码出口只对订单参与方有意义，若不收窄，端点就成了
 * "按账号枚举全租户真实号码"的入口。
 */
class ErrandContactServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-14T09:00:00Z");
    private static final PublicId PUBLISHER = PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final PublicId RIDER = PublicId.parse("018f0000-0000-7000-8000-000000000002");
    private static final PublicId STRANGER = PublicId.parse("018f0000-0000-7000-8000-000000000003");
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-000000000004");
    private static final PublicId SYSTEM = PublicId.parse("018f0000-0000-7000-8000-000000000005");
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(4,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0),
            30, 48, 5, 180, 7, false);

    private static final String REAL = "13800005678";
    private static final String MASKED = "138****5678";

    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();

    /** 目录替身：可置"真实号码不可得"以模拟事实缺失。 */
    private final boolean[] realPhoneAvailable = {true};
    private final ContactDirectoryPort directory = new ContactDirectoryPort() {
        @Override
        public Optional<String> realPhone(long tenantId, PublicId accountId) {
            return realPhoneAvailable[0] ? Optional.of(REAL) : Optional.empty();
        }

        @Override
        public Optional<String> maskedPhone(long tenantId, PublicId accountId) {
            return Optional.of(MASKED);
        }

        @Override
        public boolean hasPhone(long tenantId, PublicId accountId) {
            return realPhoneAvailable[0];
        }
    };

    private final ErrandContactService service =
            new ErrandContactService(orders, directory, TimeProvider.fixed(T0));

    // ------------------------------------------------------------------ P1-14：管理员绕过窗口

    @Test
    @DisplayName("P1-14：窗口关闭后管理员拿到真实号码；同一时刻参与方只拿到脱敏号")
    void adminSeesRealPhoneAfterWindowClosedWhileParticipantIsMasked() {
        // 未接单（PAID）⇒ windowOpen=false（订单未进入履约，展示窗口尚未开启）
        ErrandOrder order = paidOrder();

        ContactView asParticipant = service.participantContact(TENANT, order.orderId(), PUBLISHER,
                voter(PUBLISHER, ActorRole.STUDENT));
        assertThat(asParticipant.masked()).isTrue();
        assertThat(asParticipant.phone()).isEqualTo(MASKED);

        // 管理员同一订单同一目标：真实号码（契约承诺的"窗口关闭后的唯一入口"）
        ContactView asAdmin = service.adminContactView(TENANT, order.orderId(), PUBLISHER,
                voter(PublicId.random(), ActorRole.SCHOOL_ADMIN));
        assertThat(asAdmin.masked()).as("管理员不脱敏").isFalse();
        assertThat(asAdmin.hidden()).as("不隐藏").isFalse();
        assertThat(asAdmin.phone()).as("真实号码").isEqualTo(REAL);
    }

    @Test
    @DisplayName("P1-14：履约中管理员与参与方都拿真实号码（窗口对管理员无意义，也不额外收紧）")
    void adminAndParticipantSeeRealPhoneInsideWindow() {
        ErrandOrder order = acceptedOrder();

        assertThat(service.participantContact(TENANT, order.orderId(), RIDER,
                voter(RIDER, ActorRole.STUDENT)).phone()).isEqualTo(REAL);
        assertThat(service.adminContactView(TENANT, order.orderId(), RIDER,
                voter(PublicId.random(), ActorRole.PLATFORM_ADMIN)).phone()).isEqualTo(REAL);
    }

    @Test
    @DisplayName("P1-14：号码事实缺失时如实 hidden（不伪装成成功的脱敏视图，调用方可区分事实缺失与窗口已过）")
    void adminReportsHiddenWhenPhoneFactMissing() {
        realPhoneAvailable[0] = false;
        ErrandOrder order = paidOrder();

        ContactView view = service.adminContactView(TENANT, order.orderId(), PUBLISHER,
                voter(PublicId.random(), ActorRole.SCHOOL_ADMIN));
        assertThat(view.hidden()).isTrue();
        assertThat(view.phone()).isNull();
        assertThat(view.masked()).as("hidden 时不再声称脱敏成功").isFalse();
    }

    @Test
    @DisplayName("P1-14：查看目标须为订单参与方（否则端点沦为按账号枚举真实号码的入口）")
    void adminRejectsTargetThatIsNotAParty() {
        ErrandOrder order = paidOrder();

        assertThatThrownBy(() -> service.adminContactView(TENANT, order.orderId(), STRANGER,
                voter(PublicId.random(), ActorRole.SCHOOL_ADMIN)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("P1-14：非管理员调用敏感端点 403；订单不存在 404")
    void adminEndpointRequiresAdminRoleAndExistingOrder() {
        ErrandOrder order = paidOrder();

        assertThatThrownBy(() -> service.adminContactView(TENANT, order.orderId(), PUBLISHER,
                voter(PUBLISHER, ActorRole.STUDENT)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        assertThatThrownBy(() -> service.adminContactView(TENANT, PublicId.random(), PUBLISHER,
                voter(PublicId.random(), ActorRole.SCHOOL_ADMIN)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("参与方：非参与方查看 403（管理员走 adminContactView，不经此路径）")
    void participantContactRejectsNonParticipant() {
        ErrandOrder order = acceptedOrder();

        assertThatThrownBy(() -> service.participantContact(TENANT, order.orderId(), PUBLISHER,
                voter(STRANGER, ActorRole.STUDENT)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    // ------------------------------------------------------------------ 夹具

    private static ActiveTenant voter(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, java.util.Set.of());
    }

    /** 已支付未接单（PAID）：展示窗口尚未开启 ⇒ 参与方视图为脱敏。 */
    private ErrandOrder paidOrder() {
        PublicId orderId = PublicId.random();
        ErrandOrder open = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), PUBLISHER, CAMPUS, 1, 800,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, T0));
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE,
                PublicId.random(), PublicId.random(), T0), systemSupervision(), ErrandOrderState.UNPAID, 1);
        orders.put(paid);
        return paid;
    }

    /** 已接单（ACCEPTED）：履约中 ⇒ 展示窗口开启。 */
    private ErrandOrder acceptedOrder() {
        ErrandOrder paid = paidOrder();
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(RIDER, T0),
                eligibility(paid.orderId()), consent(T0), riderSupervision(RIDER), ErrandOrderState.PAID, 2);
        orders.put(accepted);
        return accepted;
    }

    private static RiderEligibility eligibility(PublicId orderId) {
        return new RiderEligibility(RIDER, orderId, TENANT, CAMPUS, 3, 1, 800, 5_000,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), T0, T0,
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    private static ErrandOrder.LocationConsent consent(Instant at) {
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    private static Supervision riderSupervision(PublicId rider) {
        return Supervision.byParty(rider, ActorRole.STUDENT, "骑手动作", T0);
    }

    private static Supervision systemSupervision() {
        return Supervision.bySystem(SYSTEM, "支付到账", "payment-test", T0);
    }
}
