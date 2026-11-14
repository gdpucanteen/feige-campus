package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.SecondhandSellerDebtService;
import com.feige.v2.commerce.fakes.SellerDebtFakes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 卖家售后欠款台账（V177，设计文档 §12.2 第二层）。
 *
 * <p>V179 起这条链不再产生新行（确认收货的钱先冻、期后只调解），这里只剩历史行的记账/冲销口径：
 * 台账幂等、未清偿汇总、成交即冲销。
 */
class SecondhandSellerDebtServiceTest {

    private static final long TENANT = 61L;
    private static final Instant T0 = Instant.parse("2026-11-10T09:00:00Z");

    private final SellerDebtFakes.Debts debts = new SellerDebtFakes.Debts();
    private final SecondhandSellerDebtService service = new SecondhandSellerDebtService(debts);

    private final PublicId orderId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId sellerWallet = PublicId.random();
    /** 这笔欠款背后的仲裁退款工单号（V178）：台账要能指着它，才能按原键重投/人工补付。 */
    private final PublicId retryTicket = PublicId.random();

    @Test
    @DisplayName("记欠款幂等：队列重投只抬金额、不累加，未清偿额仍是本金")
    void recordingTheSameShortfallTwiceDoesNotDoubleTheDebt() {
        PublicId order = PublicId.random();
        Money once = Money.ofCnyMinor(8_000L);

        service.recordShortfall(TENANT, order, sellerId, sellerWallet, once, retryTicket, "t1", T0);
        // 同一单的重排（REJECTED 复位后重新领取）会再回执一次——这是常态，不是异常。
        service.recordShortfall(TENANT, order, sellerId, sellerWallet, once, retryTicket, "t1", T0.plusSeconds(30));

        assertThat(debts.size()).as("同单只留一条欠款行").isEqualTo(1);
        assertThat(service.outstandingOfWallet(TENANT, sellerWallet, Money.CNY)).isEqualTo(once);
        assertThat(service.outstandingOfSeller(TENANT, sellerId, Money.CNY)).isEqualTo(once);
    }

    @Test
    @DisplayName("工单号入账：台账行记住这张仲裁工单（V178，重投与人工补付都靠它）")
    void debtRowKeepsTheRefundTicket() {
        PublicId order = PublicId.random();
        service.recordShortfall(TENANT, order, sellerId, sellerWallet, Money.ofCnyMinor(3_000L),
                retryTicket, "t", T0);

        assertThat(service.find(TENANT, order)).hasValueSatisfying(
                debt -> assertThat(debt.refundTicketId()).isEqualTo(retryTicket));
    }

    @Test
    @DisplayName("退款最终成交 → 欠款冲销至零，提现/发布闸门随之解除")
    void settlingOnRefundSuccessClearsTheDebt() {
        Money owed = Money.ofCnyMinor(5_500L);
        PublicId order = PublicId.random();
        service.recordShortfall(TENANT, order, sellerId, sellerWallet, owed, retryTicket, "t", T0);
        assertThat(service.find(TENANT, order)).hasValueSatisfying(debt -> assertThat(debt.cleared()).isFalse());

        service.settleOnRefundSuccess(TENANT, order, owed, T0.plusSeconds(60));

        assertThat(service.outstandingOfWallet(TENANT, sellerWallet, Money.CNY)).isEqualTo(Money.ZERO_CNY);
        assertThat(service.outstandingOfSeller(TENANT, sellerId, Money.CNY)).isEqualTo(Money.ZERO_CNY);
        assertThat(service.find(TENANT, order)).hasValueSatisfying(debt -> assertThat(debt.cleared()).isTrue());
    }





    @Test
    @DisplayName("没有欠款行时冲销是空操作（担保户退款本来就不产生欠款）")
    void settlingWithoutDebtIsNoOp() {
        AtomicInteger touched = new AtomicInteger();
        PublicId unrelated = PublicId.random();
        service.settleOnRefundSuccess(TENANT, unrelated, Money.ofCnyMinor(1_000L), T0);

        assertThat(debts.size()).isEqualTo(touched.get());
        assertThat(debts.size()).isZero();
    }
}
