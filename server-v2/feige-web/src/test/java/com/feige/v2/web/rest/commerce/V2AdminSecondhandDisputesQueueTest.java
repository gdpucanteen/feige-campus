package com.feige.v2.web.rest.commerce;

import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.CASE_ID;
import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.COUNTERPARTY;
import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.ORDER;
import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.T0;
import static com.feige.v2.web.rest.commerce.V2CommerceEndpointHarness.TENANT_A;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.port.DisputeQueueReadPort;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.admin.V2AdminSecondhandDisputeController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 管理端仲裁队列的资金态（V179 界面闸的数据来源）。
 *
 * <p>为什么这两条必须有用例：前端"期外置灰判退款"完全建立在这两格上——
 * {@code escrowReleased} 分不开"钱还在担保户"与"已解冻"，{@code payoutHoldUntil} 缺席也分不开
 * "未放款"与"窗口已关"。判错任何一个，前端就会把担保期内的正常退款也禁掉，或者反过来
 * 让运营点了才吃 409。所以这里直接钉 HTTP 形状：已放款 + 有到账期 ⇒ 两格都发；
 * 已放款 + 到账期已解冻（仓储回空表）⇒ 只发 {@code escrowReleased=true}，到账期整格缺席。
 */
@DisplayName("管理端二手仲裁队列：资金态两格")
class V2AdminSecondhandDisputesQueueTest {

    /** 只用于造 FILED 仲裁案的举证截止；数值与订单时限无关。 */
    private static final com.feige.v2.commerce.domain.support.OrderTimeoutPolicy TIMEOUTS =
            new com.feige.v2.commerce.domain.support.OrderTimeoutPolicy(Duration.ofHours(1),
                    Duration.ofHours(2), Duration.ofDays(3), Duration.ofHours(4), Duration.ofDays(7),
                    Duration.ofDays(3), Duration.ofHours(2), Duration.ofHours(4));

    private final DisputeQueueReadPort disputes = mock(DisputeQueueReadPort.class);
    private final TradeApplicationService trade = mock(TradeApplicationService.class);
    private final MockMvc mvc = V2CommerceEndpointHarness.mvc(
            new V2AdminSecondhandDisputeController(disputes, trade), V2CommerceEndpointHarness.tenants());

    @Test
    @DisplayName("已放款 + 到账期未到期：escrowReleased=true 且 payoutHoldUntil 送达")
    void queueCarriesArrivalWindowWhileHeld() throws Exception {
        SecondhandOrder order = V2CommerceEndpointHarness.disputedOrder(TradeEscrowState.RELEASED, filedCase());
        when(disputes.pageWithArbitrations(TENANT_A, null, 20))
                .thenReturn(new CursorPage<>(List.of(order), null, false));
        Instant until = T0.plus(Duration.ofDays(1));
        when(trade.payoutHoldUntilOf(eq(TENANT_A), any())).thenReturn(Map.of(ORDER, until));
        when(trade.refundCeilingOf(order)).thenReturn(com.feige.v2.kernel.money.Money.ofCnyMinor(12_800L));

        mvc.perform(get("/api/v2/admin/secondhand/disputes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].escrowReleased").value(true))
                .andExpect(jsonPath("$.items[0].payoutHoldUntil").exists());
        verify(trade).payoutHoldUntilOf(eq(TENANT_A), any());
    }

    @Test
    @DisplayName("已取货案件：队列同时给出实付与可退上限，运营判全额退款前就能看见差价")
    void queueCarriesPaidAmountAndRefundCeiling() throws Exception {
        SecondhandOrder order = V2CommerceEndpointHarness.disputedOrder(TradeEscrowState.HELD, filedCase());
        when(disputes.pageWithArbitrations(TENANT_A, null, 20))
                .thenReturn(new CursorPage<>(List.of(order), null, false));
        when(trade.payoutHoldUntilOf(eq(TENANT_A), any())).thenReturn(Map.of());
        // 实付 12800、已取货扣 500 运费 → 最多可退 12300
        when(trade.refundCeilingOf(order)).thenReturn(com.feige.v2.kernel.money.Money.ofCnyMinor(12_300L));

        mvc.perform(get("/api/v2/admin/secondhand/disputes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].paidAmountMinor").value(12_800))
                .andExpect(jsonPath("$.items[0].refundableCeilingMinor").value(12_300))
                // 金额与币种成对出场（契约门禁"金额一律 amountMinor + currency"）：币种取自订单实付的 Money 值对象
                .andExpect(jsonPath("$.items[0].currency").value("CNY"));
        verify(trade).refundCeilingOf(order);
    }

    @Test
    @DisplayName("已放款但到账期已解冻（仓储回空表）：只发 escrowReleased，到账期整格缺席")
    void queueOmitsArrivalWindowAfterRelease() throws Exception {
        SecondhandOrder order = V2CommerceEndpointHarness.disputedOrder(TradeEscrowState.RELEASED, filedCase());
        when(disputes.pageWithArbitrations(TENANT_A, null, 20))
                .thenReturn(new CursorPage<>(List.of(order), null, false));
        when(trade.payoutHoldUntilOf(eq(TENANT_A), any())).thenReturn(Map.of());
        when(trade.refundCeilingOf(order)).thenReturn(com.feige.v2.kernel.money.Money.ofCnyMinor(12_800L));

        mvc.perform(get("/api/v2/admin/secondhand/disputes")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].escrowReleased").value(true))
                .andExpect(jsonPath("$.items[0].payoutHoldUntil").doesNotExist());
    }

    private static ArbitrationCase filedCase() {
        return ArbitrationCase.file(CASE_ID, STUDENT, COUNTERPARTY, "商品与描述不符", T0, TIMEOUTS);
    }
}
