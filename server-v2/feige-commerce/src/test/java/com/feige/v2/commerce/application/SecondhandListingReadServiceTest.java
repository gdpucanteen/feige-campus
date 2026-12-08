package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.support.TradeDeadlineSource;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R-14 第一刀：从 {@link TradeApplicationService} 抽出的只读模型 {@link SecondhandListingReadService}。
 *
 * <p>本测试只钉"迁移后行为逐项不变"的三条：
 * <ul>
 *   <li>列表按服务端身份（租户 + 当事人 + 角色视角）收窄，请求体不能改判定；</li>
 *   <li>单单读取三段语义：跨租户 404、同租户非当事人 403、管理员可读；</li>
 *   <li>超时扫描是纯读：只按游标返回任务，不写不投递（同一份策略/时钟口径与原实现一致）。</li>
 * </ul>
 */
@DisplayName("二手只读模型服务（R-14 第一刀）：列表/单单/超时扫描行为不变")
class SecondhandListingReadServiceTest {

    private static final long TENANT = 71L;
    private static final long OTHER_TENANT = 72L;
    private static final Instant T0 = Instant.parse("2026-10-22T00:00:00Z");

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofHours(48), Duration.ofMinutes(10),
            Duration.ofDays(7), Duration.ofHours(24), Duration.ofMinutes(30), Duration.ofMinutes(90),
            200, 100, 500, Duration.ofMinutes(30), Duration.ofMinutes(2), PublicId.random());
    private final SecondhandListingReadService reads = new SecondhandListingReadService(orders, policy, time);

    private long sequence;

    private SecondhandOrder seedOrder(long tenantId, PublicId sellerId, PublicId buyerId, Instant createdAt) {
        return seedOrder(tenantId, sellerId, buyerId, createdAt, Money.ofCnyMinor(1_000L));
    }

    private SecondhandOrder seedOrder(long tenantId, PublicId sellerId, PublicId buyerId, Instant createdAt,
                                      Money price) {
        return seedOrder(tenantId, sellerId, buyerId, createdAt, price,
                price.isZero() ? createdAt.plus(Duration.ofHours(48)) : null);
    }

    private SecondhandOrder seedOrder(long tenantId, PublicId sellerId, PublicId buyerId, Instant createdAt,
                                      Money price, Instant giftClaimDeadlineAt) {
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), tenantId, "NO-" + (++sequence), PublicId.random(), sellerId, buyerId,
                "二手教材", price, createdAt, null, null, giftClaimDeadlineAt));
        orders.put(order);
        return order;
    }

    private static ActiveTenant student(long tenantId, PublicId actorId) {
        return ActiveTenant.of(tenantId, actorId);
    }

    private static ActiveTenant schoolAdmin(long tenantId) {
        return new ActiveTenant(PublicId.random(), tenantId, tenantId, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    // ------------------------------------------------------------------ 列表

    @Test
    @DisplayName("列表按角色视角 + 服务端身份收窄：买家/卖家各自只看到自己参与的单")
    void listMineScopesByServerSideIdentity() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId stranger = PublicId.random();
        SecondhandOrder mine = seedOrder(TENANT, seller, buyer, T0);
        seedOrder(TENANT, seller, stranger, T0);
        seedOrder(OTHER_TENANT, seller, buyer, T0);

        var buyerView = reads.listMine(student(TENANT, buyer),
                new TradeApplicationService.ListOrders(SecondhandOrderRepository.PartyRole.BUYER, null, null, 20));
        var sellerView = reads.listMine(student(TENANT, seller),
                new TradeApplicationService.ListOrders(SecondhandOrderRepository.PartyRole.SELLER, null, null, 20));

        assertThat(buyerView.items()).as("买家视角只应看到本校自己买的单")
                .extracting(SecondhandOrder::orderId).containsExactly(mine.orderId());
        assertThat(sellerView.items()).as("卖家视角只应看到本校自己卖的单").hasSize(2);
    }

    // ------------------------------------------------------------------ 单单读取

    @Test
    @DisplayName("单单读取三段语义：跨租户 404、同租户非当事人 403、管理员可读")
    void findForActorKeepsThreeWaySemantics() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = seedOrder(TENANT, seller, buyer, T0);

        assertThat(reads.findForActor(student(TENANT, buyer), order.orderId())).isSameAs(order);
        assertThat(reads.findForActor(student(TENANT, seller), order.orderId())).isSameAs(order);
        assertThat(reads.findForActor(schoolAdmin(TENANT), order.orderId())).isSameAs(order);

        assertThatThrownBy(() -> reads.findForActor(student(TENANT, PublicId.random()), order.orderId()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThatThrownBy(() -> reads.findForActor(student(OTHER_TENANT, buyer), order.orderId()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> reads.findForActor(student(TENANT, buyer), PublicId.random()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(orders.unscopedReads()).as("订单详情不得先按全局主键读取").isZero();
        assertThat(orders.tenantScopedReads()).isEqualTo(6);
    }

    // ------------------------------------------------------------------ 超时扫描（只读）

    @Test
    @DisplayName("超时扫描是纯读：未到期返回空，到期只返回游标任务（不写库/不投递）")
    void dueTimeoutsIsReadOnlyScan() {
        PublicId buyer = PublicId.random();
        SecondhandOrder order = seedOrder(TENANT, PublicId.random(), buyer, T0);

        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("未超过支付窗口：不应出现任务").isEmpty();
        assertThat(orders.all()).as("读取不得改写任何订单").containsExactly(order);

        time.advance(Duration.ofMinutes(31));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items();

        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).orderId()).isEqualTo(order.orderId());
        assertThat(tasks.get(0).kind()).isEqualTo(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT);
        assertThat(tasks.get(0).deadline()).isEqualTo(T0.plus(policy.timeouts().paymentWindow()));
        assertThat(orders.all()).as("扫描是纯读：订单事实原样保留").containsExactly(order);
    }

    @Test
    @DisplayName("免费赠送使用独立领取时限扫描，且不会进入普通付款超时")
    void freeGiftUsesSeparateClaimTimeout() {
        SecondhandOrder gift = seedOrder(TENANT, PublicId.random(), PublicId.random(), T0, Money.ZERO_CNY,
                T0.plus(Duration.ofHours(2)));
        SecondhandOrder paid = seedOrder(TENANT, PublicId.random(), PublicId.random(), T0);
        reads.setTradeNodeSettings(nodeSettings(java.util.Map.of(TENANT,
                SecondhandTradeNodeSettings.of(7, 48, 2))));
        orders.giftClaimHours(TENANT, 2);

        time.advance(Duration.ofHours(1).plusMinutes(59));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.FREE_GIFT_CLAIM_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items()).isEmpty();

        time.advance(Duration.ofMinutes(1));
        List<TradeApplicationService.TimeoutTask> giftTasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.FREE_GIFT_CLAIM_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items();
        assertThat(giftTasks).hasSize(1);
        assertThat(giftTasks.get(0).orderId()).isEqualTo(gift.orderId());
        assertThat(giftTasks.get(0).deadline()).isEqualTo(T0.plus(Duration.ofHours(2)));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .extracting(TradeApplicationService.TimeoutTask::orderId).containsExactly(paid.orderId());
        assertThat(orders.all()).containsExactly(gift, paid);
    }

    // ------------------------------------------------------------------ 动态时限（后台热设置）

    @Test
    @DisplayName("支付超时读热供值（V184）：改成 2h 后，第 31 分钟不再关单、第 2 小时才进扫描")
    void paymentTimeoutUsesDynamicWindow() {
        PublicId buyer = PublicId.random();
        seedOrder(TENANT, PublicId.random(), buyer, T0);
        reads.setTradeDeadlines(deadlines(Duration.ofHours(2), null, null));

        time.advance(Duration.ofMinutes(31));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("静态 30 分钟会在这里关单；设 2h 后必须还没到期").isEmpty();

        time.advance(Duration.ofMinutes(89));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items();
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).deadline()).as("截止时刻按当前设置 2h 算，不是启动快照的 30 分钟")
                .isEqualTo(T0.plus(Duration.ofHours(2)));
    }

    @Test
    @DisplayName("支付超时设 0（历史值/误改）按不自动关单：扫描空页，绝不退回静态 30 分钟")
    void zeroPaymentWindowDisablesScan() {
        PublicId buyer = PublicId.random();
        seedOrder(TENANT, PublicId.random(), buyer, T0);
        reads.setTradeDeadlines(deadlines(null, null, null));

        time.advance(Duration.ofDays(30));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items()).isEmpty();
    }

    @Test
    @DisplayName("发货时限读热供值：静态 48h 未到期，设置改成 1h 后同一单进入扫描")
    void shipmentOverdueUsesDynamicWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        paidOrder(seller, buyer);
        reads.setTradeDeadlines(deadlines(Duration.ofHours(1), Duration.ofHours(168)));

        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("刚付款 0 小时，1h 窗口尚未到期").isEmpty();

        time.advance(Duration.ofHours(2));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE,
                new TradeApplicationService.ScanQuery(null, 50)).items();

        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).deadline()).as("截止时刻按当前设置 1h 算，不是启动快照的 48h")
                .isEqualTo(T0.plus(Duration.ofHours(1)));
    }

    @Test
    @DisplayName("买家自动确认读热供值：静态 7 天未到期，设置改成 1h 后进入扫描")
    void autoConfirmUsesDynamicWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        shippedOrder(seller, buyer);
        reads.setTradeDeadlines(deadlines(Duration.ofHours(48), Duration.ofHours(1)));

        time.advance(Duration.ofHours(2));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.AUTO_CONFIRM,
                new TradeApplicationService.ScanQuery(null, 50)).items();

        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).deadline()).isEqualTo(T0.plus(Duration.ofHours(1)));
    }

    @Test
    @DisplayName("0 = 不自动：窗口返回空时扫描直接空页，绝不退回静态窗口")
    void zeroWindowDisablesScan() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        paidOrder(seller, buyer);
        shippedOrder(seller, PublicId.random());
        reads.setTradeDeadlines(deadlines(null, null));

        time.advance(Duration.ofDays(30));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.SHIPMENT_OVERDUE,
                new TradeApplicationService.ScanQuery(null, 50)).items()).isEmpty();
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.AUTO_CONFIRM,
                new TradeApplicationService.ScanQuery(null, 50)).items()).isEmpty();
    }

    @Test
    @DisplayName("详情倒计时与扫描同口径：设置 1h 时下发 T0+1h，设置 0 时不下发")
    void autoConfirmDeadlineFollowsDynamicWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder shipped = shippedOrder(seller, buyer);

        reads.setTradeDeadlines(deadlines(Duration.ofHours(48), Duration.ofHours(1)));
        assertThat(reads.autoConfirmDeadline(shipped)).contains(T0.plus(Duration.ofHours(1)));

        reads.setTradeDeadlines(deadlines(Duration.ofHours(48), null));
        assertThat(reads.autoConfirmDeadline(shipped)).isEmpty();
    }

    @Test
    @DisplayName("付款/发货截止与扫描同口径：待付款给下单+窗口、已付款未发货给付款+窗口、配置 0 不下发")
    void paymentAndShipmentDeadlineFollowDynamicWindow() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder open = seedOrder(TENANT, seller, buyer, T0);
        SecondhandOrder reserved = open.reserve(TradeOrderState.CREATED, open.version(), T0);
        SecondhandOrder paid = paidOrder(seller, buyer);

        reads.setTradeDeadlines(deadlines(Duration.ofMinutes(30), Duration.ofHours(72), null));
        assertThat(reads.paymentDeadline(reserved)).contains(T0.plus(Duration.ofMinutes(30)));
        assertThat(reads.shipmentDeadline(reserved)).isEmpty(); // 还没付款，卖家没有发货义务
        assertThat(reads.paymentDeadline(paid)).isEmpty();      // 已付款，付款倒计时必须消失
        assertThat(reads.shipmentDeadline(paid)).contains(T0.plus(Duration.ofHours(72)));

        // 后台设成"不自动关单"：两格都不下发，客户端据此不显示一个到点也不会发生任何事的倒计时
        reads.setTradeDeadlines(deadlines(null, null));
        assertThat(reads.paymentDeadline(reserved)).isEmpty();
        assertThat(reads.shipmentDeadline(paid)).isEmpty();
    }

    @Test
    @DisplayName("全额补贴订单不显示付款倒计时，也不进入付款超时扫描")
    void fullySubsidizedOrderDoesNotUsePaymentDeadlineOrTimeout() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), TENANT, "NO-SUBSIDY-ZERO", PublicId.random(), seller, buyer,
                "全额补贴商品", Money.ZERO_CNY, T0, null, null, false, null))
                .reserve(TradeOrderState.CREATED, 1L, T0);
        orders.put(order);

        assertThat(reads.paymentDeadline(order)).isEmpty();
        time.advance(Duration.ofHours(1));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT,
                new TradeApplicationService.ScanQuery(null, 50)).items()).isEmpty();
    }

    @Test
    @DisplayName("兜底放款截止：确认收货且钱仍压在担保里 → 收货时刻+租户配置天数；未确认/已放款不下发")
    void autoReleaseDeadlineFollowsNodeSettings() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder confirmed = confirmedOrder(seller, buyer);

        // 未接线节点配置 = 默认 7 天（与 V183 之前的固定口径一致）
        assertThat(reads.autoReleaseDeadline(confirmed)).contains(T0.plus(Duration.ofDays(7)));

        reads.setTradeNodeSettings(new SecondhandTradeNodeSettingsService(
                new SecondhandTradeNodeSettingsRepository() {
                    @Override
                    public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
                        return Optional.of(SecondhandTradeNodeSettings.of(3, 48));
                    }

                    @Override
                    public void save(long tenantId, SecondhandTradeNodeSettings settings,
                                     PublicId updatedBy, Instant at) {
                        throw new UnsupportedOperationException();
                    }
                }));
        assertThat(reads.autoReleaseDeadline(confirmed)).as("按租户配置 3 天")
                .contains(T0.plus(Duration.ofDays(3)));

        assertThat(reads.autoReleaseDeadline(shippedOrder(PublicId.random(), PublicId.random())))
                .as("还没确认收货，没有放款这回事").isEmpty();
    }

    @Test
    @DisplayName("节点配置读失败时展示口径降级为空，不让整个列表 500")
    void autoReleaseDeadlineDegradesOnSettingsFailure() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder confirmed = confirmedOrder(seller, buyer);
        reads.setTradeNodeSettings(new SecondhandTradeNodeSettingsService(
                new SecondhandTradeNodeSettingsRepository() {
                    @Override
                    public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
                        throw new IllegalStateException("db down");
                    }

                    @Override
                    public void save(long tenantId, SecondhandTradeNodeSettings settings,
                                     PublicId updatedBy, Instant at) {
                        throw new UnsupportedOperationException();
                    }
                }));

        assertThat(reads.autoReleaseDeadline(confirmed)).isEmpty();
    }

    private SecondhandOrder paidOrder(PublicId seller, PublicId buyer) {
        SecondhandOrder open = seedOrder(TENANT, seller, buyer, T0);
        SecondhandOrder reserved = open.reserve(TradeOrderState.CREATED, open.version(), T0);
        SecondhandOrder paid = reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(1_000L), PublicId.random(), PublicId.random(), T0),
                Supervision.bySystem(PublicId.random(), "test-payment", "AP-TEST", T0),
                TradeOrderState.RESERVED, reserved.version());
        orders.put(paid);
        return paid;
    }

    /** 买家已确认收货、托管转 RELEASE_READY 的终态单（兜底放款只可能发生在这个态上）。 */
    private SecondhandOrder confirmedOrder(PublicId seller, PublicId buyer) {
        SecondhandOrder shipped = shippedOrder(seller, buyer);
        SecondhandOrder confirmed = shipped.confirmReceipt(
                Supervision.byParty(buyer, ActorRole.STUDENT, "测试确认收货", T0),
                TradeOrderState.SHIPPED, shipped.version());
        orders.put(confirmed);
        return confirmed;
    }

    private SecondhandOrder shippedOrder(PublicId seller, PublicId buyer) {
        SecondhandOrder paid = paidOrder(seller, buyer);
        SecondhandOrder shipped = paid.markShipped(new SecondhandOrder.ShipmentProof("SELF", null, "自送", T0),
                Supervision.byParty(seller, ActorRole.STUDENT, "测试发货", T0),
                TradeOrderState.PAID, paid.version());
        orders.put(shipped);
        return shipped;
    }

    private static TradeDeadlineSource deadlines(Duration shipment, Duration buyerAutoConfirm) {
        return deadlines(null, shipment, buyerAutoConfirm);
    }

    private static TradeDeadlineSource deadlines(Duration payment, Duration shipment, Duration buyerAutoConfirm) {
        return new TradeDeadlineSource() {
            @Override
            public Optional<Duration> paymentWindow() {
                return Optional.ofNullable(payment);
            }

            @Override
            public Optional<Duration> shipmentWindow() {
                return Optional.ofNullable(shipment);
            }

            @Override
            public Optional<Duration> buyerAutoConfirmWindow() {
                return Optional.ofNullable(buyerAutoConfirm);
            }

            @Override
            public Optional<Duration> refundApproveWindow() {
                // 本类用例只测发货/自动确认/兜底放款窗口，退款窗口关闭即可（不自动通过）。
                return Optional.empty();
            }

            @Override
            public Optional<Duration> ratingWindow() {
                // 评价窗口：本类用例不涉评价截止；空 = 不设限
                return Optional.empty();
            }
        };
    }

    // ------------------------------------------------------------------ 兜底放款等待（V183 按租户可配）

    @Test
    @DisplayName("兜底放款候选窗取最小等待：设 1 天的租户签收第 2 天就进扫描，不被 30 天窗压住")
    void autoReleaseCandidatesUseMinimumGrace() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = confirmedOrder(TENANT, seller, buyer);
        reads.setTradeNodeSettings(nodeSettings(java.util.Map.of(TENANT, SecondhandTradeNodeSettings.of(1, 48))));

        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("刚签收时不该有任务").isEmpty();

        time.advance(Duration.ofHours(25));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items();

        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).orderId()).isEqualTo(order.orderId());
        assertThat(tasks.get(0).deadline()).as("截止按该租户配置的 1 天算")
                .isEqualTo(T0.plus(Duration.ofDays(1)));
    }

    @Test
    @DisplayName("同一批候选按租户精判：设 30 天的那家第 2 天不出现，只有设 1 天的出现")
    void autoReleaseFiltersNotYetDuePerTenant() {
        long slowTenant = TENANT + 4;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder fast = confirmedOrder(TENANT, seller, buyer);
        SecondhandOrder slow = confirmedOrder(slowTenant, PublicId.random(), PublicId.random());
        reads.setTradeNodeSettings(nodeSettings(java.util.Map.of(
                TENANT, SecondhandTradeNodeSettings.of(1, 48),
                slowTenant, SecondhandTradeNodeSettings.of(30, 48))));

        time.advance(Duration.ofHours(25));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items();

        assertThat(tasks).as("只有设 1 天的租户到期：未到期的单不得每轮重复入队")
                .extracting(TradeApplicationService.TimeoutTask::orderId).containsExactly(fast.orderId());
        assertThat(tasks.get(0).deadline()).isEqualTo(T0.plus(Duration.ofDays(1)));
        assertThat(slow.receivedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("未接线回落 7 天：第 2 天不出现、第 8 天出现且截止为签收 +7 天（旧行为不变）")
    void autoReleaseFallsBackToSevenDaysWithoutSettings() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = confirmedOrder(TENANT, seller, buyer);

        time.advance(Duration.ofDays(2));
        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("未接线时仍是 7 天，第 2 天不得放款").isEmpty();

        time.advance(Duration.ofDays(6));
        List<TradeApplicationService.TimeoutTask> tasks = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items();
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).orderId()).isEqualTo(order.orderId());
        assertThat(tasks.get(0).deadline()).isEqualTo(T0.plus(Duration.ofDays(7)));
    }

    /** 签收未放款的单：COMPLETED + RELEASE_READY + NOT_SETTLED，receivedAt = T0（扫描的唯一入口态）。 */
    private SecondhandOrder confirmedOrder(long tenantId, PublicId seller, PublicId buyer) {
        SecondhandOrder open = seedOrder(tenantId, seller, buyer, T0);
        SecondhandOrder reserved = open.reserve(TradeOrderState.CREATED, open.version(), T0);
        SecondhandOrder paid = reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(1_000L), PublicId.random(), PublicId.random(), T0),
                Supervision.bySystem(PublicId.random(), "test-payment", "AP-TEST", T0),
                TradeOrderState.RESERVED, reserved.version());
        SecondhandOrder shipped = paid.markShipped(new SecondhandOrder.ShipmentProof("SELF", null, "自送", T0),
                Supervision.byParty(seller, ActorRole.STUDENT, "测试发货", T0),
                TradeOrderState.PAID, paid.version());
        SecondhandOrder confirmed = shipped.confirmReceipt(
                Supervision.byParty(buyer, ActorRole.STUDENT, "买家确认收货", T0),
                TradeOrderState.SHIPPED, shipped.version());
        orders.put(confirmed);
        return confirmed;
    }

    private static SecondhandTradeNodeSettingsService nodeSettings(
            java.util.Map<Long, SecondhandTradeNodeSettings> store) {
        return new SecondhandTradeNodeSettingsService(new SecondhandTradeNodeSettingsRepository() {
            @Override
            public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
                return Optional.ofNullable(store.get(tenantId));
            }

            @Override
            public void save(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy, Instant at) {
                throw new UnsupportedOperationException("只读用例");
            }
        });
    }
}
