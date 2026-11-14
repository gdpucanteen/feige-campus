package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 来源失效联动（V155）：二手交易已**全额退款**时，收口它叫出来的跑腿单。
 *
 * <p>为什么放在端口而不是让二手侧直接调跑腿应用服务：这是"交易域 → 履约域"的一条**单向通知**，
 * 交易域只该知道"我退款了，可能有一张相关的跑腿单需要收口"，不该知道跑腿的状态机、
 * 退款工单和关单词表。端口只有一句、默认实现是 {@link #NOOP}，单测无需装配；
 * 生产由 {@code CommerceConfiguration} 用跑腿应用服务的方法引用注入。
 */
public interface ErrandSourceInvalidationPort {

    /** 什么都不做：未装配时交易侧行为与改造前逐字一致（历史单、直发单都不受影响）。 */
    ErrandSourceInvalidationPort NOOP = (tenantId, sourceOrderId, traceId) -> 0;

    /**
     * 收口该来源还在"没开始跑"阶段的跑腿单。
     *
     * <p>返回被关闭的张数（0 可以是"根本没有跑腿单"，也可以是"只剩已接单的单，交给人工"——
     * 两种情况调用方都不用区分，区分在跑腿侧自己的日志/通知里）。
     *
     * <p>实现方必须幂等：同一来源单被重复通知（退款回执重投、仲裁与自动通过撞在一起）时
     * 第二次必须返回 0 且不重复投退款命令。
     */
    int invalidateSource(long tenantId, PublicId sourceOrderId, String traceId);
}
