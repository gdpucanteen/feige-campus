package com.feige.v2.commerce.port;

import java.util.List;

import com.feige.v2.contracts.money.SettlementCommand;

/**
 * 交易域通向资金域的唯一出口。
 *
 * <p>二手放款、跑腿骑手收益、退款、违约扣回都必须经过这里投递 {@link SettlementCommand}；
 * 交易域没有任何"改余额"的能力，这是跨上下文依赖门禁（不得 import {@code com.feige.v2.money}）之外的第二道防线。
 *
 * <p>幂等由 {@code businessEventId} 的唯一索引兜底：{@link Outcome#DUPLICATE} 表示同一笔结算此前已被接受，
 * 调用方不得重复发布"已结算"事件。
 */
public interface SettlementCommandPort {

    Outcome submit(SettlementCommand command);

    /**
     * 领取待处理命令（PENDING，按请求时间先进先出），供资金侧 worker 轮询。
     * 这是读取而不是抢占式租约：并发消费的重复执行由资金侧 {@code businessEventId}
     * 唯一索引（幂等重放）与 {@link #markApplied} 的条件更新（终态裁决）共同收敛。
     */
    List<SettlementCommand> claimPending(int batch);

    /** 命令已被资金侧成功应用：PENDING→APPLIED 条件更新，0 行=已被并发处理，返回 false。 */
    boolean markApplied(String businessEventId);

    /** 命令被资金侧可判定拒绝：PENDING→REJECTED 并落拒绝原因，交易侧据此把订单退回可重试态。 */
    boolean markRejected(String businessEventId, String reason);

    enum Outcome {
        /** 命令已被资金上下文受理，账本分录由其异步落地。 */
        ACCEPTED,
        /** 同一幂等键已存在：重放，不得再次产生资金事实。 */
        DUPLICATE,
        /** 资金上下文拒绝（账户冻结、币种不符等），订单需退回可重试态。 */
        REJECTED
    }
}
