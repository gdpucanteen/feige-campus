package com.feige.v2.infrastructure.db;

import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link UnitOfWork} 的 jOOQ 实现：以 {@link DSLContext} 的事务模板包裹应用层动作。
 *
 * <p>关键性质：同一 {@code DSLContext} 的所有仓储语句经事务提供者的线程绑定连接
 * 参与同一个事务——action 里对 account / credential / tenant_membership 的顺序写
 * 因此成为原子的：任一步抛异常，整个工作单元回滚并<b>原样</b>上抛
 * （jOOQ 对 RuntimeException 只回滚不包装，{@code ErrorCode.CONFLICT} 等领域异常
 * 不会在事务边界被改写成 500）。
 *
 * <p><b>嵌套采用"加入外层"语义</b>（等价于 Spring 的 PROPAGATION_REQUIRED）：用例套用例是常态
 * （结算里落账、收款确认里落账、退款受理里落账），而 jOOQ 的
 * {@code ThreadLocalTransactionProvider} <b>不支持嵌套事务</b>——内层一旦真的再开一个事务，
 * 它的 commit 会抛 {@code DataAccessException: Cannot commit transaction}，
 * 把本该原样上抛的领域异常整个顶掉（{@code MoneyTransactionAtomicityIT} 的收款确认用例实测）。
 * 旧注释写着"嵌套语义交给 jOOQ 的事务提供者（savepoint）"是错的，这里就是把那层幻觉实现补上。
 *
 * <p>深度记在本实例的 ThreadLocal 上：一个应用一个 {@code JooqUnitOfWork} Bean、一个 DSLContext，
 * 因此"是否已在事务里"的判断与真实的事务绑定连接同源；用后 {@code remove}，不把工作线程的槽位留着。
 * <b>约束</b>：同一条调用链上的所有服务必须共用<b>同一个实例</b>（生产由 Spring 单例 Bean 保证，
 * {@code V2InfrastructureConfiguration.unitOfWork} 是唯一出处）。两个实例各自记账，嵌套时都会
 * 以为自己是外层，于是又回到上面那个 {@code Cannot commit transaction}。
 */
public final class JooqUnitOfWork implements UnitOfWork {

    private static final Logger log = LoggerFactory.getLogger(JooqUnitOfWork.class);

    private final DSLContext dsl;
    private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);
    /** afterCommit 回调队列：最外层事务提交成功后按注册顺序执行，回滚即丢弃。 */
    private final ThreadLocal<java.util.List<Runnable>> afterCommitActions =
            ThreadLocal.withInitial(java.util.ArrayList::new);

    public JooqUnitOfWork(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean inTransaction() {
        return depth.get() > 0;
    }

    @Override
    public <T> T inTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        if (depth.get() > 0) {
            return action.get();
        }
        depth.set(1);
        boolean committed = false;
        try {
            T result = dsl.transactionResult(transactionContext -> action.get());
            committed = true;
            return result;
        } finally {
            java.util.List<Runnable> pending = afterCommitActions.get();
            afterCommitActions.remove();
            depth.remove();
            // 提交成功才执行回调；回滚路径丢弃（幽灵副作用比丢失副作用更危险）。
            // 回调彼此隔离且不得外溢（fullaudit-20261006 D-FA-032）：此刻事务已提交，
            // 回调抛错改写对外结果等于把已成功的操作报成 500；一个回调失败也不能吞掉排在其后的回调。
            if (committed) {
                for (Runnable pendingCallback : pending) {
                    try {
                        pendingCallback.run();
                    } catch (RuntimeException callbackFailure) {
                        log.error("afterCommit 回调失败（事务已提交，仅记录不外溢）；本轮共 {} 个回调",
                                pending.size(), callbackFailure);
                    }
                }
            }
        }
    }

    /** 事务内注册、提交后执行；无活动事务时立即执行（保持无事务调用点语义不变）。 */
    @Override
    public void afterCommit(Runnable action) {
        Objects.requireNonNull(action, "action");
        if (depth.get() > 0) {
            afterCommitActions.get().add(action);
        } else {
            action.run();
        }
    }
}
