package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 资金流水交付面的三条钉子：角色闸（学生 403）、租户谓词来自令牌
 * （服务按令牌租户查询，sourceType/direction 只是筛选参数）、分页上限守卫。
 */
class V2AdminFundsControllerTest {

    private WalletApplicationService wallets;
    private com.feige.v2.money.application.ReconciliationApplicationService reconciliation;
    private com.feige.v2.money.application.RefundApplicationService refunds;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wallets = mock(WalletApplicationService.class);
        reconciliation = mock(com.feige.v2.money.application.ReconciliationApplicationService.class);
        refunds = mock(com.feige.v2.money.application.RefundApplicationService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminFundsController(wallets, reconciliation, refunds),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /admin/funds/ledger：按令牌租户查询，行上金额/方向/来源原样下发")
    void ledgerReadsTenantFromTokenAndMapsRows() throws Exception {
        when(wallets.tenantLedgerOf(eq(V2AdminEndpointHarness.TENANT_A), any(), any(), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(entry(LedgerSourceType.PAYMENT_CAPTURE,
                        LedgerDirection.CREDIT, 2500L)), null, false));

        mvc.perform(get("/api/v2/admin/funds/ledger")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sourceType").value("PAYMENT_CAPTURE"))
                .andExpect(jsonPath("$.items[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.items[0].amountMinor").value(2500))
                .andExpect(jsonPath("$.items[0].currency").value("CNY"))
                .andExpect(jsonPath("$.items[0].balanceAfterMinor").value(2500))
                .andExpect(jsonPath("$.items[0].businessEventId").value("payment:o1:capture"))
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(wallets).tenantLedgerOf(eq(V2AdminEndpointHarness.TENANT_A), any(), any(), any(), eq(20));
    }

    @Test
    @DisplayName("筛选参数服务端消费：sourceType/direction 传给应用服务；学生身份 403")
    void filtersGoServerSideAndStudentsAreRejected() throws Exception {
        when(wallets.tenantLedgerOf(org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/admin/funds/ledger")
                        .header("Authorization", "Bearer admin-token")
                        .param("sourceType", "WITHDRAWAL")
                        .param("direction", "DEBIT"))
                .andExpect(status().isOk());

        verify(wallets).tenantLedgerOf(eq(V2AdminEndpointHarness.TENANT_A),
                eq(java.util.Set.of(LedgerSourceType.WITHDRAWAL)), eq(LedgerDirection.DEBIT),
                isNull(), eq(20));

        // 学生令牌：资金面角色闸拒绝（细粒度键 finance.ledger 由拦截器管，这里钉粗闸）
        mvc.perform(get("/api/v2/admin/funds/ledger")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("分页上限守卫：limit 超过管理端上限即 400，不打穿服务")
    void limitIsBounded() throws Exception {
        mvc.perform(get("/api/v2/admin/funds/ledger")
                        .header("Authorization", "Bearer admin-token")
                        .param("limit", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /admin/funds/compensation-cases：租户来自令牌，状态筛选与游标透传，detail 原样下发")
    void compensationCasesAreTenantScoped() throws Exception {
        PublicId caseId = PublicId.random();
        var item = com.feige.v2.money.domain.reconciliation.CompensationCase.open(caseId,
                V2AdminEndpointHarness.TENANT_A,
                com.feige.v2.money.domain.reconciliation.CompensationKind.REFUND_RETRIES_EXHAUSTED,
                "refund", PublicId.random(), Money.ofCnyMinor(3500L), "渠道三次拒绝", PublicId.random(),
                "trace-c", V2AdminEndpointHarness.T0);
        when(reconciliation.listCasesInTenant(eq(V2AdminEndpointHarness.TENANT_A),
                eq(java.util.Set.of(com.feige.v2.money.domain.reconciliation.CompensationCase.State.OPEN)),
                isNull(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(item), null, false));

        mvc.perform(get("/api/v2/admin/funds/compensation-cases")
                        .header("Authorization", "Bearer admin-token")
                        .param("state", "OPEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(caseId.value()))
                .andExpect(jsonPath("$.items[0].kind").value("REFUND_RETRIES_EXHAUSTED"))
                .andExpect(jsonPath("$.items[0].detail").value("渠道三次拒绝"));

        verify(reconciliation).listCasesInTenant(eq(V2AdminEndpointHarness.TENANT_A),
                eq(java.util.Set.of(com.feige.v2.money.domain.reconciliation.CompensationCase.State.OPEN)),
                isNull(), eq(20));
    }

    @Test
    @DisplayName("POST /admin/funds/refunds/{id}/retry：先按令牌租户校验退款归属再重试")
    void retryRefundIsTenantScoped() throws Exception {
        PublicId refundId = PublicId.random();
        var refund = com.feige.v2.money.domain.payment.RefundOrder.restore(refundId,
                V2AdminEndpointHarness.TENANT_A, PublicId.random(), PublicId.random(),
                com.feige.v2.money.domain.payment.PaymentChannel.WECHAT, "M-1", Money.ofCnyMinor(100L),
                com.feige.v2.money.domain.payment.RefundState.PROCESSING, null, null, 1, null, "trace-r",
                V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0, 1L);
        when(refunds.findForTenant(V2AdminEndpointHarness.TENANT_A, refundId)).thenReturn(refund);

        mvc.perform(post("/api/v2/admin/funds/refunds/" + refundId.value() + "/retry")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNoContent());

        verify(refunds).findForTenant(V2AdminEndpointHarness.TENANT_A, refundId);
        verify(refunds).retryRefund(refundId, V2AdminEndpointHarness.ADMIN);
    }

    private static LedgerEntry entry(LedgerSourceType source, LedgerDirection direction, long minor) {
        return new LedgerEntry(PublicId.random(), "payment:o1:capture", 1,
                V2AdminEndpointHarness.TENANT_A, PublicId.random(), direction,
                com.feige.v2.money.domain.ledger.LedgerBalanceSlot.AVAILABLE,
                Money.ofMinor(minor, "CNY"), Money.ofMinor(minor, "CNY"), source,
                PublicId.random(), V2AdminEndpointHarness.T0, null, null);
    }
}
