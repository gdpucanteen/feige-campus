package com.feige.v2.money.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 对账数据入口：渠道账单读取 + 本系统账本/钱包侧的批量读取。
 *
 * <p>渠道账单必须由 adapter 先落到本地表（幂等：同一天同一商户重复导入结果一致），
 * 对账只读已导入的账单，绝不在对账过程中现场调渠道 API——否则账单不可重放，
 * 差异也就无法复核。
 */
public interface ReconciliationPort {

    /** 指定账单日、商户下的全部账单行（已导入本地）。 */
    CursorPage<ChannelStatementLine> statement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                               String cursor, int pageSize);

    default List<ChannelStatementLine> allStatements(PaymentChannel channel, String merchantId, LocalDate date,
                                                    int pageSize) {
        List<ChannelStatementLine> collected = new java.util.ArrayList<>();
        String cursor = null;
        do {
            CursorPage<ChannelStatementLine> page = statement(channel, merchantId, date, cursor, pageSize);
            collected.addAll(page.items());
            cursor = page.nextCursor();
        } while (cursor != null);
        return List.copyOf(collected);
    }

    Optional<ChannelStatementLine> findLine(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                            PublicId paymentOrderId);

    /**
     * 指定商户该账单日是否已导入过账单。逐单对账用它区分"渠道侧干净"与"账单还没下来"
     * ——未导入就参与渠道侧规则，会把等待判成差异。
     */
    boolean statementImported(PaymentChannel channel, String merchantId, LocalDate statementDate);

    default boolean statementImported(long tenantId, PaymentChannel channel, String merchantId,
            LocalDate statementDate) {
        return statementImported(channel, merchantId, statementDate);
    }

    /** 渠道账单的一行。 */
    record ChannelStatementLine(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                PublicId paymentOrderId, String channelTransactionId, Money billedAmount,
                                boolean paid, Instant channelNotifiedAt) {

        public ChannelStatementLine {
            if (paymentOrderId == null && channelTransactionId == null) {
                throw new IllegalArgumentException("账单行必须至少能定位到订单号或渠道交易号");
            }
        }

        public boolean matchesOrder(PublicId orderId) {
            return paymentOrderId != null && paymentOrderId.equals(orderId);
        }
    }
}
