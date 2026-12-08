package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandOrderRepository.AdminFilter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link CommerceFakes.ErrandOrders} 的后台查询语义：救援队列只回阻断单（租户内、按截止时间升序
 * NULL 最后、复合 keyset 游标可翻页不漏单），筛选列表的 {@code pendingConfirmation} 是
 * "待确认且 24h 内到期"。jOOQ 侧同谓词由真库 IT 覆盖；这里锁的是 fake 与端口契约不漂移。
 */
@DisplayName("跑腿内存仓储：救援队列与后台筛选谓词")
class CommerceFakesErrandAdminQueryTest {

    private static final long TENANT = 55L;
    private static final Instant T0 = Instant.parse("2026-09-20T08:00:00Z");

    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();

    /** key → 稳定分配的订单 ID（断言排序用）。 */
    private final Map<String, PublicId> ids = new ConcurrentHashMap<>();

    @Test
    @DisplayName("救援队列：只回本校阻断单，按截止时间升序、无截止的最后；他校与未阻断单不出现")
    void rescueQueueReturnsOnlyBlockedOrdersInDeadlineOrder() {
        ErrandOrder later = blocked("later", T0.plusSeconds(7_200), ErrandAutoCompletionBlockReason.USER_DISPUTE);
        ErrandOrder earlier = blocked("earlier", T0.plusSeconds(3_600),
                ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE);
        ErrandOrder noDeadline = blocked("nodeadline", null, ErrandAutoCompletionBlockReason.HIGH_RISK);
        orders.put(later);
        orders.put(earlier);
        orders.put(noDeadline);
        orders.put(order("unblocked", TENANT, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                T0.plusSeconds(3_600), ErrandAutoCompletionBlockReason.NONE));
        orders.put(blocked("othertenant", T0.plusSeconds(1_800),
                ErrandAutoCompletionBlockReason.USER_DISPUTE, TENANT + 1));

        CursorPage<ErrandOrder> queue = orders.findRescueQueue(TENANT, null, null, 10, T0, java.time.Duration.ofMinutes(10));

        assertThat(queue.items()).extracting(ErrandOrder::orderId)
                .containsExactly(idOf("earlier"), idOf("later"), idOf("nodeadline"));

        CursorPage<ErrandOrder> filtered = orders.findRescueQueue(TENANT,
                ErrandAutoCompletionBlockReason.USER_DISPUTE.name(), null, 10, T0, java.time.Duration.ofMinutes(10));
        assertThat(filtered.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("later"));
    }

    @Test
    @DisplayName("救援队列游标：复合 keyset（截止时刻, ID）逐页推进不漏单，NULL 截止段也能翻页收尾")
    void rescueQueueCursorPagingDoesNotSkip() {
        ErrandOrder first = blocked("first", T0.plusSeconds(3_600),
                ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE);
        ErrandOrder second = blocked("second", T0.plusSeconds(7_200),
                ErrandAutoCompletionBlockReason.USER_DISPUTE);
        ErrandOrder third = blocked("third", null, ErrandAutoCompletionBlockReason.HIGH_RISK);
        ErrandOrder fourth = blocked("fourth", null, ErrandAutoCompletionBlockReason.MANUAL_HOLD);
        orders.put(second);
        orders.put(first);
        orders.put(fourth);
        orders.put(third);

        CursorPage<ErrandOrder> pageOne = orders.findRescueQueue(TENANT, null, null, 1, T0, java.time.Duration.ofMinutes(10));
        assertThat(pageOne.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("first"));
        assertThat(pageOne.hasMore()).isTrue();
        assertThat(pageOne.nextCursor())
                .isEqualTo(first.autoCompleteDeadlineAt().toEpochMilli() + "|" + first.orderId().value());

        CursorPage<ErrandOrder> pageTwo = orders.findRescueQueue(TENANT, null, pageOne.nextCursor(), 1, T0, java.time.Duration.ofMinutes(10));
        assertThat(pageTwo.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("second"));

        // 两条无截止单落在队尾（NULLS LAST），游标写成 n|<id> 仍能逐页推进、翻到最后一条自然收尾。
        CursorPage<ErrandOrder> pageThree = orders.findRescueQueue(TENANT, null, pageTwo.nextCursor(), 1, T0, java.time.Duration.ofMinutes(10));
        assertThat(pageThree.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("third"));
        assertThat(pageThree.nextCursor()).startsWith("n|");

        CursorPage<ErrandOrder> pageFour = orders.findRescueQueue(TENANT, null, pageThree.nextCursor(), 1, T0, java.time.Duration.ofMinutes(10));
        assertThat(pageFour.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("fourth"));
        assertThat(pageFour.hasMore()).isFalse();
        assertThat(pageFour.nextCursor()).isNull();
    }

    @Test
    @DisplayName("后台筛选：pendingConfirmation 只取待确认且 24h 内到期；disputeOpen/blockReason/state 等值生效")
    void adminPageFiltersPendingConfirmationAndDispute() {
        orders.put(order("due-soon", TENANT, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                T0.plusSeconds(7_200), ErrandAutoCompletionBlockReason.NONE));
        orders.put(order("due-later", TENANT, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                T0.plusSeconds(172_800), ErrandAutoCompletionBlockReason.NONE));
        orders.put(order("completed", TENANT, ErrandOrderState.COMPLETED_AUTO,
                T0.plusSeconds(3_600), ErrandAutoCompletionBlockReason.NONE));
        ErrandOrder disputed = withOpenDispute(order("disputed", TENANT,
                ErrandOrderState.DISPUTED, T0.plusSeconds(3_600),
                ErrandAutoCompletionBlockReason.USER_DISPUTE));
        orders.put(disputed);
        orders.put(order("othertenant-due", TENANT + 1,
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, T0.plusSeconds(3_600),
                ErrandAutoCompletionBlockReason.NONE));

        CursorPage<ErrandOrder> pending = orders.findAdminPage(TENANT,
                new AdminFilter(null,null,null,null,true,T0,null, null, null), null, 10);
        assertThat(pending.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("due-soon"));

        CursorPage<ErrandOrder> openDisputes = orders.findAdminPage(TENANT,
                new AdminFilter(null,null,null,true,null,T0,null, null, null), null, 10);
        assertThat(openDisputes.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("disputed"));

        CursorPage<ErrandOrder> byState = orders.findAdminPage(TENANT,
                new AdminFilter(ErrandOrderState.COMPLETED_AUTO.name(), null, null, null, null, T0, null, null, null),
                null, 10);
        assertThat(byState.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("completed"));

        CursorPage<ErrandOrder> blockedOnly = orders.findAdminPage(TENANT,
                new AdminFilter(null,ErrandAutoCompletionBlockReason.USER_DISPUTE.name(), null, null,
                        null, T0, null, null, null), null, 10);
        assertThat(blockedOnly.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("disputed"));
    }

    @Test
    @DisplayName("后台筛选：sourceKind 只取该来源的订单，直接发单（无来源）不命中")
    void adminPageFiltersBySourceKind() {
        PublicId secondhandOrderId = PublicId.random();
        ErrandOrder sourced = spoof(order("sourced", TENANT, ErrandOrderState.PAID, null,
                ErrandAutoCompletionBlockReason.NONE), Map.of("source",
                new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        secondhandOrderId, PublicId.random())));
        orders.put(sourced);
        // 直接发单：source 为 null（历史单与"自己填一张跑腿单"都是这个形状）
        orders.put(order("direct", TENANT, ErrandOrderState.PAID, null,
                ErrandAutoCompletionBlockReason.NONE));

        CursorPage<ErrandOrder> bySource = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0,
                        ErrandOrder.ErrandSource.SECONDHAND_ORDER, null, null), null, 10);
        assertThat(bySource.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("sourced"));

        // 反查面：给一张来源单 ID 就能捞出它叫过的跑腿单（后台交易详情用的就是这个查询）
        CursorPage<ErrandOrder> bySourceOrder = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, secondhandOrderId, null), null, 10);
        assertThat(bySourceOrder.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("sourced"));

        // NONE = 只看直接发单：与"不过滤"是两件不同的事（前者把二手来的那批排除掉）
        CursorPage<ErrandOrder> directOnly = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, "NONE", null, null), null, 10);
        assertThat(directOnly.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("direct"));

        // 不过滤时两类都在：来源是新增的投影，不是新的准入条件
        CursorPage<ErrandOrder> allStates = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, null, null), null, 10);
        assertThat(allStates.items()).extracting(ErrandOrder::orderId)
                .containsExactlyInAnyOrder(idOf("sourced"), idOf("direct"));
    }

    @Test
    @DisplayName("后台筛选：closeKind 只看这一种关法；不传关单方式时取消单与未取消单都在")
    void adminPageFiltersByCloseKind() {
        // 两张都是取消态，但一张是系统因来源退款关的、一张是用户自己关的——这正是客服要区分的那两类
        ErrandOrder bySourceRefund = spoof(order("source-refunded", TENANT, ErrandOrderState.CANCELLED, null,
                ErrandAutoCompletionBlockReason.NONE), Map.of(
                "closeKind", ErrandCloseKind.SOURCE_INVALIDATED,
                "source", new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        PublicId.random(), PublicId.random())));
        orders.put(bySourceRefund);
        orders.put(spoof(order("user-cancel", TENANT, ErrandOrderState.CANCELLED, null,
                ErrandAutoCompletionBlockReason.NONE),
                Map.of("closeKind", ErrandCloseKind.USER_CANCEL)));
        orders.put(order("still-running", TENANT, ErrandOrderState.PAID, null,
                ErrandAutoCompletionBlockReason.NONE));

        CursorPage<ErrandOrder> onlySourceRefund = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, null,
                        ErrandCloseKind.SOURCE_INVALIDATED.name()), null, 10);
        assertThat(onlySourceRefund.items()).extracting(ErrandOrder::orderId)
                .containsExactly(idOf("source-refunded"));

        // 关单方式是"取消态的一格"：带上它，未取消的单自然不命中（这是正确行为，不是漏单）
        CursorPage<ErrandOrder> onlyUserCancel = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, null,
                        ErrandCloseKind.USER_CANCEL.name()), null, 10);
        assertThat(onlyUserCancel.items()).extracting(ErrandOrder::orderId)
                .containsExactly(idOf("user-cancel"));

        CursorPage<ErrandOrder> noCloseKind = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, null, null), null, 10);
        assertThat(noCloseKind.items()).extracting(ErrandOrder::orderId)
                .containsExactlyInAnyOrder(idOf("source-refunded"), idOf("user-cancel"), idOf("still-running"));

        // NONE 是"这单还没被关"的哨兵：只看没关的单，取消单被排除（与"不传"是两件事）
        CursorPage<ErrandOrder> notClosed = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, null, T0, null, null, "NONE"), null, 10);
        assertThat(notClosed.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("still-running"));
    }

    // ------------------------------------------------------------------ 夹具
    private ErrandOrder blocked(String key, Instant deadline, ErrandAutoCompletionBlockReason reason) {
        return blocked(key, deadline, reason, TENANT);
    }

    private ErrandOrder blocked(String key, Instant deadline, ErrandAutoCompletionBlockReason reason,
                                long tenantId) {
        return order(key, tenantId, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, deadline, reason);
    }

    private ErrandOrder withOpenDispute(ErrandOrder source) {
        Map<String, Object> overrides = new HashMap<>();
        overrides.put("dispute", new ErrandOrder.Dispute(ErrandDisputeStatus.OPEN, "NOT_DELIVERED", "没收到货",
                PublicId.random(), T0, null, null));
        return spoof(source, overrides);
    }

    /** answer 型替身：按 accessor 名喂事实；{@code orderId} 按 key 稳定分配且毫秒递增（同刻截止单的排序确定性依赖它）。 */
    private ErrandOrder order(String key, long tenantId, ErrandOrderState state, Instant deadline,
                              ErrandAutoCompletionBlockReason reason) {
        PublicId id = ids.computeIfAbsent(key, ignored -> PublicId.random(
                T0.toEpochMilli() + ids.size(), new java.security.SecureRandom()));
        Map<String, Object> facts = baseFacts(key, id, tenantId, state, reason);
        facts.put("autoCompleteDeadlineAt", deadline);
        return asMock(facts);
    }

    /** 在既有替身的事实上覆写个别 accessor（answer 型 mock 直接按合并后的事实重造一份）。 */
    private ErrandOrder spoof(ErrandOrder source, Map<String, Object> overrides) {
        Map<String, Object> merged = baseFacts("spoofed", source.orderId(), source.tenantId(),
                source.orderState(), source.blockReason());
        merged.put("autoCompleteDeadlineAt", source.autoCompleteDeadlineAt());
        merged.putAll(overrides);
        return asMock(merged);
    }

    private static Map<String, Object> baseFacts(String key, PublicId id, long tenantId,
                                                 ErrandOrderState state,
                                                 ErrandAutoCompletionBlockReason reason) {
        Map<String, Object> facts = new HashMap<>();
        facts.put("orderId", id);
        facts.put("tenantId", tenantId);
        facts.put("orderNo", "E-TEST-" + key);
        facts.put("orderState", state);
        facts.put("completion", null);
        facts.put("blockReason", reason);
        facts.put("riskLevel", ErrandRiskLevel.LOW);
        facts.put("dispute", ErrandOrder.Dispute.none());
        facts.put("deliveredAt", null);
        facts.put("completedAt", null);
        facts.put("publisherId", PublicId.random());
        facts.put("riderId", null);
        facts.put("fee", Money.ofCnyMinor(2_000L));
        facts.put("closeKind", null);
        facts.put("createdAt", T0);
        facts.put("version", 3L);
        return facts;
    }

    private static ErrandOrder asMock(Map<String, Object> facts) {
        return mock(ErrandOrder.class, invocation -> {
            String accessor = invocation.getMethod().getName();
            return facts.containsKey(accessor) ? facts.get(accessor) : RETURNS_DEFAULTS.answer(invocation);
        });
    }

    private PublicId idOf(String key) {
        return ids.get(key);
    }
}
