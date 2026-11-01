package com.feige.v2.web.rest.campus;

import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.web.rest.money.ChannelPaymentSupport;
import com.feige.v2.web.rest.money.V2PaymentController;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 活动票款退款额来源的回归测试（2026-11-01）：取消已支付报名时退款额必须取支付单实付额，
 * 不能取活动当前票价——票价支付后可被调整，"当前票价"调低=用户被少退，调高=REFUND_EXCEEDS_PAID
 * 把整个取消事务卡死。修复方式是结构性的：RefundInstruction 不再携带金额，交付层从支付单本体取。
 */
class ActivityTicketPaymentSupportTest {

    @Test
    @DisplayName("取消已支付报名：退款受理金额=支付单实付额，与活动当前票价无关")
    void refundUsesPaymentOrderAmount() {
        ActivitySignupApplicationService signups = mock(ActivitySignupApplicationService.class);
        PaymentApplicationService payments = mock(PaymentApplicationService.class);
        RefundApplicationService refunds = mock(RefundApplicationService.class);
        WalletApplicationService wallets = mock(WalletApplicationService.class);
        LedgerApplicationService ledger = mock(LedgerApplicationService.class);
        ChannelPaymentSupport channelSupport = mock(ChannelPaymentSupport.class);

        ActivityTicketPaymentSupport support = new ActivityTicketPaymentSupport(
                signups, payments, refunds, wallets, ledger, channelSupport,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());

        long tenantId = 1L;
        ActiveTenant actor = ActiveTenant.of(tenantId, PublicId.random());
        PublicId paymentId = PublicId.random();
        Money paid = Money.ofCnyMinor(2000L);

        com.feige.v2.money.domain.payment.PaymentOrder order = mock(com.feige.v2.money.domain.payment.PaymentOrder.class);
        when(order.amount()).thenReturn(paid);
        when(payments.findForTenant(eq(tenantId), eq(paymentId))).thenReturn(order);
        when(refunds.initiateRefund(any())).thenReturn(
                new RefundApplicationService.RefundResult(PublicId.random(), paymentId,
                        com.feige.v2.money.domain.payment.RefundState.REQUESTED, paid, false, null, null));
        com.feige.v2.money.domain.payment.RefundOrder refundOrder =
                mock(com.feige.v2.money.domain.payment.RefundOrder.class);
        when(refundOrder.refundId()).thenReturn(PublicId.random());
        when(refundOrder.paymentOrderId()).thenReturn(paymentId);
        when(refundOrder.amount()).thenReturn(paid);
        when(refunds.findForTenant(eq(tenantId), any())).thenReturn(refundOrder);

        var instruction = new ActivitySignupApplicationService.RefundInstruction(paymentId, actor.actorId());
        support.refund(actor, instruction, "trace-it");

        var captor = org.mockito.ArgumentCaptor.forClass(RefundApplicationService.InitiateRefundCommand.class);
        org.mockito.Mockito.verify(refunds).initiateRefund(captor.capture());
        assertThat(captor.getValue().amount()).as("退款额必须=支付单实付额").isEqualTo(paid);
        assertThat(captor.getValue().idempotencyKey().value())
                .as("幂等键仍按支付单固定，重试只产生一张退款单")
                .isEqualTo("activity-refund-" + paymentId.value());
    }
}
