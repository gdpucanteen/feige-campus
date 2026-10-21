package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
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
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), tenantId, "NO-" + (++sequence), PublicId.random(), sellerId, buyerId,
                "二手教材", Money.ofCnyMinor(1_000L), createdAt, null, null));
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
}
