package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 二手发布总开关（forum_setting {@code commerce.secondhandPublishEnabled}）真实生效核验：
 * 改配置 → publish 在占幂等键/落商品/额度复核之前如实拒绝。闸是命令方法第一行，
 * 关闭态任何调用都先抛 CONFLICT，不"占着键没商品"。二手下单闸（TradeApplicationService.placeOrder）
 * 同一只 BooleanSupplier setter 模式，与跑腿/提现闸同一套装配。
 */
@DisplayName("commerce.secondhandPublishEnabled 开关真实控制二手发布")
class FeatureSwitchSecondhandTest {

    private final TimeProvider.MutableTimeProvider time =
            TimeProvider.mutable(Instant.parse("2026-10-28T10:00:00Z"));
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final SecondhandPolicyApplicationService policy =
            new SecondhandPolicyApplicationService(listings, settings, entitlements, verifications, time);

    private final SecondhandListingApplicationService service = new SecondhandListingApplicationService(listings,
            orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop(), UnitOfWork.passthrough());

    @Test
    @DisplayName("发布 0=拒绝（闸在占幂等键/落商品之前）")
    void publishToggle() {
        ActiveTenant seller = new ActiveTenant(PublicId.random(), 1L, 1L, ActorRole.STUDENT, 1L, null);
        service.setPublishEnabled(() -> false);
        assertThatThrownBy(() -> service.publish(seller, null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
