package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.SecondhandSellerDebtRepository;
import com.feige.v2.commerce.port.SecondhandSellerDebtRepository.DebtRecord;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 卖家售后欠款台账（V177，设计文档 §12.2 第二层）。
 *
 * <p>这条链的入口只有"确认收货之后、退款命令指定从<b>卖家钱包</b>出款、而钱包余额不足（钱已被提现）"
 * 这一种历史情形。V179 对齐行业后，确认收货的钱先冻、期内可退、期后平台只调解，这条入口已经不再被调用
 * （见 {@code SecondhandOrderService#refundRejectedInTx}），因此<b>不再产生新行</b>。
 *
 * <p>保留它只为两件事：改造前已记账的历史行仍要冲销（退款成交即 {@link #settleOnRefundSuccess}），
 * 以及提现/发布两道闸门对历史行的拦截。平台风险准备金（V177 第三层）已于 V181 整体拆除——
 * 既然不会再有新欠款，就不需要"平台先垫、再向卖家追偿"这条兜底链。
 */
public class SecondhandSellerDebtService {

    private final SecondhandSellerDebtRepository debts;

    public SecondhandSellerDebtService(SecondhandSellerDebtRepository debts) {
        this.debts = Objects.requireNonNull(debts, "debts");
    }

    // ------------------------------------------------------------------ 欠款台账

    /**
     * 记一笔"卖家钱包付不出"的欠款（V179 起已无调用方，仅为历史行的对齐/补录保留）。
     *
     * <p>幂等：同单重复上报只抬金额（队列的失败重排会反复回执），已冲销额保留。
     *
     * @return 落账后的记录
     */
    public DebtRecord recordShortfall(long tenantId, PublicId orderId, PublicId sellerId,
                                      PublicId walletAccountId, Money amount, PublicId refundTicketId,
                                      String traceId, Instant at) {
        Objects.requireNonNull(orderId, "orderId");
        Invariant.check(amount.isPositive(), ErrorCode.VALIDATION_FAILED, "欠款金额必须为正：" + amount);
        Invariant.checkSameCurrency(Money.ZERO_CNY, amount, "二手售后欠款只支持 CNY");
        return debts.record(DebtRecord.open(tenantId, orderId, sellerId, walletAccountId,
                amount, refundTicketId, at));
    }

    /** 这笔欠款是否还挂着（提现/发布/放款闸门唯一判据）。 */
    public Optional<DebtRecord> find(long tenantId, PublicId orderId) {
        return debts.find(tenantId, orderId);
    }

    /** 某钱包账户未清偿欠款合计：提现闸门的减项。 */
    public Money outstandingOfWallet(long tenantId, PublicId walletAccountId, String currency) {
        return debts.outstandingByWallet(tenantId, walletAccountId, currency);
    }

    /** 某卖家未清偿欠款合计：发布新商品的前置闸门。 */
    public Money outstandingOfSeller(long tenantId, PublicId sellerId, String currency) {
        return debts.outstandingBySeller(tenantId, sellerId, currency);
    }

    /**
     * 冲销：退款最终成交（回执落地）或人工清偿后调用。
     *
     * <p>成交即意味着那笔钱已经从卖家钱包真的划给买家了，欠款随之消灭；没有台账行时是空操作
     * （正常的担保户退款本来就不产生欠款）。
     */
    public void settleOnRefundSuccess(long tenantId, PublicId orderId, Money amount, Instant at) {
        if (!amount.isPositive()) {
            return;
        }
        debts.find(tenantId, orderId).ifPresent(debt -> debts.settle(tenantId, orderId, amount, at));
    }
}
