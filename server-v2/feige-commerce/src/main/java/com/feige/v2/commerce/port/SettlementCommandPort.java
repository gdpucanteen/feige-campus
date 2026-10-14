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
     * 抢占式领取一批到期的 PENDING 命令（fullaudit-20261006 D-FA-033）：写租约
     * （{@code lease_owner/lease_until}）并累计 attempts，多副本按租约互斥。
     * 旧实现是"人人可读同批行"的裸 SELECT——重复执行全靠资金侧幂等兜底，
     * 回执重放与告警噪音随副本数线性放大。
     *
     * <p>租约到期仍未终态的行可被任意副本重新领取（进程崩溃的自愈通道）。
     */
    List<SettlementCommand> claimPending(String workerId, int batch);

    /**
     * 处理失败后的归还：清租约让命令下一轮重新可领取；attempts 已达预算时转
     * REJECTED（{@link #submit} 对 REJECTED 行的条件复位是重投通道——P1-5 起完成单放款与
     * 中止单退款由 {@code SETTLEMENT_SUBMIT} 超时扫描自动重投，管理员 FORCE_REFUND 是人工兜底）。
     *
     * @return true=已归还待重试；false=预算耗尽已转 REJECTED，等重投（自动或人工）
     */
    boolean releaseClaim(String workerId, String businessEventId);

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
