package com.feige.v2.commerce.port;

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

    enum Outcome {
        /** 命令已被资金上下文受理，账本分录由其异步落地。 */
        ACCEPTED,
        /** 同一幂等键已存在：重放，不得再次产生资金事实。 */
        DUPLICATE,
        /** 资金上下文拒绝（账户冻结、币种不符等），订单需退回可重试态。 */
        REJECTED
    }
}
