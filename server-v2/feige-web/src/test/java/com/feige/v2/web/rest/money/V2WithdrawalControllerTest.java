package com.feige.v2.web.rest.money;

import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.CNY;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_B;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.WALLET;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.WITHDRAWAL;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/** Contract tests for withdrawal history and detail reads. */
@DisplayName("Withdrawal history and detail")
class V2WithdrawalControllerTest {

    private WalletApplicationService wallets;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wallets = mock(WalletApplicationService.class);
        mvc = V2MoneyEndpointHarness.mvc(new V2WithdrawalController(wallets), V2MoneyEndpointHarness.tenants());
    }

    @Test
    @DisplayName("lists withdrawal history for the authenticated tenant and user")
    void listsWithdrawals() throws Exception {
        when(wallets.listWithdrawals(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.SETTLED,
                        1_200L),
                        V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.REVERSED,
                                800L)),
                null, false));

        mvc.perform(get("/api/v2/withdrawals").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(WITHDRAWAL.value()))
                .andExpect(jsonPath("$.items[0].amountMinor").value(1_200))
                .andExpect(jsonPath("$.items[0].currency").value(CNY))
                .andExpect(jsonPath("$.items[0].status").value("PAID"))
                .andExpect(jsonPath("$.items[0].paidAt").value("2026-03-01T01:00:00Z"))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[1].status").value("FAILED"))
                .andExpect(jsonPath("$.items[1].paidAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].channel").doesNotExist())
                .andExpect(jsonPath("$.items[0].feeAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.items[0].netAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.items[0].reviewNote").doesNotExist())
                .andExpect(jsonPath("$.items[0].reviewerId").doesNotExist())
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(wallets).listWithdrawals(TENANT_A, STUDENT, null, 20);
    }

    @Test
    @DisplayName("filters paid withdrawals")
    void filtersPaidWithdrawals() throws Exception {
        when(wallets.listWithdrawals(anyLong(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET,
                                SettlementRecord.State.SETTLED, 1_200L)), null, false));
        mvc.perform(get("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .param("status", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("PAID"))
                .andExpect(jsonPath("$.hasMore").value(false));
        verify(wallets).listWithdrawals(TENANT_A, STUDENT, null, 20,
                Set.of(SettlementRecord.State.SETTLED));
    }

    @Test
    @DisplayName("filters failed and reversed withdrawals")
    void filtersFailedWithdrawals() throws Exception {
        when(wallets.listWithdrawals(anyLong(), any(), any(), anyInt(), any()))
                .thenReturn(new CursorPage<>(List.of(
                        V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET,
                                SettlementRecord.State.REVERSED, 800L)), null, false));
        mvc.perform(get("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("FAILED"));
        verify(wallets).listWithdrawals(TENANT_A, STUDENT, null, 20,
                Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED));

        mvc.perform(get("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .param("status", "APPROVED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("requires authentication for list")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/withdrawals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("reads a withdrawal for the authenticated owner")
    void readsWithdrawal() throws Exception {
        when(wallets.findWithdrawalForOwner(TENANT_A, STUDENT, WITHDRAWAL)).thenReturn(
                V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.PENDING, 1_500L));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(WITHDRAWAL.value()))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.amountMinor").value(1_500));
    }

    @Test
    @DisplayName("does not disclose a withdrawal from another tenant")
    void foreignWithdrawalLooksMissing() throws Exception {
        when(wallets.findWithdrawalForOwner(eq(TENANT_B), eq(V2MoneyEndpointHarness.OTHER_SCHOOL_STUDENT), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("withdrawal not found: " + WITHDRAWAL));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(wallets).findWithdrawalForOwner(TENANT_B, V2MoneyEndpointHarness.OTHER_SCHOOL_STUDENT, WITHDRAWAL);
    }

    @Test
    @DisplayName("guards invalid detail ids, list limits, and missing authentication")
    void withdrawalDetailAndListGuards() throws Exception {
        mvc.perform(get("/api/v2/withdrawals/not-a-uuid").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        when(wallets.listWithdrawals(anyLong(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("withdrawal page limit must be between 1 and 100"));
        mvc.perform(get("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(wallets).listWithdrawals(eq(TENANT_A), eq(STUDENT), isNull(), eq(101));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    @Test
    @DisplayName("POST /withdrawals：缺 Idempotency-Key 是 400，不触碰领域服务")
    void postRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"amountMinor\":1000,\"currency\":\"CNY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("POST /withdrawals：未接通出款轨道时 fail-closed 503，绝不冻结余额")
    void postIsFailClosedWhenPayoutRailMissing() throws Exception {
        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "wd-20261028-a1b2")
                        .contentType("application/json")
                        .content("{\"amountMinor\":1000,\"currency\":\"CNY\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        // 关键：在冻结/建单之前拒绝——领域服务零交互
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("POST /withdrawals：金额低于 1 元是 400")
    void postRejectsSubMinAmount() throws Exception {
        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "wd-20261028-c3d4")
                        .contentType("application/json")
                        .content("{\"amountMinor\":50,\"currency\":\"CNY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("FAILED 单把领域 failureReason 回显为 reviewNote（驳回原因）")
    void failedRecordExposesReviewNote() throws Exception {
        when(wallets.findWithdrawalForOwner(TENANT_A, STUDENT, WITHDRAWAL)).thenReturn(
                V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.FAILED, 800L));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.reviewNote").value("渠道拒绝出款"));
    }

    @Test
    @DisplayName("capability：出款轨道未装配时 enabled=false + 机器可读原因（前端据此前置禁用）")
    void capabilityDisabledWithoutPayoutGateway() throws Exception {
        when(wallets.payoutGatewayConfigured()).thenReturn(false);

        mvc.perform(get("/api/v2/withdrawals/capability")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.reason").value("SELF_WITHDRAWAL_PAYOUT_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("capability：出款轨道已装配时 enabled=true，reason 缺席")
    void capabilityEnabledWithoutReason() throws Exception {
        when(wallets.payoutGatewayConfigured()).thenReturn(true);

        mvc.perform(get("/api/v2/withdrawals/capability")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.reason").doesNotExist());
    }
}
