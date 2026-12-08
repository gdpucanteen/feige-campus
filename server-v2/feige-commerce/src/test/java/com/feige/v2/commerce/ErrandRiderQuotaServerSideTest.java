package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ListErrands;
import com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderEligibility.Decision;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandOrderRepository.PartyRole;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 骑手当日接单量的服务端口径（{@link ErrandApplicationService#acceptOwnOrder}）与当事人列表
 * （{@link ErrandApplicationService#listMine}）的验收。
 *
 * <p>核心只有一件事：{@code AcceptErrand.acceptedCountToday} 是资质配额的输入，一旦允许客户端自报，
 * "今天还能接几单"就退化成一个请求体字段。这里用一份<b>记录型</b>资质端口把真正送进核验的计数抓出来，
 * 并让配额判定本身（而不是一句 assertEquals）去拒绝第 N+1 单——送错的数如果是 0，第三单就会成功，
 * 测试立刻红。
 *
 * <p>V4：接单必须携带定位同意 + 首点（{@code LocationConsent}），本测试用合法同意事实过门槛，
 * 配额语义与同意门槛互不干扰。
 *
 * <p>日窗口口径见 {@link RiderServiceDay} 的类注释：与骑手可服务时段同用 UTC，要改本地时区两处必须一起改。
 */
@DisplayName("跑腿：当日接单量只能由服务端算，列表只能翻自己的单")
class ErrandRiderQuotaServerSideTest {

    private static final long TENANT_A = 101L;
    private static final long TENANT_B = 202L;
    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final int DAILY_QUOTA = 2;
    /** 与状态机测试同参数的合法 V4 策略快照（本测试只走到接单，证据策略不被触发）。 */
    private static final ErrandFulfillmentPolicy V4_POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final QuotaRiders riders = new QuotaRiders(DAILY_QUOTA);
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.ErrandLocations locations = new CommerceFakes.ErrandLocations();

    private final PublicId publisherA = PublicId.random();
    private final PublicId publisherB = PublicId.random();
    private final PublicId rider = PublicId.random();
    private final PublicId campus = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();

    private final CommercePolicy policy = new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2),
            Duration.ofHours(2), Duration.ofHours(4), 200, 300, 100,
            Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());

    private final ErrandApplicationService service = new ErrandApplicationService(orders, settlements, payments,
            riders, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough(),
            new ErrandEvidenceService(orders, new CommerceFakes.ErrandEvidence(), new CommerceFakes.EvidenceMedia(),
                    idempotency, identifiers, time, UnitOfWork.passthrough()),
            new ErrandLocationService(orders, locations, idempotency, time, UnitOfWork.passthrough(),
                    ErrandLocationService.LocationThresholds.defaults()),
            new ErrandReceiptCodeService(orders, new CommerceFakes.ErrandReceiptCodes(),
                    new CommerceFakes.ReceiptCodes(), idempotency, time, UnitOfWork.passthrough(),
                    new CommerceFakes.DisplayCipher()),
            new CommerceFakes.ErrandDisputes(), new CommerceFakes.ErrandPhoneWindows(),
            new CommerceFakes.RiderProfiles(), new CommerceFakes.SecondhandOrders());

    private int sequence;

    @Test
    @DisplayName("连续接单送进核验的计数是 0/1，第三条被配额拒绝——客户端没有改计数的入口")
    void acceptedCountComesFromOrderFacts() {
        ErrandOrder first = paid(placed(TENANT_A, publisherA));
        ErrandOrder second = paid(placed(TENANT_A, publisherA));
        ErrandOrder third = paid(placed(TENANT_A, publisherA));

        service.acceptOwnOrder(first.orderId(), consent(), actor(rider, TENANT_A), "accept-1");
        service.acceptOwnOrder(second.orderId(), consent(), actor(rider, TENANT_A), "accept-2");

        assertThat(riders.requests).extracting(RiderEligibilityPort.Request::acceptedCountToday)
                .containsExactly(0, 1);
        assertDenied(() -> service.acceptOwnOrder(third.orderId(), consent(), actor(rider, TENANT_A), "accept-3"),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE);
        assertThat(riders.requests).hasSize(DAILY_QUOTA + 1);
        assertThat(riders.requests.get(DAILY_QUOTA).acceptedCountToday()).isEqualTo(DAILY_QUOTA);
        // 被拒的一单没有骑手：配额判定发生在 CAS 之前，不留下半条履约事实
        assertThat(orders.findById(third.orderId()).orElseThrow().riderId()).isNull();
        assertThat(orders.findById(third.orderId()).orElseThrow().orderState()).isEqualTo(ErrandOrderState.PAID);
    }

    @Test
    @DisplayName("接单先按骑手取档案行锁再判配额——并发绕配额的前提是这条锁存在（P2-37）")
    void acceptLocksRiderRowBeforeQuotaDecision() {
        ErrandOrder order = paid(placed(TENANT_A, publisherA));

        service.acceptOwnOrder(order.orderId(), consent(), actor(rider, TENANT_A), "lock-1");

        // 锁必须真的被取：否则"读计数 → 判配额 → CAS"三段落不到同一串行区，
        // 同一骑手对不同订单并发接单会双双读到同一旧计数、双双通过。
        assertThat(riders.lockedRiders).containsExactly(rider);
        // 且锁发生在配额判定之前（同一事务内的先后顺序由 acceptInTx 保证）。
        assertThat(riders.requests).hasSize(1);
    }

    @Test
    @DisplayName("计数按 租户 + 骑手 统计：他校同 ID 骑手不占本校配额，也不会被本校的计数顶掉")
    void quotaIsTenantScoped() {
        ErrandOrder inA = paid(placed(TENANT_A, publisherA));
        ErrandOrder inB = paid(placed(TENANT_B, publisherB));

        service.acceptOwnOrder(inA.orderId(), consent(), actor(rider, TENANT_A), "a-1");
        service.acceptOwnOrder(inB.orderId(), consent(), actor(rider, TENANT_B), "b-1");

        assertThat(riders.requests).extracting(RiderEligibilityPort.Request::acceptedCountToday)
                .containsExactly(0, 0);
        assertThat(riders.requests.get(1).tenantId()).isEqualTo(TENANT_B);
        assertThat(orders.findById(inA.orderId()).orElseThrow().riderId()).isEqualTo(rider);
        assertThat(orders.findById(inB.orderId()).orElseThrow().riderId()).isEqualTo(rider);
    }

    @Test
    @DisplayName("昨日接的单不占今日配额：跨过 UTC 零点后计数从 0 重新开始")
    void quotaResetsOnNextUtcDay() {
        ErrandOrder today = paid(placed(TENANT_A, publisherA));
        service.acceptOwnOrder(today.orderId(), consent(), actor(rider, TENANT_A), "day-1");
        assertThat(riders.requests.get(0).acceptedCountToday()).isZero();

        time.advance(Duration.ofDays(1));
        ErrandOrder tomorrow = paid(placed(TENANT_A, publisherA));
        service.acceptOwnOrder(tomorrow.orderId(), consent(), actor(rider, TENANT_A), "day-2");

        assertThat(riders.requests.get(1).acceptedCountToday()).isZero();
        assertThat(riders.requests.get(1).serviceAt()).isEqualTo(T0.plus(Duration.ofDays(1)));
    }

    @Test
    @DisplayName("UTC 自然日窗口是半开区间 [零点, 次日零点)，与 countAcceptedBetween 的 [from,to) 同口径")
    void serviceDayWindowIsHalfOpen() {
        RiderServiceDay day = RiderServiceDay.containing(Instant.parse("2026-03-01T23:59:59Z"));

        assertThat(day.from()).isEqualTo(Instant.parse("2026-03-01T00:00:00Z"));
        assertThat(day.to()).isEqualTo(Instant.parse("2026-03-02T00:00:00Z"));
        assertThat(RiderServiceDay.containing(day.to()).from()).isEqualTo(day.to());
    }

    @Test
    @DisplayName("列表：PUBLISHER 与 RIDER 各看到自己那一份，他校的同名当事人一条都翻不到")
    void listMineIsPartyAndTenantScoped() {
        ErrandOrder mine = paid(placed(TENANT_A, publisherA));
        ErrandOrder paidOther = paid(placed(TENANT_A, publisherB));
        ErrandOrder paidMine = paid(placed(TENANT_A, publisherA));
        ErrandOrder foreign = paid(placed(TENANT_B, publisherB));
        service.acceptOwnOrder(mine.orderId(), consent(), actor(rider, TENANT_A), "accept-mine");

        assertThat(pageOf(actor(publisherA, TENANT_A), PartyRole.PUBLISHER).items())
                .extracting(ErrandOrder::orderId).containsExactlyInAnyOrder(mine.orderId(), paidMine.orderId());
        assertThat(pageOf(actor(publisherA, TENANT_A), PartyRole.RIDER).items()).isEmpty();
        assertThat(pageOf(actor(rider, TENANT_A), PartyRole.RIDER).items())
                .extracting(ErrandOrder::orderId).containsExactly(mine.orderId());
        assertThat(pageOf(actor(publisherB, TENANT_B), PartyRole.PUBLISHER).items())
                .extracting(ErrandOrder::orderId).containsExactly(foreign.orderId());
        assertThat(service.listMine(actor(publisherA, TENANT_A), new ListErrands(PartyRole.PUBLISHER, null, 20,
                ErrandOrderState.ACCEPTED)).items())
                .extracting(ErrandOrder::orderId).containsExactly(mine.orderId());
        assertThat(service.listMine(actor(publisherA, TENANT_A), new ListErrands(PartyRole.PUBLISHER, null, 20,
                ErrandOrderState.PAID)).items())
                .extracting(ErrandOrder::orderId).containsExactly(paidMine.orderId());
    }

    @Test
    @DisplayName("分页尺寸越界（0 与 101）判 400：契约 limit 是 1~100，静默钳制会让客户端以为拿到了全量")
    void listRejectsOutOfRangePageSize() {
        assertDenied(() -> service.listMine(actor(publisherA, TENANT_A),
                new ListErrands(PartyRole.PUBLISHER, null, 0)), ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.listMine(actor(publisherA, TENANT_A),
                new ListErrands(PartyRole.RIDER, null, 101)), ErrorCode.VALIDATION_FAILED);
    }

    // ------------------------------------------------------------------ 夹具

    private CursorPage<ErrandOrder> pageOf(ActiveTenant actor, PartyRole role) {
        return service.listMine(actor, new ListErrands(role, null, 20));
    }

    /** 定位同意 + 首点（V4 接单门槛）：同意时刻与时钟同源，精度在 100m 阈值内。 */
    private ErrandOrder.LocationConsent consent() {
        Instant at = time.now();
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.658601D, 104.063361D, 20, at);
    }

    private ErrandOrder placed(long tenantId, PublicId publisherId) {
        Instant now = time.now();
        return service.placeOrder(new PlaceErrandOrder(tenantId, campus, 1, 800, now.minus(Duration.ofHours(1)),
                now.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆", "CATERING", null, null, FEE, V4_POLICY, "place"),
                actor(publisherId, tenantId), key());
    }

    private ErrandOrder paid(ErrandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), order.tenantId(), order.fee(), payerAccount,
                holdingAccount, time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(order.tenantId(), order.orderId(),
                paymentId, order.fee(), "payment-" + sequence, "t"));
    }

    private ActiveTenant actor(PublicId actorId, long tenantId) {
        return new ActiveTenant(actorId, tenantId, tenantId, ActorRole.STUDENT, 1L, Set.of());
    }

    private IdempotencyKey key() {
        return IdempotencyKey.of(String.format("errand-%06d", ++sequence));
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }

    /**
     * 记录型资质端口：把每次送进核验的请求原样存下来，并<b>真的</b>按 {@code acceptedCountToday}
     * 判配额（不像 {@code CommerceFakes.Riders} 只回放注入的判定）。
     *
     * <p>判定必须真做：否则测试只能证明"参数被传了"，证明不了"传的值决定成败"。
     */
    private static final class QuotaRiders implements RiderEligibilityPort {

        private final List<RiderEligibilityPort.Request> requests = new ArrayList<>();
        /** 接单前取档案行锁的次数：P2-37 断言"配额判定前必须先按骑手串行"。 */
        private final List<PublicId> lockedRiders = new ArrayList<>();
        private final int dailyQuota;

        QuotaRiders(int dailyQuota) {
            this.dailyQuota = dailyQuota;
        }

        @Override
        public void lockForAccept(PublicId riderId) {
            lockedRiders.add(riderId);
        }

        @Override
        public RiderEligibility evaluate(RiderEligibilityPort.Request request) {
            requests.add(request);
            boolean overQuota = request.acceptedCountToday() >= dailyQuota;
            return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(),
                    request.campusId(), 5, request.requiredTier(), request.distanceMeters(), 5_000,
                    request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(),
                    request.serviceAt(), overQuota ? Decision.DAILY_QUOTA_EXCEEDED : Decision.ELIGIBLE,
                    overQuota ? "当日已接单 " + request.acceptedCountToday() + " 单，达到配额 " + dailyQuota : null);
        }

        @Override
        public RiderStanding evaluateStanding(RiderEligibilityPort.StandingRequest request) {
            boolean overQuota = request.acceptedCountToday() >= dailyQuota;
            return new RiderStanding(request.riderId(), request.tenantId(), true,
                    overQuota ? Decision.DAILY_QUOTA_EXCEEDED : Decision.ELIGIBLE, 5, null, null, true,
                    request.acceptedCountToday(), dailyQuota, 5_000, null, null, null,
                    overQuota ? "当日已接单 " + request.acceptedCountToday() + " 单，达到配额 " + dailyQuota : null,
                    request.serviceAt());
        }
    }
}
