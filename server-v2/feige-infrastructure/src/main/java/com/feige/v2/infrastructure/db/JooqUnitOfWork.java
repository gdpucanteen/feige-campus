package com.feige.v2.infrastructure.db;

import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.identity.port.UnitOfWork;
import org.jooq.DSLContext;

/**
 * {@link UnitOfWork} 的 jOOQ 实现：以 {@link DSLContext} 的事务模板包裹应用层动作。
 *
 * <p>关键性质：同一 {@code DSLContext} 的所有仓储语句经事务提供者的线程绑定连接
 * 参与同一个事务——action 里对 account / credential / tenant_membership 的顺序写
 * 因此成为原子的：任一步抛异常，整个工作单元回滚并<b>原样</b>上抛
 * （jOOQ 对 RuntimeException 只回滚不包装，{@code ErrorCode.CONFLICT} 等领域异常
 * 不会在事务边界被改写成 500）。
 *
 * <p>嵌套语义交给 jOOQ 的事务提供者（savepoint）；应用层的 register 只有一层边界，
 * 不依赖嵌套行为。
 */
public final class JooqUnitOfWork implements UnitOfWork {

    private final DSLContext dsl;

    public JooqUnitOfWork(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public <T> T inTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        return dsl.transactionResult(transactionContext -> action.get());
    }
}
