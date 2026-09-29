package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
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

        CursorPage<ErrandOrder> queue = orders.findRescueQueue(TENANT, null, null, 10);

        assertThat(queue.items()).extracting(ErrandOrder::orderId)
                .containsExactly(idOf("earlier"), idOf("later"), idOf("nodeadline"));

        CursorPage<ErrandOrder> filtered = orders.findRescueQueue(TENANT,
                ErrandAutoCompletionBlockReason.USER_DISPUTE.name(), null, 10);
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

        CursorPage<ErrandOrder> pageOne = orders.findRescueQueue(TENANT, null, null, 1);
        assertThat(pageOne.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("first"));
        assertThat(pageOne.hasMore()).isTrue();
        assertThat(pageOne.nextCursor())
                .isEqualTo(first.autoCompleteDeadlineAt().toEpochMilli() + "|" + first.orderId().value());

        CursorPage<ErrandOrder> pageTwo = orders.findRescueQueue(TENANT, null, pageOne.nextCursor(), 1);
        assertThat(pageTwo.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("second"));

        // 两条无截止单落在队尾（NULLS LAST），游标写成 n|<id> 仍能逐页推进、翻到最后一条自然收尾。
        CursorPage<ErrandOrder> pageThree = orders.findRescueQueue(TENANT, null, pageTwo.nextCursor(), 1);
        assertThat(pageThree.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("third"));
        assertThat(pageThree.nextCursor()).startsWith("n|");

        CursorPage<ErrandOrder> pageFour = orders.findRescueQueue(TENANT, null, pageThree.nextCursor(), 1);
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
                new AdminFilter(null, null, null, null, null, true, T0), null, 10);
        assertThat(pending.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("due-soon"));

        CursorPage<ErrandOrder> openDisputes = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, null, null, true, null, T0), null, 10);
        assertThat(openDisputes.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("disputed"));

        CursorPage<ErrandOrder> byState = orders.findAdminPage(TENANT,
                new AdminFilter(ErrandOrderState.COMPLETED_AUTO.name(), null, null, null, null, null, T0),
                null, 10);
        assertThat(byState.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("completed"));

        CursorPage<ErrandOrder> blockedOnly = orders.findAdminPage(TENANT,
                new AdminFilter(null, null, ErrandAutoCompletionBlockReason.USER_DISPUTE.name(), null, null,
                        null, T0), null, 10);
        assertThat(blockedOnly.items()).extracting(ErrandOrder::orderId).containsExactly(idOf("disputed"));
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
