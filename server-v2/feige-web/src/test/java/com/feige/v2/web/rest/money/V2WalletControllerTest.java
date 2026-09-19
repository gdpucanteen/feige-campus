package com.feige.v2.web.rest.money;

import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.CNY;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.ENTRY;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.SOURCE;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_B;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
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
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.application.WalletApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 钱包三条路由的交付面行为：happy path + 未认证 401 + 一条隔离/错误分支。
 *
 * <p>断言对象是<b>线上形状</b>：ID 一律是字符串、{@code tenantId} 不出现在钱包快照里（契约
 * {@code WalletAccount} 没有该字段）、契约必填但领域没有事实的字段必须<b>整个省略</b>
 * （{@code escrowHeldAmountMinor} / {@code pointsBalance} / {@code state}）。
 */
@DisplayName("钱包快照 / 充值下单 / 流水交付面")
class V2WalletControllerTest {

    private WalletApplicationService wallets;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wallets = mock(WalletApplicationService.class);
        mvc = V2MoneyEndpointHarness.mvc(new V2WalletController(wallets), V2MoneyEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ GET /api/v2/wallet

    @Test
    @DisplayName("GET /wallet：可用/冻结分位出数值，币种出字符串，领域没有的三个字段整体省略")
    void readsWalletSnapshot() throws Exception {
        when(wallets.walletOf(TENANT_A, STUDENT)).thenReturn(
                V2MoneyEndpointHarness.wallet(TENANT_A, WALLET, 8_888L, 1_200L));

        mvc.perform(get("/api/v2/wallet").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(WALLET.value()))
                .andExpect(jsonPath("$.currency").value(CNY))
                .andExpect(jsonPath("$.availableAmountMinor").value(8_888))
                .andExpect(jsonPath("$.frozenAmountMinor").value(1_200))
                .andExpect(jsonPath("$.updatedAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.ownerId").doesNotExist())
                .andExpect(jsonPath("$.escrowHeldAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.pointsBalance").doesNotExist())
                .andExpect(jsonPath("$.state").doesNotExist());
    }

    @Test
    @DisplayName("GET /wallet：账户由 token 的租户 + 用户定位，客户端无从指定别人的账户")
    void walletScopeComesFromTokenOnly() throws Exception {
        when(wallets.walletOf(anyLong(), any())).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("尚无钱包读模型"));

        mvc.perform(get("/api/v2/wallet").header("Authorization", "Bearer other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(wallets).walletOf(eq(TENANT_B), eq(STUDENT));
        verify(wallets, never()).walletInTenant(anyLong(), any());
    }

    @Test
    @DisplayName("GET /wallet 未认证 401：请求不进入 Controller")
    void walletRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/wallet"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    // ------------------------------------------------------------------ POST /api/v2/wallet/top-up

    @Test
    @DisplayName("POST /wallet/top-up：诚实 503——支付订单要求绑定商户号，而 money 没有商户号解析用例")
    void topUpFailsHonestlyOnMissingMerchant() throws Exception {
        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-a1b2")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"WECHAT\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("商户号")));

        // 补偿入账不得被当成充值：那等于让请求方决定"渠道是否真收到钱"。
        verify(wallets, never()).creditTopUp(any());
        verify(wallets, never()).openWalletAccount(anyLong(), any(), any());
    }

    @Test
    @DisplayName("POST /wallet/top-up：缺 Idempotency-Key 400、契约外字段 400、TIANQUE 与 clientBackUrl 503")
    void topUpGuardsRunBeforeTheCapabilityGap() throws Exception {
        String body = "{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"WECHAT\"}";
        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-c3d4")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"WECHAT\",\"schoolId\":7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-e5f6")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"ALIPAY\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-g7h8")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"cny\",\"channel\":\"WECHAT\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-i9j0")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"TIANQUE\"}"))
                .andExpect(status().isServiceUnavailable());

        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "topup-20260301-k1l2")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"WECHAT\","
                                + "\"clientBackUrl\":\"https://app.example/back\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("clientBackUrl")));

        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("POST /wallet/top-up 未认证 401：能力缺口的 503 不是匿名探测面")
    void topUpRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/wallet/top-up")
                        .header("Idempotency-Key", "topup-20260301-m3n4")
                        .contentType("application/json")
                        .content("{\"amountMinor\":5000,\"currency\":\"CNY\",\"channel\":\"WECHAT\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    // ------------------------------------------------------------------ GET /api/v2/wallet/ledger

    @Test
    @DisplayName("GET /wallet/ledger：只读 AVAILABLE 槽位，来源类型翻成契约归类，领域没有的字段省略")
    void readsStatement() throws Exception {
        when(wallets.statementOf(anyLong(), any(), any(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(entry(LedgerSourceType.TOP_UP, LedgerDirection.DEBIT, 5_000L, 5_000L),
                        entry(LedgerSourceType.PAYMENT_CAPTURE, LedgerDirection.CREDIT, 1_800L, 3_200L)),
                "CURSOR_2", true));

        mvc.perform(get("/api/v2/wallet/ledger").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].entryId").value(ENTRY.value()))
                .andExpect(jsonPath("$.items[0].category").value("TOP_UP"))
                .andExpect(jsonPath("$.items[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.items[0].amountMinor").value(5_000))
                .andExpect(jsonPath("$.items[0].balanceAfterMinor").value(5_000))
                .andExpect(jsonPath("$.items[0].currency").value(CNY))
                .andExpect(jsonPath("$.items[0].relatedId").value(SOURCE.value()))
                .andExpect(jsonPath("$.items[0].businessEventId").value("payment:" + SOURCE.value() + ":capture"))
                .andExpect(jsonPath("$.items[0].occurredAt").value("2026-03-01T00:00:30Z"))
                .andExpect(jsonPath("$.items[1].category").value("PAYMENT"))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_2"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.items[0].accountRole").doesNotExist())
                .andExpect(jsonPath("$.items[0].counterpartyLabel").doesNotExist())
                .andExpect(jsonPath("$.items[0].relatedType").doesNotExist())
                .andExpect(jsonPath("$.items[0].traceId").doesNotExist())
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.balanceSnapshotMinor").doesNotExist())
                .andExpect(jsonPath("$.currency").doesNotExist());

        // 槽位与账户都由服务端决定：客户端不传 accountId，也不能选 FROZEN。
        verify(wallets).statementOf(eq(TENANT_A), eq(STUDENT), eq(LedgerBalanceSlot.AVAILABLE), eq(Set.of()),
                isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /wallet/ledger?category=TOP_UP：只下推自己的来源集合，不放宽成不过滤")
    void filtersByCategory() throws Exception {
        when(wallets.statementOf(anyLong(), any(), any(), any(), any(), anyInt())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/wallet/ledger")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "PAYMENT")
                        .param("cursor", "CURSOR_1")
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<LedgerSourceType>> sources = ArgumentCaptor.forClass(Set.class);
        verify(wallets).statementOf(eq(TENANT_A), eq(STUDENT), eq(LedgerBalanceSlot.AVAILABLE), sources.capture(),
                eq("CURSOR_1"), eq(50));
        assertThat(sources.getValue()).containsExactly(LedgerSourceType.PAYMENT_CAPTURE);
    }

    @Test
    @DisplayName("GET /wallet/ledger?category=WITHDRAWAL 503：出款腿的来源是 SETTLEMENT，按 WITHDRAWAL 筛永远空")
    void refusesUnmappableCategory() throws Exception {
        mvc.perform(get("/api/v2/wallet/ledger")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "WITHDRAWAL"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        mvc.perform(get("/api/v2/wallet/ledger")
                        .header("Authorization", "Bearer student-token")
                        .param("category", "NOT_A_CATEGORY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(wallets);
    }

    @Test
    @DisplayName("GET /wallet/ledger?limit=101 400：契约上限 100，交付层不静默钳制")
    void oversizedPageFails() throws Exception {
        when(wallets.statementOf(anyLong(), any(), any(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("流水分页尺寸必须落在 1~100，收到 101"));

        mvc.perform(get("/api/v2/wallet/ledger")
                        .header("Authorization", "Bearer student-token")
                        .param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(wallets).statementOf(eq(TENANT_A), eq(STUDENT), eq(LedgerBalanceSlot.AVAILABLE), eq(Set.of()),
                isNull(), eq(101));
    }

    @Test
    @DisplayName("GET /wallet/ledger 未认证 401")
    void ledgerRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/wallet/ledger"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(wallets);
    }

    // ------------------------------------------------------------------ 造数

    private static LedgerEntry entry(LedgerSourceType sourceType, LedgerDirection direction, long amountMinor,
                                     long balanceAfterMinor) {
        return V2MoneyEndpointHarness.entry(TENANT_A, WALLET, sourceType, direction, amountMinor, balanceAfterMinor);
    }
}
