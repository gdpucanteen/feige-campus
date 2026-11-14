package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.id.PublicId;

/**
 * 卖家售后欠款台账（V177，设计文档 §12.2 第二层）。
 *
 * <p>记什么：确认收货之后、退款命令指定从<b>卖家钱包</b>出款、而卖家钱包余额不足（已提现）时，
 * 这笔"本该退给买家却没退成"的钱。它不是平台收入、也不是买家债权——是一笔"卖家欠买家"的待清偿事实。
 *
 * <p>幂等：主键 {@code (tenant_id, order_id)}。同一单的重投/重放只保留一条，金额取较大值，
 * 已冲销金额原样保留——否则队列的失败重排会把欠款翻倍，提现闸门就会永久卡死卖家。
 */
public interface SecondhandSellerDebtRepository {

    /** 幂等记账：同单已存在时不新建，金额取大、已冲销额保留，返回落账后的记录。 */
    DebtRecord record(DebtRecord debt);

    Optional<DebtRecord> find(long tenantId, PublicId orderId);

    /** 某个钱包账户名下未清偿的欠款合计（提现闸门的减项）。 */
    Money outstandingByWallet(long tenantId, PublicId walletAccountId, String currency);

    /** 某个卖家名下未清偿的欠款合计（发布新商品的前置闸门）。 */
    Money outstandingBySeller(long tenantId, PublicId sellerId, String currency);

    /** 冲销：退款最终成交或人工清偿时累加已冲销额，冲完即不再计入任何闸门。 */
    DebtRecord settle(long tenantId, PublicId orderId, Money amount, Instant at);

    /**
     * 一行欠款。
     *
     * @param amount    欠款本金
     * @param recovered 已冲销金额（永远 &lt;= 本金）
     * @param refundTicketId 对应仲裁退款工单号（V178）；{@code null} = V177 首批老行，回填不了
     */
    record DebtRecord(long tenantId, PublicId orderId, PublicId sellerId, PublicId walletAccountId,
                      Money amount, Money recovered, PublicId refundTicketId,
                      Instant createdAt, Instant updatedAt) {

        public DebtRecord {
            Objects.requireNonNull(orderId, "orderId");
            Objects.requireNonNull(sellerId, "sellerId");
            Objects.requireNonNull(walletAccountId, "walletAccountId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(recovered, "recovered");
            if (!amount.isPositive()) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("欠款本金必须为正：" + amount);
            }
            if (recovered.isNegative() || recovered.isGreaterThan(amount)) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of(
                        "已冲销额 " + recovered + " 非法（本金 " + amount + "）");
            }
        }

        public static DebtRecord open(long tenantId, PublicId orderId, PublicId sellerId,
                                      PublicId walletAccountId, Money amount, PublicId refundTicketId, Instant at) {
            return new DebtRecord(tenantId, orderId, sellerId, walletAccountId, amount, Money.ZERO_CNY,
                    refundTicketId, at, at);
        }

        /** 未清偿余额 = 本金 − 已冲销。 */
        public Money outstanding() {
            return amount.subtract(recovered);
        }

        public boolean cleared() {
            return !outstanding().isPositive();
        }

        /** 同一笔欠款再次上报（队列重投）时只抬金额、不抹已冲销。 */
        public DebtRecord maxOf(Money reported, Instant at) {
            Money nextAmount = reported.isGreaterThan(amount) ? reported : amount;
            return new DebtRecord(tenantId, orderId, sellerId, walletAccountId, nextAmount, recovered,
                    refundTicketId, createdAt, at);
        }

        public DebtRecord withRecovered(Money next, Instant at) {
            Money capped = next.isGreaterThan(amount) ? amount : next;
            return new DebtRecord(tenantId, orderId, sellerId, walletAccountId, amount, capped,
                    refundTicketId, createdAt, at);
        }
    }
}