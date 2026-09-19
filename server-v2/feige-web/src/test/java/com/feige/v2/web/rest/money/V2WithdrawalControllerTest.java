package com.feige.v2.web.rest.money;

import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.CNY;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_B;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.WALLET;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.WITHDRAWAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 提现三条路由的交付面行为：happy path + 未认证 401 + 一条隔离/错误分支。
 *
 * <p>本类断言的是"交付层不做资金判定"：余额够不够、能不能出款都由用例裁决（{@code 409
 * WITHDRAW_INSUFFICIENT_BALANCE} 直接透传），控制器只在进领域前挡掉缺幂等键与非法 ID。
 * 契约必填但领域没有事实的 {@code channel} / {@code feeAmountMinor} / {@code netAmountMinor} /
 * {@code reviewNote} / {@code reviewerId} 一律省略——尤其是 {@code reviewerId}：
 * 结算记录的 {@code operatorId} 是<b>申请人</b>，把它当审核人回显就是凭空造事实。
 */
@DisplayName("提现申请 / 列表 / 详情交付面")
class V2WithdrawalControllerTest {

    private static final String BODY = "{\"amountMinor\":1500,\"currency\":\"CNY\","
            + "\"channel\":\"WECHAT_CHANGE\"}";

    private WalletApplicationService wallets;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wallets = mock(WalletApplicationService.class);
        mvc = V2MoneyEndpointHarness.mvc(new V2WithdrawalController(wallets), V2MoneyEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ GET /api/v2/withdrawals

    @Test
    @DisplayName("GET /withdrawals：按 token 的租户 + 用户收敛，出款后被红冲同样落 FAILED")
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
    @DisplayName("GET /withdrawals?status=PAID：契约多一档 APPROVED 且结算查询没有状态谓词 → 503")
    void refusesStatusFilter() throws Exception {
        mvc.perform(get("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .param("status", "PAID"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("GET /withdrawals 未认证 401")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/withdrawals"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    // ------------------------------------------------------------------ POST /api/v2/withdrawals

    @Test
    @DisplayName("POST /withdrawals 201：账户由租户+用户解析，余额判定留在用例，响应回读结算记录")
    void createsWithdrawal() throws Exception {
        when(wallets.findWalletAccount(TENANT_A, STUDENT))
                .thenReturn(Optional.of(V2MoneyEndpointHarness.walletAccount(TENANT_A, WALLET)));
        when(wallets.requestWithdrawal(anyLong(), any(), any(), any(), any(), any()))
                .thenReturn(new WalletApplicationService.WithdrawalResult(WITHDRAWAL, WALLET,
                        V2MoneyEndpointHarness.cny(1_500L), SettlementRecord.State.PENDING, false));
        when(wallets.findWithdrawalForTenant(TENANT_A, WITHDRAWAL)).thenReturn(
                V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.PENDING, 1_500L));

        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "withdraw-20260301-a1b2")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(WITHDRAWAL.value()))
                .andExpect(jsonPath("$.amountMinor").value(1_500))
                .andExpect(jsonPath("$.currency").value(CNY))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.paidAt").doesNotExist())
                .andExpect(jsonPath("$.channel").doesNotExist());

        ArgumentCaptor<Money> amount = ArgumentCaptor.forClass(Money.class);
        verify(wallets).requestWithdrawal(eq(TENANT_A), eq(WALLET), amount.capture(), any(IdempotencyKey.class),
                eq(STUDENT), anyString());
        assertThat(amount.getValue().minor()).isEqualTo(1_500L);
        assertThat(amount.getValue().currency()).isEqualTo(CNY);
        // 交付层不查余额：够不够由账本余额链裁决。
        verify(wallets, never()).walletOf(anyLong(), any());
    }

    @Test
    @DisplayName("POST /withdrawals：缺幂等键 400、accountRef 503、契约外字段 400")
    void createGuards() throws Exception {
        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "withdraw-20260301-c3d4")
                        .contentType("application/json")
                        .content("{\"amountMinor\":1500,\"currency\":\"CNY\",\"channel\":\"WECHAT_CHANGE\","
                                + "\"accountRef\":\"card-9527\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));

        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "withdraw-20260301-e5f6")
                        .contentType("application/json")
                        .content("{\"amountMinor\":1500,\"currency\":\"CNY\",\"channel\":\"WECHAT_CHANGE\","
                                + "\"walletAccountId\":\"" + WALLET.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("POST /withdrawals：本租户尚无钱包账户 → 404，且不在写路径上开空账户")
    void missingWalletAccountIsNotFound() throws Exception {
        when(wallets.findWalletAccount(TENANT_A, STUDENT)).thenReturn(Optional.empty());

        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "withdraw-20260301-g7h8")
                        .contentType("application/json").content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(wallets, never()).openWalletAccount(anyLong(), any(), any());
        verify(wallets, never()).requestWithdrawal(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("POST /withdrawals：余额不足由用例给 409，交付层不预查也不改写")
    void insufficientBalancePassesThrough() throws Exception {
        when(wallets.findWalletAccount(TENANT_A, STUDENT))
                .thenReturn(Optional.of(V2MoneyEndpointHarness.walletAccount(TENANT_A, WALLET)));
        when(wallets.requestWithdrawal(anyLong(), any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE.of("可提现余额不足"));

        mvc.perform(post("/api/v2/withdrawals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "withdraw-20260301-i9j0")
                        .contentType("application/json").content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAW_INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName("POST /withdrawals 未认证 401")
    void createRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/withdrawals")
                        .header("Idempotency-Key", "withdraw-20260301-k1l2")
                        .contentType("application/json").content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    // ------------------------------------------------------------------ GET /api/v2/withdrawals/{id}

    @Test
    @DisplayName("GET /withdrawals/{id}：按当前租户读")
    void readsWithdrawal() throws Exception {
        when(wallets.findWithdrawalForTenant(TENANT_A, WITHDRAWAL)).thenReturn(
                V2MoneyEndpointHarness.withdrawalRecord(TENANT_A, WALLET, SettlementRecord.State.PENDING, 1_500L));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(WITHDRAWAL.value()))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.amountMinor").value(1_500));
    }

    @Test
    @DisplayName("GET /withdrawals/{id} 他校提现单：404，且不读不收敛租户的结算入口")
    void foreignWithdrawalLooksMissing() throws Exception {
        when(wallets.findWithdrawalForTenant(eq(TENANT_B), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("提现单不存在: " + WITHDRAWAL));

        mvc.perform(get("/api/v2/withdrawals/" + WITHDRAWAL.value())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(wallets).findWithdrawalForTenant(TENANT_B, WITHDRAWAL);
    }

    @Test
    @DisplayName("GET /withdrawals/{id}：非法 ID 400、分页越界 400 由用例裁决、未认证 401")
    void withdrawalDetailAndListGuards() throws Exception {
        mvc.perform(get("/api/v2/withdrawals/not-a-uuid").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        when(wallets.listWithdrawals(anyLong(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("提现单分页尺寸必须落在 1~100，收到 101"));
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
}
