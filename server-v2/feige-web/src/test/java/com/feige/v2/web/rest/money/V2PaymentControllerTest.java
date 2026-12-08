package com.feige.v2.web.rest.money;

import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.CNY;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.ORDER;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.OTHER_SCHOOL_STUDENT;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.REFUND;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.money.V2MoneyEndpointHarness.TENANT_B;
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
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 支付订单与退款五条路由的交付面行为：happy path + 未认证 401 + 一条隔离/错误分支。
 *
 * <p>重点盯两件事：
 * <ul>
 *   <li><b>越权与不存在同答 404</b>：公开读取都停在 {@code findForOwner} 上，
 *       控制器不得改走 {@code requireOrder} 之类不收敛租户的入口（有 {@code never()} 把关）；</li>
 *   <li><b>线上字段类型</b>：{@code tenantId} 是十进制字符串（{@code "101"}），ID 是 UUID 字符串；
 *       契约必填但领域没有事实的 {@code bizType} / {@code bizId} / {@code paidAmountMinor} /
 *       {@code channelTradeNo} 必须<b>整个省略</b>。</li>
 * </ul>
 */
@DisplayName("支付订单 / 退款交付面")
class V2PaymentControllerTest {

    private PaymentApplicationService payments;
    private RefundApplicationService refunds;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        payments = mock(PaymentApplicationService.class);
        refunds = mock(RefundApplicationService.class);
        mvc = V2MoneyEndpointHarness.mvc(new V2PaymentController(payments, refunds),
                V2MoneyEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ GET /api/v2/payments

    @Test
    @DisplayName("GET /payments：tenantId 出字符串、状态按派生口径、领域没有的四个字段整体省略")
    void listsPayments() throws Exception {
        when(payments.listForUser(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(V2MoneyEndpointHarness.order(TENANT_A, PaymentState.REFUNDED_PARTIAL, 6_600L, 1_200L)),
                "CURSOR_2", true));

        mvc.perform(get("/api/v2/payments").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ORDER.value()))
                .andExpect(jsonPath("$.items[0].amountMinor").value(6_600))
                .andExpect(jsonPath("$.items[0].refundedAmountMinor").value(1_200))
                .andExpect(jsonPath("$.items[0].currency").value(CNY))
                .andExpect(jsonPath("$.items[0].channel").value("WECHAT"))
                .andExpect(jsonPath("$.items[0].status").value("PARTIAL_REFUNDED"))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[0].paidAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[0].expiresAt").value("2026-03-01T00:30:00Z"))
                .andExpect(jsonPath("$.items[0].bizType").value("WALLET_TOP_UP"))
                .andExpect(jsonPath("$.items[0].bizId").doesNotExist())
                .andExpect(jsonPath("$.items[0].paidAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.items[0].channelTradeNo").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_2"))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(payments).listForUser(eq(TENANT_A), eq(STUDENT), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /payments：备用渠道在契约里没有枚举位，折叠成 WECHAT（少披露而非错披露）")
    void foldsFallbackChannel() throws Exception {
        when(payments.listForUser(anyLong(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(V2MoneyEndpointHarness.order(TENANT_A, PaymentChannel.WECHAT_FALLBACK, PaymentState.CREATED,
                        300L, 0L)), null, false));

        mvc.perform(get("/api/v2/payments").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].channel").value("WECHAT"))
                // 契约的 PaymentStatus 里 CREATED 与 PAYING 并列，领域把两态都归入 PAYING。
                .andExpect(jsonPath("$.items[0].status").value("PAYING"))
                .andExpect(jsonPath("$.items[0].paidAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /payments?status=PAID：状态是展示派生值，按它做谓词会返回错集 → 503")
    void refusesStatusFilter() throws Exception {
        mvc.perform(get("/api/v2/payments")
                        .header("Authorization", "Bearer student-token")
                        .param("status", "PAID"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(payments, refunds);
    }

    @Test
    @DisplayName("GET /payments 未认证 401")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/payments"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(payments, refunds);
    }

    // ------------------------------------------------------------------ GET /api/v2/payments/{id}

    @Test
    @DisplayName("GET /payments/{id}：读的是本租户那一份订单")
    void readsPaymentDetail() throws Exception {
        when(payments.findForOwner(TENANT_A, STUDENT, ORDER))
                .thenReturn(V2MoneyEndpointHarness.order(TENANT_A, PaymentState.PAID, 2_500L, 0L));

        mvc.perform(get("/api/v2/payments/" + ORDER.value()).header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ORDER.value()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.tenantId").value("101"));
    }

    @Test
    @DisplayName("GET /payments/{id} 同校其他学生不得读取订单")
    void sameSchoolOtherStudentCannotReadPayment() throws Exception {
        when(payments.findForOwner(TENANT_A, OTHER_SCHOOL_STUDENT, ORDER))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + ORDER));

        mvc.perform(get("/api/v2/payments/" + ORDER.value())
                        .header("Authorization", "Bearer same-school-other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /payments/{id} 他校订单：只按当前租户查，跨租户与不存在同答 404")
    void foreignOrderLooksMissing() throws Exception {
        when(payments.findForOwner(eq(TENANT_B), eq(OTHER_SCHOOL_STUDENT), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + ORDER));

        mvc.perform(get("/api/v2/payments/" + ORDER.value()).header("Authorization", "Bearer other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // 收敛必须发生在用例里：控制器不得改用不收敛归属的 requireOrder。
        verify(payments).findForOwner(TENANT_B, OTHER_SCHOOL_STUDENT, ORDER);
        verify(payments, never()).requireOrder(any());
    }

    @Test
    @DisplayName("GET /payments/{id} 非法 ID → 400，不打进领域")
    void malformedPaymentIdIsRejected() throws Exception {
        mvc.perform(get("/api/v2/payments/not-a-uuid").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(payments, refunds);
    }

    @Test
    @DisplayName("GET /payments/{id} 未认证 401")
    void detailRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/payments/" + ORDER.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(payments, refunds);
    }

    @Test
    @DisplayName("GET /payments/{id}/refunds/latest：冷启动恢复该支付单最近一笔本人退款")
    void readsLatestRefundForPayment() throws Exception {
        when(refunds.findLatestForOwner(TENANT_A, STUDENT, ORDER))
                .thenReturn(Optional.of(V2MoneyEndpointHarness.refund(TENANT_A, RefundState.PROCESSING, 500L)));

        mvc.perform(get("/api/v2/payments/" + ORDER.value() + "/refunds/latest")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(REFUND.value()))
                .andExpect(jsonPath("$.paymentId").value(ORDER.value()))
                .andExpect(jsonPath("$.status").value("PROCESSING"));

        verify(refunds).findLatestForOwner(TENANT_A, STUDENT, ORDER);
        verify(refunds, never()).refundsOfOrder(any());
    }

    @Test
    @DisplayName("GET /payments/{id}/refunds/latest：没有退款返回 204，不把无退款误报成 404")
    void latestRefundAbsentIsNoContent() throws Exception {
        when(refunds.findLatestForOwner(TENANT_A, STUDENT, ORDER)).thenReturn(Optional.empty());

        mvc.perform(get("/api/v2/payments/" + ORDER.value() + "/refunds/latest")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("GET /payments/{id}/refunds/latest：同校他人仍由用例统一收敛为 404")
    void latestRefundCannotBeReadByAnotherStudent() throws Exception {
        when(refunds.findLatestForOwner(TENANT_A, OTHER_SCHOOL_STUDENT, ORDER))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + ORDER));

        mvc.perform(get("/api/v2/payments/" + ORDER.value() + "/refunds/latest")
                        .header("Authorization", "Bearer same-school-other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ POST /api/v2/payments/{id}/refund

    @Test
    @DisplayName("POST /payments/{id}/refund 202：入账资金来源交给领域回退到订单入账账户，响应回读退款单")
    void createsRefund() throws Exception {
        when(payments.findForOwner(TENANT_A, STUDENT, ORDER))
                .thenReturn(V2MoneyEndpointHarness.order(TENANT_A, PaymentState.PAID, 6_000L, 0L));
        when(refunds.initiateRefundForOwner(any())).thenReturn(new RefundApplicationService.RefundResult(REFUND, ORDER,
                RefundState.REQUESTED, V2MoneyEndpointHarness.cny(1_000L), false, null, null));
        when(refunds.findForOwner(TENANT_A, STUDENT, REFUND))
                .thenReturn(V2MoneyEndpointHarness.refund(TENANT_A, RefundState.REQUESTED, 1_000L));

        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "refund-20260301-a1b2")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(REFUND.value()))
                .andExpect(jsonPath("$.paymentId").value(ORDER.value()))
                .andExpect(jsonPath("$.refundAmountMinor").value(1_000))
                .andExpect(jsonPath("$.currency").value(CNY))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.updatedAt").value("2026-03-01T00:01:30Z"))
                .andExpect(jsonPath("$.channelRefundNo").doesNotExist())
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                // 退款单的 reason 只进审计事实，settledAt 领域没有单独保留 → 省略
                .andExpect(jsonPath("$.reason").doesNotExist())
                .andExpect(jsonPath("$.settledAt").doesNotExist())
                .andExpect(jsonPath("$.failureReason").doesNotExist());

        ArgumentCaptor<RefundApplicationService.InitiateRefundCommand> cmd =
                ArgumentCaptor.forClass(RefundApplicationService.InitiateRefundCommand.class);
        verify(refunds).initiateRefundForOwner(cmd.capture());
        assertThat(cmd.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(cmd.getValue().paymentOrderId()).isEqualTo(ORDER);
        assertThat(cmd.getValue().requestedBy()).isEqualTo(STUDENT);
        assertThat(cmd.getValue().fundingAccountId()).isNull();
        assertThat(cmd.getValue().amount().minor()).isEqualTo(1_000L);
        assertThat(cmd.getValue().amount().currency()).isEqualTo(CNY);
        assertThat(cmd.getValue().reason()).isEqualTo("七天无理由");
        assertThat(cmd.getValue().idempotencyKey()).isNotNull();
        assertThat(cmd.getValue().traceId()).isNotBlank();
    }

    @Test
    @DisplayName("POST /payments/{id}/refund 他校订单：停在 404，退款用例根本不被调用")
    void foreignOrderCannotBeRefunded() throws Exception {
        when(payments.findForOwner(eq(TENANT_B), eq(OTHER_SCHOOL_STUDENT), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + ORDER));

        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer other-token")
                        .header("Idempotency-Key", "refund-20260301-c3d4")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verifyNoInteractions(refunds);
    }

    @Test
    @DisplayName("POST /payments/{id}/refund 同校其他学生不得发起退款")
    void sameSchoolOtherStudentCannotRefund() throws Exception {
        when(payments.findForOwner(TENANT_A, OTHER_SCHOOL_STUDENT, ORDER))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + ORDER));

        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer same-school-other-token")
                        .header("Idempotency-Key", "refund-20260301-same-school")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verifyNoInteractions(refunds);
    }

    @Test
    @DisplayName("POST /payments/{id}/refund：缺幂等键 400、operatorNote 503、reason 过短 400")
    void refundGuards() throws Exception {
        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "refund-20260301-e5f6")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\","
                                + "\"operatorNote\":\"客服工单 123\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));

        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "refund-20260301-g7h8")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"短\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(payments, refunds);
    }

    @Test
    @DisplayName("POST /payments/{id}/refund 未认证 401")
    void refundRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/payments/" + ORDER.value() + "/refund")
                        .header("Idempotency-Key", "refund-20260301-i9j0")
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1000,\"currency\":\"CNY\",\"reason\":\"七天无理由\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(payments, refunds);
    }

    // ------------------------------------------------------------------ GET /api/v2/refunds/{id}

    @Test
    @DisplayName("GET /refunds/{id}：成功态退款单出渠道退款号")
    void readsRefund() throws Exception {
        when(refunds.findForOwner(TENANT_A, STUDENT, REFUND))
                .thenReturn(V2MoneyEndpointHarness.refund(TENANT_A, RefundState.SUCCEEDED, 1_000L));

        mvc.perform(get("/api/v2/refunds/" + REFUND.value()).header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(REFUND.value()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.channelRefundNo").value("CH-RF-1"))
                .andExpect(jsonPath("$.refundAmountMinor").value(1_000));
    }

    @Test
    @DisplayName("GET /refunds/{id} 同校其他学生不得读取退款单")
    void sameSchoolOtherStudentCannotReadRefund() throws Exception {
        when(refunds.findForOwner(TENANT_A, OTHER_SCHOOL_STUDENT, REFUND))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + REFUND));

        mvc.perform(get("/api/v2/refunds/" + REFUND.value())
                        .header("Authorization", "Bearer same-school-other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /refunds/{id} 他校退款单：404，且不读订单侧不收敛租户的入口")
    void foreignRefundLooksMissing() throws Exception {
        when(refunds.findForOwner(eq(TENANT_B), eq(OTHER_SCHOOL_STUDENT), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + REFUND));

        mvc.perform(get("/api/v2/refunds/" + REFUND.value()).header("Authorization", "Bearer other-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(refunds).findForOwner(TENANT_B, OTHER_SCHOOL_STUDENT, REFUND);
        verify(refunds, never()).requireRefund(any());
    }

    @Test
    @DisplayName("GET /refunds/{id} 未认证 401")
    void refundDetailRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/refunds/" + REFUND.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(payments, refunds);
    }

    // ------------------------------------------------------------------ 造数

}
