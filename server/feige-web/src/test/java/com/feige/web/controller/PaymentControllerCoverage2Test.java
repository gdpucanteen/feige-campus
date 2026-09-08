package com.feige.web.controller;

import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.wechat.pay.java.service.payments.model.Transaction;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentController.paySuccessNotify：回调验签/状态/商户匹配/成功 全分支
 */
class PaymentControllerCoverage2Test {

    @Mock private PaymentService paymentService;
    @Mock private DynamicPayConfigManager dynamicPayConfigManager;
    @Mock private PayCallbackHelper payCallbackHelper;
    @Mock private VirtualPaymentComplianceService virtualPaymentComplianceService;
    @Mock private HttpServletRequest request;
    @Mock private HttpServletResponse response;

    private PaymentController controller;

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.openMocks(this);
        controller = new PaymentController(paymentService, dynamicPayConfigManager,
                payCallbackHelper, virtualPaymentComplianceService);
        when(dynamicPayConfigManager.getMerchantId()).thenReturn("mch123");
        when(dynamicPayConfigManager.getAppId()).thenReturn("app123");
        when(payCallbackHelper.readBody(request)).thenReturn("body");
    }

    private Transaction transaction() {
        Transaction t = mock(Transaction.class);
        when(t.getOutTradeNo()).thenReturn("out123");
        when(t.getTransactionId()).thenReturn("tx123");
        when(t.getTradeState()).thenReturn(Transaction.TradeStateEnum.SUCCESS);
        when(t.getMchid()).thenReturn("mch123");
        when(t.getAppid()).thenReturn("app123");
        com.wechat.pay.java.service.payments.model.TransactionAmount amount = mock(com.wechat.pay.java.service.payments.model.TransactionAmount.class);
        when(amount.getTotal()).thenReturn(100);
        when(amount.getCurrency()).thenReturn("CNY");
        when(t.getAmount()).thenReturn(amount);
        return t;
    }

    @Test
    void paySuccessNotify_branches() throws Exception {
        // 验签失败 → 401
        when(payCallbackHelper.verifyAndParseNotification(request, "body", Transaction.class)).thenReturn(null);
        controller.paySuccessNotify(request, response);
        verify(response).setStatus(401);

        Transaction t = transaction();
        when(payCallbackHelper.verifyAndParseNotification(request, "body", Transaction.class)).thenReturn(t);

        // 状态非 SUCCESS → 400
        when(t.getTradeState()).thenReturn(Transaction.TradeStateEnum.NOTPAY);
        controller.paySuccessNotify(request, response);
        verify(response).setStatus(400);

        // amount null → 400
        when(t.getTradeState()).thenReturn(Transaction.TradeStateEnum.SUCCESS);
        when(t.getAmount()).thenReturn(null);
        controller.paySuccessNotify(request, response);
        verify(response, times(2)).setStatus(400);

        // 商户/币种不匹配 → 400
        Transaction t2 = transaction();
        when(payCallbackHelper.verifyAndParseNotification(request, "body", Transaction.class)).thenReturn(t2);
        when(t2.getMchid()).thenReturn("other");
        controller.paySuccessNotify(request, response);
        verify(response, times(3)).setStatus(400);

        // 成功
        Transaction t3 = transaction();
        when(payCallbackHelper.verifyAndParseNotification(request, "body", Transaction.class)).thenReturn(t3);
        controller.paySuccessNotify(request, response);
        verify(paymentService).handlePaySuccess(eq("out123"), eq("tx123"), isNull(),
                eq(BigDecimal.valueOf(100L, 2)));
        verify(payCallbackHelper).responseToWeixin(response);
    }
}
