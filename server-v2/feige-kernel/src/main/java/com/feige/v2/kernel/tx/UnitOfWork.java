package com.feige.v2.kernel.tx;

import java.util.function.Supplier;

/**
 * 应用层的显式事务边界端口：跨多张表的写必须同提交同回滚。
 *
 * <p>放在 kernel 而不是某个上下文的 {@code port} 包里，是因为它和 {@code TimeProvider} 一样是
 * 纯技术原语而不是领域出口：各上下文的仓储本来就共用同一个 {@code DSLContext}，
 * 每个上下文各自复制一份这个接口只会让"哪一份才是生产装配的那一份"变成新的问题
 * （历史教训：identity 有 UnitOfWork、money 没有，于是账号注册是原子的而充值下单不是）。
 *
 * <p>存在理由（两个真实缺陷的形状）：
 * <ul>
 *   <li>register 的 account → credential → membership 三步写若没有同一事务，中间崩溃留下的
 *       "有账号没凭据"死号会让登录名被永久占住；</li>
 *   <li>支付订单的"订单 + 任务 + 幂等占有 + 审计"、收款确认的"订单 CAS + 账本分录 + 事件"
 *       同理——任一半留在库里都是一条真实的资金差异，而且没有任何一处能自愈。</li>
 * </ul>
 *
 * <p>实现契约：
 * <ol>
 *   <li>action 内抛出的任何异常必须先回滚再<b>原样</b>穿透（禁止吞掉、禁止包装成框架异常
 *       掩盖 {@code ErrorCode}）；</li>
 *   <li>同一工作单元内的仓储语句必须真实共享同一事务（线程绑定连接）——只在 action 里
 *       调"看起来在同一事务"的方法是不够的；</li>
 *   <li>边界内不得包含外部调用（渠道 HTTP、对象存储、MQ）。用例里既有外呼又有落库时，
 *       只包裹落库那一段：事务跨越网络等待会把连接池变成串行队列，
 *       并且"渠道已受理但本地回滚"根本不是回滚能解决的问题。</li>
 * </ol>
 */
public interface UnitOfWork {

    /** 在同一事务内执行 action；正常返回即提交，抛异常即回滚并原样上抛。 */
    <T> T inTransaction(Supplier<T> action);

    /**
     * 当前线程是否已处于本端口发起的事务内（嵌套检测）。
     *
     * <p>存在理由（D-B15-001）：账本 {@code post} 的重试纪律是"重试只发生在最外层边界"——
     * 嵌套调用（用例套用例，如收款确认内落账）若就地重试，前次尝试落下的半笔分录没有回滚，
     * 重试会撞上自己刚插的唯一键被误判成"重放"、跳过检查点 CAS，留下账实分离。
     * 带边界语义的实现（{@code JooqUnitOfWork}、{@code MoneyLockContentionGuard}）按各自
     * 深度回答；透传/内存台架恒为 {@code false}（无事务边界即无嵌套）。
     */
    default boolean inTransaction() {
        return false;
    }

    /**
     * 注册"提交后执行"的回调（论坛 B2 尾巴：WS 直推等外部副作用移出事务）。
     *
     * <p>默认实现立即执行——透传/内存台架与无事务调用点的语义保持不变；生产实现
     * （如 {@code JooqUnitOfWork}）应在<b>事务成功提交后</b>按注册顺序执行，
     * 回滚时丢弃。事务内注册、事务外调用均合法：无活动事务 = 立即执行。
     */
    default void afterCommit(Runnable action) {
        action.run();
    }

    /**
     * 无事务边界的退化实现：<b>只允许</b>出现在内存测试台里。
     * 生产装配必须提供 {@code JooqUnitOfWork}，否则"原子性"退化为顺序写。
     */
    static UnitOfWork passthrough() {
        return Passthrough.INSTANCE;
    }

    /** 退化实现：直接执行，不提供任何回滚能力。 */
    final class Passthrough implements UnitOfWork {

        private static final Passthrough INSTANCE = new Passthrough();

        private Passthrough() {
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            return action.get();
        }
    }
}
