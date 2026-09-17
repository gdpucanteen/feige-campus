package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.web.controller.PaymentController.CreatePaymentRequest;
import com.feige.web.controller.PaymentController.RefundRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("支付控制器测试")
class PaymentControllerTest {

    @Mock private PaymentService paymentService;
    @Mock private DynamicPayConfigManager dynamicPayConfigManager;
    @Mock private PayCallbackHelper payCallbackHelper;
    @InjectMocks private PaymentController controller;

    @Test
    @DisplayName("创建支付-微信渠道应成功")
    void testCreatePayment_wechat_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");
        PaymentService.PaymentResult payResult = new PaymentService.PaymentResult(
                "nonce", "sign", "1234567890", "RSA", "prepay", "pay001");
        when(paymentService.createPayment("wxAppId", "user001", "RECHARGE", null,
                new BigDecimal("100"), "充值")).thenReturn(payResult);
        CreatePaymentRequest req = new CreatePaymentRequest();
        req.setAppId("wxAppId");
        req.setBizType("RECHARGE");
        req.setAmount(new BigDecimal("100"));
        req.setDescription("充值");
        CommonResult<PaymentService.PaymentResult> result = controller.createPayment(req, request);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("创建支付-天阙渠道应成功")
    void testCreatePayment_tianque_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("tianque");
        PaymentService.PaymentResult payResult = new PaymentService.PaymentResult(
                "nonce", "sign", "1234567890", "RSA", "prepay", "pay002");
        when(paymentService.createPaymentByTianQue("wxAppId", "user001", "ADMIRE", "target001",
                new BigDecimal("50"), "赞赏")).thenReturn(payResult);
        CreatePaymentRequest req = new CreatePaymentRequest();
        req.setAppId("wxAppId");
        req.setBizType("ADMIRE");
        req.setBizId("target001");
        req.setAmount(new BigDecimal("50"));
        req.setDescription("赞赏");
        CommonResult<PaymentService.PaymentResult> result = controller.createPayment(req, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("创建支付-未登录应抛出UNAUTHORIZED")
    void testCreatePayment_notAuthenticated() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        CreatePaymentRequest req = new CreatePaymentRequest();
        req.setAppId("wxAppId");
        req.setBizType("RECHARGE");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.createPayment(req, request));
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("退款-微信渠道应成功")
    void testRefund_wechat_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("wechat");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(paymentService.refundWithOrderNum(new BigDecimal("50"), "order001")).thenReturn(1);
        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("50"));
        req.setOrderNum("order001");
        CommonResult<Integer> result = controller.refund(req, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData());
    }

    @Test
    @DisplayName("退款-天阙渠道应成功")
    void testRefund_tianque_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(dynamicPayConfigManager.getActivePayway()).thenReturn("tianque");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(paymentService.refundByTianQue(new BigDecimal("50"), "order001")).thenReturn(1);
        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("50"));
        req.setOrderNum("order001");
        CommonResult<Integer> result = controller.refund(req, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("退款-未登录应抛出UNAUTHORIZED")
    void testRefund_notAuthenticated() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        RefundRequest req = new RefundRequest();
        req.setAmount(new BigDecimal("50"));
        req.setOrderNum("order001");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.refund(req, request));
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("查询支付状态-正常应返回数据")
    void testPaySearchStatus_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(paymentService).validateOrderOwnership("order001", "user001");
        when(paymentService.paySearchStatus("order001")).thenReturn(null);
        CommonResult<?> result = controller.paySearchStatus("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("查询支付状态-未登录应抛出UNAUTHORIZED")
    void testPaySearchStatus_notAuthenticated() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.paySearchStatus("order001", request));
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("支付回调-验签通过应处理支付成功")
    void testPaySuccessNotify_verifySuccess() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        com.wechat.pay.java.service.payments.model.Transaction txn =
                mock(com.wechat.pay.java.service.payments.model.Transaction.class);
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(com.wechat.pay.java.service.payments.model.Transaction.class)))
                .thenReturn(txn);
        when(txn.getOutTradeNo()).thenReturn("order001");
        when(txn.getTransactionId()).thenReturn("txn001");
        doNothing().when(paymentService).handlePaySuccess("order001", "txn001");
        doNothing().when(payCallbackHelper).responseToWeixin(response);
        controller.paySuccessNotify(request, response);
        verify(paymentService).handlePaySuccess("order001", "txn001");
    }

    @Test
    @DisplayName("支付回调-验签失败应返回401")
    void testPaySuccessNotify_verifyFail() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), any()))
                .thenReturn(null);
        controller.paySuccessNotify(request, response);
        verify(response).setStatus(401);
        verify(paymentService, never()).handlePaySuccess(anyString(), anyString());
    }

    @Test
    @DisplayName("退款回调-验签通过应处理退款")
    void testRefundSuccessNotify_verifySuccess() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        PaymentController.RefundNotification notif = new PaymentController.RefundNotification();
        notif.setOutRefundNo("refund001");
        notif.setRefundStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(PaymentController.RefundNotification.class)))
                .thenReturn(notif);
        doNothing().when(paymentService).handleRefundSuccess("refund001", true);
        doNothing().when(payCallbackHelper).responseToWeixin(response);
        controller.refundSuccessNotify(request, response);
        verify(paymentService).handleRefundSuccess("refund001", true);
    }

    @Test
    @DisplayName("退款回调-验签失败应返回401")
    void testRefundSuccessNotify_verifyFail() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), any()))
                .thenReturn(null);
        controller.refundSuccessNotify(request, response);
        verify(response).setStatus(401);
    }

    @Test
    @DisplayName("提现回调-验签通过应处理提现")
    void testTransferSuccessNotify_verifySuccess() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        PaymentController.TransferNotification notif = new PaymentController.TransferNotification();
        notif.setOutBatchNo("batch001");
        notif.setOutDetailNo("detail001");
        notif.setTransferStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(PaymentController.TransferNotification.class)))
                .thenReturn(notif);
        doNothing().when(paymentService).handleTransferSuccess("batch001", "detail001", true);
        doNothing().when(payCallbackHelper).responseToWeixin(response);
        controller.transferSuccessNotify(request, response);
        verify(paymentService).handleTransferSuccess("batch001", "detail001", true);
    }

    @Test
    @DisplayName("提现回调-验签失败应返回401")
    void testTransferSuccessNotify_verifyFail() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), any()))
                .thenReturn(null);
        controller.transferSuccessNotify(request, response);
        verify(response).setStatus(401);
    }

    @Test
    @DisplayName("提现回调-outDetailNo为空不应调用handleTransfer")
    void testTransferSuccessNotify_emptyOutDetailNo() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(payCallbackHelper.readBody(request)).thenReturn("body");
        PaymentController.TransferNotification notif = new PaymentController.TransferNotification();
        notif.setOutBatchNo("batch001");
        notif.setOutDetailNo("");
        notif.setTransferStatus("SUCCESS");
        when(payCallbackHelper.verifyAndParseNotification(eq(request), eq("body"), eq(PaymentController.TransferNotification.class)))
                .thenReturn(notif);
        doNothing().when(payCallbackHelper).responseToWeixin(response);
        controller.transferSuccessNotify(request, response);
        verify(paymentService, never()).handleTransferSuccess(anyString(), anyString(), anyBoolean());
    }
}
