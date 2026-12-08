package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 支付事实查询：交易域不得相信任何"支付成功"的口头声明，回执必须能与支付上下文的持久化事实对上。
 *
 * <p>{@link #findPayment} 用于复核金额与账户；{@link #settlementAccountOf} 把用户映射到其在资金域的结算账户，
 * 交易域因此可以生成合法的 {@code SettlementCommand} 而不需要知道账户余额怎么算。
 */
public interface PaymentQueryPort {

    Optional<PaymentFacts> findPayment(PublicId paymentId);

    /** 调用方已锁定二手订单行后，检查同单是否仍有非终态支付意图。 */
    boolean hasLiveSecondhandPayment(long tenantId, PublicId orderId);

    /** 用户在该租户下的结算账户；不存在时抛 {@link ErrorCode#RESOURCE_NOT_FOUND}，不得静默返回 null。 */
    PublicId settlementAccountOf(long tenantId, PublicId userId);

    /**
     * 结算账户用途：决定解析（必要时开户）到哪个科目。
     *
     * <p>收益与可消费余额必须分账：骑手收益落"待结算收益"科目，提现前不可消费（P2-32）；
     * 二手卖家放款、付款、退款走用户钱包。混在一起等于把平台对骑手的负债记成骑手可自由花掉的余额。
     */
    enum SettlementPurpose {
        /** 用户钱包：可消费余额。 */
        WALLET,
        /** 骑手待结算收益。 */
        RIDER_EARNING
    }

    /**
     * 按用途解析结算账户，"缺才开"：不存在则开户后返回，已存在则原样返回。
     *
     * <p><b>为什么交易域需要开户能力</b>：跑腿骑手收益/违约扣款、二手卖家放款都要一个"收款方账户"，
     * 而全仓原有的开户调用只在付款方路径（下单时给发布者开钱包、给平台开担保户）。纯骑手的第一笔
     * 完成、首次卖家的第一笔放款，在旧口径下必然 {@code RESOURCE_NOT_FOUND} → 整个完成/放款事务
     * 回滚 → 订单永停待结算、资金永停留存（P0-3）。账户由
     * {@code uk_ledger_account(kind, owner_id, currency)} 保证唯一，并发双开由唯一键挡下后回读既有行。
     *
     * <p>与 {@link #settlementAccountOf} 的分工：那个是复核路径的严格解析（只读、绝不静默开户，
     * 缺账户即拒绝）；本方法用于出账前"确保收款方存在"的写入路径，随调用方事务提交或回滚。
     */
    PublicId ensureSettlementAccount(long tenantId, PublicId userId, SettlementPurpose purpose, String currency);

    /**
     * @param bizType 支付的业务归属（V23 起随 {@code biz_type} 列写入，事件消费据此路由到二手/跑腿）。
     *                允许为 null：V23 之前的历史行或未来新增的未知类型按 null 呈现，
     *                消费方必须显式处理 default 分支，而不是让复核路径炸掉。
     */
    record PaymentFacts(
            PublicId paymentId,
            PublicId orderId,
            long tenantId,
            Money paidAmount,
            PublicId payerAccountId,
            PublicId holdingAccountId,
            Instant succeededAt,
            String channelReference,
            PaymentBizType bizType) {

        public PaymentFacts {
            paymentId = Objects.requireNonNull(paymentId, "paymentId");
            orderId = Objects.requireNonNull(orderId, "orderId");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            payerAccountId = Objects.requireNonNull(payerAccountId, "payerAccountId");
            holdingAccountId = Objects.requireNonNull(holdingAccountId, "holdingAccountId");
            succeededAt = Objects.requireNonNull(succeededAt, "succeededAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("支付事实缺少租户归属");
            }
        }
    }
}
