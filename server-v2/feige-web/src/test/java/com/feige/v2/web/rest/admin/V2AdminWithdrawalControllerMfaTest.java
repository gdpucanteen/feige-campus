package com.feige.v2.web.rest.admin;

import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.WechatPayerQueryService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1-05：提现资金裁决必须先过管理员二次因子，且 MFA 闸在资金动作之前——
 * 缺码/未绑定一律 403，钱包服务一次都不会被调用。
 */
class V2AdminWithdrawalControllerMfaTest {

    private static final PublicId WITHDRAWAL = PublicId.random();
    private static final PublicId ACCOUNT = PublicId.random();

    private WalletApplicationService wallets;
    private AdminMfaService adminMfa;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wallets = mock(WalletApplicationService.class);
        adminMfa = mock(AdminMfaService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminWithdrawalController(wallets,
                        V2AdminEndpointHarness.adminAudit(new V2AdminEndpointHarness.RecordingAudit()),
                        mock(WechatPayerQueryService.class), adminMfa),
                V2AdminEndpointHarness.tenants());
        SettlementRecord record = mock(SettlementRecord.class);
        when(record.settlementId()).thenReturn(WITHDRAWAL);
        when(record.payerAccountId()).thenReturn(ACCOUNT);
        when(record.amount()).thenReturn(Money.ofMinor(1_000, "CNY"));
        when(record.state()).thenReturn(SettlementRecord.State.PENDING);
        when(wallets.requireWithdrawalInTenant(eq(V2AdminEndpointHarness.TENANT_A), any())).thenReturn(record);
        when(wallets.completeWithdrawal(any(), any(), any())).thenReturn(
                new WalletApplicationService.WithdrawalResult(WITHDRAWAL, ACCOUNT, Money.ofMinor(1_000, "CNY"),
                        SettlementRecord.State.PENDING, false));
    }

    @Test
    @DisplayName("放款携带 X-MFA-Code：按 WITHDRAWAL_PAYOUT 过闸后才调用钱包")
    void payoutPassesMfaBeforeMoneyMovement() throws Exception {
        mvc.perform(post("/api/v2/admin/withdrawals/" + WITHDRAWAL + "/complete")
                        .header("Authorization", "Bearer admin-token")
                        .header("X-MFA-Code", "123456")
                        .contentType("application/json")
                        .content("{\"reason\":\"已核对银行回单\"}"))
                .andExpect(status().isOk());

        verify(adminMfa).requireSecondFactor(any(), any(),
                eq(HighRiskAction.WITHDRAWAL_PAYOUT), eq("123456"));
        verify(wallets).completeWithdrawal(eq(WITHDRAWAL), any(), any());
    }

    @Test
    @DisplayName("未绑定/缺码：403 AUTH_MFA_REQUIRED，钱包服务一次都不被调用")
    void missingMfaRejectsBeforeAnyMoneyMovement() throws Exception {
        doThrow(ErrorCode.AUTH_MFA_REQUIRED.of("管理员必须先绑定 MFA"))
                .when(adminMfa).requireSecondFactor(any(), any(), any(), isNull());

        mvc.perform(post("/api/v2/admin/withdrawals/" + WITHDRAWAL + "/complete")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"已核对银行回单\"}"))
                .andExpect(status().isForbidden());

        verify(wallets, never()).completeWithdrawal(any(), any(), any());
    }

    @Test
    @DisplayName("驳回同样过 MFA（WITHDRAWAL_REJECT），缺码时不解冻")
    void rejectRequiresMfa() throws Exception {
        doThrow(new V2Exception(ErrorCode.AUTH_MFA_REQUIRED, "缺码"))
                .when(adminMfa).requireSecondFactor(any(), any(), any(), isNull());

        mvc.perform(post("/api/v2/admin/withdrawals/" + WITHDRAWAL + "/reject")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"收款账户异常\"}"))
                .andExpect(status().isForbidden());

        verify(wallets, never()).rejectWithdrawal(any(), any(), any());
    }
}
