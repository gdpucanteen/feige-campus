package com.feige.v2.infrastructure.db;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * {@link JooqUnitOfWork} 的事务边界契约（在真库 IT 之外的快速回归）：
 * 动作内语句经同一连接执行、返回值透传、领域异常<b>原样</b>穿透
 * （事务边界改写异常等于把稳定 409 变成 500）。物理回滚由 RegisterAtomicityVerticalSliceIT 证明。
 */
class JooqUnitOfWorkTest {

    private static List<String> executed = new ArrayList<>();

    private static DSLContext mockDsl() {
        executed = new ArrayList<>();
        MockDataProvider provider = context -> {
            executed.add(context.sql());
            return new MockResult[] {new MockResult(1)};
        };
        return DSL.using(new MockConnection(provider), SQLDialect.MYSQL);
    }

    @Test
    @DisplayName("正常路径：动作返回值透传，动作内语句真实执行")
    void returnsActionValueAndExecutesStatements() {
        DSLContext dsl = mockDsl();
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);

        int affected = unitOfWork.inTransaction(() -> dsl.insertInto(DSL.table(DSL.name("t")))
                .set(DSL.field(DSL.name("c")), 1).execute());

        assertThat(affected).isEqualTo(1);
        assertThat(executed).hasSize(1);
        assertThat(executed.get(0)).containsIgnoringCase("insert into");
    }

    @Test
    @DisplayName("领域异常原样穿透：CONFLICT 不被事务边界包装或改写")
    void domainExceptionPropagatesUnchanged() {
        DSLContext dsl = mockDsl();
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        V2Exception conflict = ErrorCode.CONFLICT.of("登录名已被占用");
        AtomicBoolean statementRan = new AtomicBoolean(false);

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> unitOfWork.inTransaction(() -> {
                    dsl.insertInto(DSL.table(DSL.name("t"))).set(DSL.field(DSL.name("c")), 1).execute();
                    statementRan.set(true);
                    throw conflict;
                }))
                .isSameAs(conflict);

        assertThat(statementRan).isTrue();
    }

    @Test
    @DisplayName("空动作被拒绝：静默接受 null 等于给调用方一个假装成功的空事务")
    void rejectsNullAction() {
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(mockDsl());

        assertThatExceptionOfType(NullPointerException.class)
                .isThrownBy(() -> unitOfWork.inTransaction(null));
    }

    @Test
    @DisplayName("afterCommit 回调彼此隔离：首笔回调抛错不外溢（事务已提交，改写对外结果等于把成功操作报成 500）、后续回调继续执行")
    void afterCommitCallbacksAreIsolated() {
        DSLContext dsl = mockDsl();
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        AtomicBoolean secondRan = new AtomicBoolean(false);

        String result = unitOfWork.inTransaction(() -> {
            unitOfWork.afterCommit(() -> {
                throw new IllegalStateException("投递时连接抖动");
            });
            unitOfWork.afterCommit(() -> secondRan.set(true));
            return "ok";
        });

        assertThat(result).as("回调失败不得吞掉已提交事务的返回值").isEqualTo("ok");
        assertThat(secondRan).as("首个回调的失败不得跳过排在其后的回调").isTrue();
    }

    @Test
    @DisplayName("回滚路径丢弃回调：动作抛错后已注册的 afterCommit 不得执行（幽灵副作用比丢失更危险）")
    void rollbackDiscardsCallbacks() {
        DSLContext dsl = mockDsl();
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        AtomicBoolean callbackRan = new AtomicBoolean(false);
        V2Exception conflict = ErrorCode.CONFLICT.of("登录名已被占用");

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> unitOfWork.inTransaction(() -> {
                    unitOfWork.afterCommit(() -> callbackRan.set(true));
                    throw conflict;
                }))
                .isSameAs(conflict);

        assertThat(callbackRan).isFalse();
    }
}
