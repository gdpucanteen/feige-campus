package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.web.controller.PaymentController.CreatePaymentRequest;
import com.feige.web.controller.PaymentController.RefundRequest;
import com.feige.web.controller.PaymentController.RefundNotification;
import com.feige.web.controller.PaymentController.RefundAmount;
import com.feige.web.controller.PaymentController.TransferNotification;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.PrintWriter;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T2.2: PaymentController 虚拟支付通道路由集成测试
 *
 * 验证:
 * 1. 虚拟商品（vip/ai_token/admire）自动路由到 createVirtualPayment
 * 2. 实物商品（secondhand/errand/party）走普通 createPayment
 * 3. 天阙渠道降级时实物商品仍走正确通道
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("T2.2: PaymentController 虚拟支付通道路由")
class PaymentControllerTest {

    @Mock private PaymentService paymentService;
    @Mock private DynamicPayConfigManager dynamicPayConfigManager;
    @Mock private PayCallbackHelper payCallbackHelper;
    @Mock private VirtualPaymentComplianceService virtualPaymentComplianceService;

    @InjectMocks private PaymentController paymentController;

    private HttpServletRequest createMockRequest(String userId) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(userId);
        return request;
    }

    private CreatePaymentRequest createRequest(String bizType, String bizId, BigDecimal amount) {
        CreatePaymentRequest req = new CreatePaymentRequest();
        req.setAppId("wx_test_app");
        req.setBizType(bizType);
        req.setBizId(bizId);
        req.setAmount(amount);
        req.setDescription("测试支付");
        return req;
    }

    // ==================== 虚拟商品路由测试 ====================

    @Test
    @DisplayName("ADMIRE(赞赏)路由到虚拟支付通道")
    void admire_routesToVirtualPayment() {
        when(virtualPaymentComplianceService.isVirtual("admire")).thenReturn(true);
        PaymentService.VirtualPaymentResult virtualResult = new PaymentService.VirtualPaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=x", "order001",
                "virtual", 100, "ADMIRE");
        when(paymentService.createVirtualPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(virtualResult);

        CreatePaymentRequest req = createRequest("ADMIRE", "target123", new BigDecimal("10"));
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user001"));

        assertNotNull(result);
        verify(paymentService, times(1)).createVirtualPayment(
                "wx_test_app", "user001", "ADMIRE", "target123",
                new BigDecimal("10"), "测试支付");
        verify(paymentService, never()).createPayment(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("VIP路由到虚拟支付通道")
    void vip_routesToVirtualPayment() {
        when(virtualPaymentComplianceService.isVirtual("vip")).thenReturn(true);
        PaymentService.VirtualPaymentResult virtualResult = new PaymentService.VirtualPaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=y", "order002",
                "virtual", 1500, "VIP");
        when(paymentService.createVirtualPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(virtualResult);

        CreatePaymentRequest req = createRequest("VIP", "vip_month_1", new BigDecimal("150"));
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user002"));

        assertNotNull(result);
        verify(paymentService, times(1)).createVirtualPayment(
                "wx_test_app", "user002", "VIP", "vip_month_1",
                new BigDecimal("150"), "测试支付");
        verify(paymentService, never()).createPayment(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("AI_TOKEN路由到虚拟支付通道")
    void aiToken_routesToVirtualPayment() {
        when(virtualPaymentComplianceService.isVirtual("ai_token")).thenReturn(true);
        PaymentService.VirtualPaymentResult virtualResult = new PaymentService.VirtualPaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=z", "order003",
                "virtual", 50, "AI_TOKEN");
        when(paymentService.createVirtualPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(virtualResult);

        CreatePaymentRequest req = createRequest("AI_TOKEN", null, new BigDecimal("5"));
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user003"));

        assertNotNull(result);
        verify(paymentService, times(1)).createVirtualPayment(
                "wx_test_app", "user003", "AI_TOKEN", null,
                new BigDecimal("5"), "测试支付");
        verify(paymentService, never()).createPayment(any(), any(), any(), any(), any(), any());
    }

    // ==================== 实物商品路由测试 ====================

    @Test
    @DisplayName("SECONDHAND走普通微信支付(非天阙)")
    void secondhand_routesToWeChatPayment() {
        when(virtualPaymentComplianceService.isVirtual("secondhand")).thenReturn(false);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");
        PaymentService.PaymentResult normalResult = new PaymentService.PaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=s", "order004");
        when(paymentService.createPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(normalResult);

        CreatePaymentRequest req = createRequest("SECONDHAND", "item456", null);
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user004"));

        assertNotNull(result);
        verify(paymentService, times(1)).createPayment(
                "wx_test_app", "user004", "SECONDHAND", "item456",
                null, "测试支付");
        verify(paymentService, never()).createVirtualPayment(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("SECONDHAND走天阙支付渠道")
    void secondhand_routesToTianQuePayment() {
        when(virtualPaymentComplianceService.isVirtual("secondhand")).thenReturn(false);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("tianque");
        PaymentService.PaymentResult normalResult = new PaymentService.PaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=t", "order005");
        when(paymentService.createPaymentByTianQue(any(), any(), any(), any(), any(), any()))
                .thenReturn(normalResult);

        CreatePaymentRequest req = createRequest("SECONDHAND", "item789", null);
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user005"));

        assertNotNull(result);
        verify(paymentService, times(1)).createPaymentByTianQue(
                "wx_test_app", "user005", "SECONDHAND", "item789",
                null, "测试支付");
        verify(paymentService, never()).createPayment(any(), any(), any(), any(), any(), any());
        verify(paymentService, never()).createVirtualPayment(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("RECHARGE走普通微信支付(非虚拟商品)")
    void recharge_routesToWeChatPayment() {
        when(virtualPaymentComplianceService.isVirtual("recharge")).thenReturn(false);
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");
        PaymentService.PaymentResult normalResult = new PaymentService.PaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=r", "order006");
        when(paymentService.createPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(normalResult);

        CreatePaymentRequest req = createRequest("RECHARGE", null, new BigDecimal("50"));
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user006"));

        assertNotNull(result);
        verify(paymentService, times(1)).createPayment(
                "wx_test_app", "user006", "RECHARGE", null,
                new BigDecimal("50"), "测试支付");
        verify(paymentService, never()).createVirtualPayment(any(), any(), any(), any(), any(), any());
    }

    // ==================== 安全测试 ====================

    @Test
    @DisplayName("未登录用户抛出UNAUTHORIZED")
    void unauthenticatedUser_throwsUnauthorized() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);

        CreatePaymentRequest req = createRequest("ADMIRE", "target123", new BigDecimal("10"));
        assertThrows(BusinessException.class, () -> paymentController.createPayment(req, request));
    }

    @Test
    @DisplayName("bizType大小写不敏感 — admire和ADMIRE都能路由到虚拟通道")
    void bizType_caseInsensitive_routing() {
        // VirtualPaymentComplianceService 使用 lowercase 比较
        // Controller 传入 bizType.toLowerCase() 给 isVirtual
        when(virtualPaymentComplianceService.isVirtual("admire")).thenReturn(true);
        PaymentService.VirtualPaymentResult virtualResult = new PaymentService.VirtualPaymentResult(
                "nonce", "sign", "123", "RSA", "prepay_id=a", "order007",
                "virtual", 50, "admire");
        when(paymentService.createVirtualPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(virtualResult);

        // 传入小写 admire
        CreatePaymentRequest req = createRequest("admire", "target456", new BigDecimal("5"));
        CommonResult<?> result = paymentController.createPayment(req, createMockRequest("user007"));

        assertNotNull(result);
        verify(virtualPaymentComplianceService, times(1)).isVirtual("admire");
        verify(paymentService, times(1)).createVirtualPayment(
                "wx_test_app", "user007", "admire", "target456",
                new BigDecimal("5"), "测试支付");
    }

    // ==================== 退款测试 ====================

    @Test
    @DisplayName("退款-普通微信渠道")
    void refund_wechatChannel() {
        HttpServletRequest request = createMockRequest("user001");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");
        when(paymentService.refundWithOrderNum(any(), anyString())).thenReturn(200);

        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("10"));
        req.setOrderNum("order001");

        CommonResult<Integer> result = paymentController.refund(req, request);

        assertEquals(200, result.getCode());
        verify(paymentService).refundWithOrderNum(new BigDecimal("10"), "order001");
    }

    @Test
    @DisplayName("退款-天阙渠道")
    void refund_tianqueChannel() {
        HttpServletRequest request = createMockRequest("user001");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("tianque");
        when(paymentService.refundByTianQue(any(), anyString())).thenReturn(200);

        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("10"));
        req.setOrderNum("order001");

        CommonResult<Integer> result = paymentController.refund(req, request);

        assertEquals(200, result.getCode());
        verify(paymentService).refundByTianQue(new BigDecimal("10"), "order001");
    }

    @Test
    @DisplayName("退款-未登录抛出UNAUTHORIZED")
    void refund_unauthenticated_throwsUnauthorized() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);

        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("10"));
        req.setOrderNum("order001");

        assertThrows(BusinessException.class, () -> paymentController.refund(req, request));
    }

    // ==================== 查询支付状态测试 ====================

    @Test
    @DisplayName("查询支付状态-正常")
    void paySearchStatus_success() {
        HttpServletRequest request = createMockRequest("user001");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(paymentService.paySearchStatus("order001")).thenReturn(mock(com.feige.service.domain.payment.entity.PayRecord.class));

        CommonResult<?> result = paymentController.paySearchStatus("order001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("查询支付状态-未登录抛出UNAUTHORIZED")
    void paySearchStatus_unauthenticated_throwsUnauthorized() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> paymentController.paySearchStatus("order001", request));
    }

    // ==================== 支付回调测试 ====================

    @Test
    @DisplayName("支付回调-验签通过")
    void paySuccessNotify_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        com.wechat.pay.java.service.payments.model.Transaction txn = mock(com.wechat.pay.java.service.payments.model.Transaction.class);
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class))).thenReturn(txn);
        when(txn.getOutTradeNo()).thenReturn("order001");
        when(txn.getTransactionId()).thenReturn("txn001");
        when(txn.getTradeState()).thenReturn(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        when(txn.getMchid()).thenReturn("mch001");
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch001");
        when(txn.getAppid()).thenReturn("wx_app001");
        when(dynamicPayConfigManager.getAppId()).thenReturn("wx_app001");
        com.wechat.pay.java.service.payments.model.TransactionAmount amount = mock(com.wechat.pay.java.service.payments.model.TransactionAmount.class);
        when(amount.getTotal()).thenReturn(100);
        when(amount.getCurrency()).thenReturn("CNY");
        when(txn.getAmount()).thenReturn(amount);
        when(txn.getTradeState()).thenReturn(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        doNothing().when(paymentService).handlePaySuccess("order001", "txn001", null, new java.math.BigDecimal("1.00"));
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.paySuccessNotify(request, response);

        verify(paymentService).handlePaySuccess("order001", "txn001", null, new java.math.BigDecimal("1.00"));
        verify(payCallbackHelper).responseToWeixin(response);
    }

    @Test
    @DisplayName("支付回调-商户号不匹配时拒绝履约")
    void paySuccessNotify_rejectsMismatchedMerchant() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        com.wechat.pay.java.service.payments.model.Transaction txn =
                mock(com.wechat.pay.java.service.payments.model.Transaction.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(
                eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class)))
                .thenReturn(txn);
        when(txn.getOutTradeNo()).thenReturn("order001");
        when(txn.getTransactionId()).thenReturn("txn001");
        when(txn.getTradeState()).thenReturn(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        when(txn.getMchid()).thenReturn("foreign-mch");
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("local-mch");
        when(txn.getAppid()).thenReturn("wx_app001");
        when(dynamicPayConfigManager.getAppId()).thenReturn("wx_app001");
        com.wechat.pay.java.service.payments.model.TransactionAmount mismatchAmount = mock(com.wechat.pay.java.service.payments.model.TransactionAmount.class);
        when(mismatchAmount.getTotal()).thenReturn(100);
        when(mismatchAmount.getCurrency()).thenReturn("CNY");
        when(txn.getAmount()).thenReturn(mismatchAmount);

        paymentController.paySuccessNotify(request, response);

        verify(response).setStatus(400);
        verify(paymentService, never()).handlePaySuccess(any(), any(), any(), any());
        verify(payCallbackHelper, never()).responseToWeixin(response);
    }

    @Test
    @DisplayName("支付回调-验签失败返回401")
    void paySuccessNotify_verifyFailed() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class))).thenReturn(null);

        paymentController.paySuccessNotify(request, response);

        verify(response).setStatus(401);
        verify(paymentService, never()).handlePaySuccess(any(), any());
    }

    // ==================== 退款回调测试 ====================

    @Test
    @DisplayName("退款回调-验签通过且outRefundNo非空")
    void refundSuccessNotify_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        RefundNotification refundNotification = new RefundNotification();
        refundNotification.setOutRefundNo("refund001");
        refundNotification.setRefundStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(RefundNotification.class))).thenReturn(refundNotification);
        doNothing().when(paymentService).handleRefundSuccess("refund001", true);
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.refundSuccessNotify(request, response);

        verify(paymentService).handleRefundSuccess("refund001", true);
        verify(payCallbackHelper).responseToWeixin(response);
    }

    @Test
    @DisplayName("退款回调-完整元数据传入服务层绑定校验")
    void refundSuccessNotify_passesVerifiedMetadata() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        RefundNotification notification = new RefundNotification();
        notification.setOutRefundNo("refund001");
        notification.setRefundStatus("SUCCESS");
        notification.setOriginalTradeNo("order001");
        RefundAmount amount = new RefundAmount();
        amount.setRefund(1234L);
        amount.setCurrency("CNY");
        notification.setAmount(amount);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(request, "body", RefundNotification.class))
                .thenReturn(notification);

        paymentController.refundSuccessNotify(request, response);

        verify(paymentService).handleRefundSuccess(
                "refund001", true, new BigDecimal("12.34"), "order001");
        verify(payCallbackHelper).responseToWeixin(response);
    }

    @Test
    @DisplayName("退款回调-非人民币通知拒绝处理")
    void refundSuccessNotify_rejectsUnexpectedCurrency() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        RefundNotification notification = new RefundNotification();
        notification.setOutRefundNo("refund001");
        notification.setRefundStatus("SUCCESS");
        RefundAmount amount = new RefundAmount();
        amount.setRefund(100L);
        amount.setCurrency("USD");
        notification.setAmount(amount);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(request, "body", RefundNotification.class))
                .thenReturn(notification);

        paymentController.refundSuccessNotify(request, response);

        verify(response).setStatus(400);
        verify(paymentService, never()).handleRefundSuccess(anyString(), anyBoolean(), any(), any());
        verify(payCallbackHelper, never()).responseToWeixin(response);
    }

    @Test
    @DisplayName("退款回调-验签失败返回401")
    void refundSuccessNotify_verifyFailed() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(RefundNotification.class))).thenReturn(null);

        paymentController.refundSuccessNotify(request, response);

        verify(response).setStatus(401);
    }

    @Test
    @DisplayName("退款回调-outRefundNo为空不调用handleRefundSuccess")
    void refundSuccessNotify_emptyOutRefundNo() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        RefundNotification refundNotification = new RefundNotification();
        refundNotification.setOutRefundNo("");
        refundNotification.setRefundStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(RefundNotification.class))).thenReturn(refundNotification);
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.refundSuccessNotify(request, response);

        verify(paymentService, never()).handleRefundSuccess(any(), anyBoolean());
    }

    @Test
    @DisplayName("退款回调-outRefundNo为null不调用handleRefundSuccess")
    void refundSuccessNotify_nullOutRefundNo() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        RefundNotification refundNotification = new RefundNotification();
        refundNotification.setOutRefundNo(null);
        refundNotification.setRefundStatus("FAIL");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(RefundNotification.class))).thenReturn(refundNotification);
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.refundSuccessNotify(request, response);

        verify(paymentService, never()).handleRefundSuccess(any(), anyBoolean());
    }

    // ==================== 提现回调测试 ====================

    @Test
    @DisplayName("提现回调-验签通过且outDetailNo非空")
    void transferSuccessNotify_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        TransferNotification transferNotification = new TransferNotification();
        transferNotification.setOutBatchNo("batch001");
        transferNotification.setOutDetailNo("detail001");
        transferNotification.setTransferStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(TransferNotification.class))).thenReturn(transferNotification);
        doNothing().when(paymentService).handleTransferSuccess("batch001", "detail001", true);
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.transferSuccessNotify(request, response);

        verify(paymentService).handleTransferSuccess("batch001", "detail001", true);
        verify(payCallbackHelper).responseToWeixin(response);
    }

    @Test
    @DisplayName("提现回调-验签失败返回401")
    void transferSuccessNotify_verifyFailed() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(TransferNotification.class))).thenReturn(null);

        paymentController.transferSuccessNotify(request, response);

        verify(response).setStatus(401);
    }

    @Test
    @DisplayName("提现回调-outDetailNo为空不调用handleTransferSuccess")
    void transferSuccessNotify_emptyOutDetailNo() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        TransferNotification transferNotification = new TransferNotification();
        transferNotification.setOutBatchNo("batch001");
        transferNotification.setOutDetailNo("");
        transferNotification.setTransferStatus("FAIL");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(TransferNotification.class))).thenReturn(transferNotification);

        paymentController.transferSuccessNotify(request, response);

        verify(response).setStatus(400);
        verify(paymentService, never()).handleTransferSuccess(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("提现回调-outDetailNo为null不调用handleTransferSuccess")
    void transferSuccessNotify_nullOutDetailNo() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        TransferNotification transferNotification = new TransferNotification();
        transferNotification.setOutBatchNo("batch001");
        transferNotification.setOutDetailNo(null);
        transferNotification.setTransferStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(TransferNotification.class))).thenReturn(transferNotification);

        paymentController.transferSuccessNotify(request, response);

        verify(response).setStatus(400);
        verify(paymentService, never()).handleTransferSuccess(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("提现回调-批次号为空时拒绝并不确认")
    void transferSuccessNotify_emptyBatchNo_rejected() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        TransferNotification notification = new TransferNotification();
        notification.setOutBatchNo(" ");
        notification.setOutDetailNo("detail001");
        notification.setTransferStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(request, "body", TransferNotification.class))
                .thenReturn(notification);

        paymentController.transferSuccessNotify(request, response);

        verify(response).setStatus(400);
        verify(paymentService, never()).handleTransferSuccess(any(), any(), anyBoolean());
        verify(payCallbackHelper, never()).responseToWeixin(response);
    }

    // ==================== 虚拟支付回调测试 ====================

    @Test
    @DisplayName("虚拟支付回调-验签通过")
    void virtualPaySuccessNotify_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        com.wechat.pay.java.service.payments.model.Transaction txn = mock(com.wechat.pay.java.service.payments.model.Transaction.class);
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class))).thenReturn(txn);
        when(txn.getOutTradeNo()).thenReturn("vorder001");
        when(txn.getTransactionId()).thenReturn("vtxn001");
        when(txn.getTradeState()).thenReturn(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        when(txn.getMchid()).thenReturn("mch001");
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch001");
        when(txn.getAppid()).thenReturn("wx_app001");
        when(dynamicPayConfigManager.getAppId()).thenReturn("wx_app001");
        com.wechat.pay.java.service.payments.model.TransactionAmount amount = mock(com.wechat.pay.java.service.payments.model.TransactionAmount.class);
        when(amount.getTotal()).thenReturn(100);
        when(amount.getCurrency()).thenReturn("CNY");
        when(txn.getAmount()).thenReturn(amount);
        doNothing().when(paymentService).handleVirtualPaySuccess("vorder001", "vtxn001", null);
        doNothing().when(payCallbackHelper).responseToWeixin(response);

        paymentController.virtualPaySuccessNotify(request, response);

        verify(paymentService).handleVirtualPaySuccess("vorder001", "vtxn001", null);
        verify(payCallbackHelper).responseToWeixin(response);
    }

    @Test
    @DisplayName("虚拟支付回调-验签失败返回401")
    void virtualPaySuccessNotify_verifyFailed() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);

        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class))).thenReturn(null);

        paymentController.virtualPaySuccessNotify(request, response);

        verify(response).setStatus(401);
        verify(paymentService, never()).handleVirtualPaySuccess(any(), any(), any());
    }
}
