package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * {@link MoneyLockContentionGuard} 的判定与预算：这是"同幂等键 100 并发充值不得 500"
 * 的进程内一半——死锁在事务边界被有界重试吸收，预算耗尽以可重试 409 收场。
 * 真库上的另一半在 {@code V2ConcurrencyGuardIT}（真 MySQL + 真 HTTP，需 Docker）。
 */
@DisplayName("资金事务锁争用守卫")
class MoneyLockContentionGuardTest {

    private static final String DEADLOCK_TEXT = "Deadlock found when trying to get lock; try restarting transaction";

    /** 记录退避计划而不是真睡：单测不耗时，也顺带断言"每次重试前确实退避了"。 */
    private static final class Collector implements java.util.function.LongConsumer {

        private final List<Long> waits = new ArrayList<>();

        @Override
        public void accept(long value) {
            waits.add(value);
        }
    }

    /** 固定脚本的事务替身：按序抛出异常，脚本耗尽后返回受理序号。 */
    private static final class ScriptedUnitOfWork implements UnitOfWork {

        private final RuntimeException[] script;
        private int attempts;

        private ScriptedUnitOfWork(RuntimeException... script) {
            this.script = script;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            if (attempts < script.length) {
                attempts++;
                throw script[attempts - 1];
            }
            attempts++;
            return action.get();
        }
    }

    /** 永远在提交时被选为死锁受害者：动作已执行、事务却提交不了（预算耗尽路径的形状）。 */
    private static final class AlwaysDeadlockedUnitOfWork implements UnitOfWork {

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            action.get();
            throw new DeadlockLoserDataAccessException("commit",
                    new SQLException(DEADLOCK_TEXT, "40001", 1213));
        }
    }

    @Test
    @DisplayName("死锁（Spring 包装 1213）被有界重试吸收，第三次尝试拿到结果")
    void deadlockIsRetriedUntilSuccess() {
        Collector sleeps = new Collector();
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new ScriptedUnitOfWork(
                        new DeadlockLoserDataAccessException("tx1", new SQLException(DEADLOCK_TEXT, "40001", 1213)),
                        new DeadlockLoserDataAccessException("tx2", new SQLException(DEADLOCK_TEXT, "40001", 1213))),
                new long[]{10L, 20L, 40L, 80L}, sleeps);

        String result = guard.inTransaction(() -> "order-1");

        assertThat(result).isEqualTo("order-1");
        assertThat(sleeps.waits).as("两次失败各退避一次").containsExactly(10L, 20L);
    }

    @Test
    @DisplayName("锁等待超时（1205 / CannotAcquireLockException）同样按争用重试")
    void lockWaitTimeoutIsRetried() {
        Collector sleeps = new Collector();
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new ScriptedUnitOfWork(new CannotAcquireLockException(
                        "Lock wait timeout exceeded; try restarting transaction",
                        new SQLException("Lock wait timeout exceeded", "HY000", 1205))),
                new long[]{5L, 5L}, sleeps);

        Integer result = guard.inTransaction(() -> 42);

        assertThat(result).isEqualTo(42);
        assertThat(sleeps.waits).containsExactly(5L);
    }

    @Test
    @DisplayName("纯 jOOQ 包装（无 Spring 翻译器）按 cause 链里的 MySQL 1213 判定")
    void rawJooqWrappingIsClassifiedByCauseChain() {
        RuntimeException jooqShaped = new RuntimeException("执行失败",
                new SQLException(DEADLOCK_TEXT, "40001", 1213));
        Collector sleeps = new Collector();
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new ScriptedUnitOfWork(jooqShaped), new long[]{1L, 1L}, sleeps);

        assertThat(guard.inTransaction(() -> "ok")).isEqualTo("ok");
        assertThat(sleeps.waits).containsExactly(1L);
    }

    @Test
    @DisplayName("预算耗尽：稳定可重试 409（OPTIMISTIC_LOCK_CONFLICT），原始死锁作为 cause 保留")
    void exhaustedBudgetBecomesStableRetryable409() {
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new AlwaysDeadlockedUnitOfWork(), new long[]{1L}, __ -> {
                });

        assertThatThrownBy(() -> guard.inTransaction(() -> "unused"))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
                    assertThat(ex.httpStatus()).isEqualTo(409);
                    assertThat(ex.retryable()).as("客户端必须被告知可带同一把键重放").isTrue();
                    assertThat(ex.getCause()).as("排障必须能追溯到原始死锁")
                            .isInstanceOf(DeadlockLoserDataAccessException.class);
                });
    }

    @Test
    @DisplayName("领域拒绝不重试：余额不足这类失败重跑也不会成功")
    void domainRejectionsAreNotRetried() {
        Collector sleeps = new Collector();
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new ScriptedUnitOfWork(ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of("余额不足")),
                new long[]{1L, 1L, 1L}, sleeps);

        assertThatThrownBy(() -> guard.inTransaction(() -> "unused"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
        assertThat(sleeps.waits).as("零退避、零重试").isEmpty();
    }

    @Test
    @DisplayName("非争用的意外异常原样穿透，不烧重试预算也不被改写")
    void unexpectedErrorsPassThroughUntouched() {
        IllegalStateException bug = new IllegalStateException("空指针形态的编程错误");
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(
                new ScriptedUnitOfWork(bug), new long[]{1L, 1L}, __ -> {
                });

        assertThatThrownBy(() -> guard.inTransaction(() -> "unused")).isSameAs(bug);
    }

    @Test
    @DisplayName("重试重跑的是同一个动作：动作已执行但提交被死锁打断时，整笔动作重跑")
    void retryReexecutesTheSameAction() {
        List<Integer> executions = new ArrayList<>();
        UnitOfWork committedThenDeadlocked = new UnitOfWork() {
            private int calls;

            @Override
            public <T> T inTransaction(Supplier<T> action) {
                calls++;
                T result = action.get();
                if (calls == 1) {
                    throw new DeadlockLoserDataAccessException("commit",
                            new SQLException(DEADLOCK_TEXT, "40001", 1213));
                }
                return result;
            }
        };
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(committedThenDeadlocked,
                new long[]{0L}, __ -> {
                });

        String result = guard.inTransaction(() -> {
            executions.add(executions.size() + 1);
            return "run-" + executions.size();
        });

        assertThat(result).isEqualTo("run-2");
        assertThat(executions).as("第一次提交失败后动作整体重跑").containsExactly(1, 2);
    }

    @Test
    @DisplayName("嵌套调用直通：内层争用异常不在嵌套层重试，一路抛到最外层整笔重跑")
    void nestedContentionPropagatesToOuterBoundary() {
        List<Integer> outerRuns = new ArrayList<>();
        List<Integer> innerRuns = new ArrayList<>();
        // 直通型替身（无事务语义）：守卫的嵌套深度只由守卫自己识别。
        // （UnitOfWork 的抽象方法是泛型方法，不能以 lambda 表达，用匿名类。）
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(new UnitOfWork() {
            @Override
            public <T> T inTransaction(Supplier<T> action) {
                return action.get();
            }
        }, new long[]{0L, 0L}, __ -> {
        });

        assertThatThrownBy(() -> guard.inTransaction(() -> {
            outerRuns.add(outerRuns.size() + 1);
            guard.inTransaction(() -> {
                innerRuns.add(innerRuns.size() + 1);
                throw new DeadlockLoserDataAccessException("commit",
                        new SQLException(DEADLOCK_TEXT, "40001", 1213));
            });
            return "unused";
        })).isInstanceOfSatisfying(V2Exception.class, ex ->
                assertThat(ex.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));

        assertThat(outerRuns).as("外层预算 {0,0} = 3 次尝试").hasSize(3);
        assertThat(innerRuns).as("内层执行次数必须与外层一致（若嵌套层就地重试，内层会是 9 次）")
                .isEqualTo(outerRuns);
    }

    @Test
    @DisplayName("最外层重跑连嵌套段一起重来：提交阶段死锁后，用例从零重放")
    void outerRetryReRunsEntireUseCaseAfterCommitDeadlock() {
        // 直通型替身 + 动作末尾模拟"提交阶段死锁"：死锁标记必须由外层动作自己消费，
        // 不能放在共享替身里——嵌套的 delegate 调用会把它提前吃掉。
        java.util.concurrent.atomic.AtomicBoolean firstAttempt = new java.util.concurrent.atomic.AtomicBoolean(true);
        MoneyLockContentionGuard guard = new MoneyLockContentionGuard(new UnitOfWork() {
            @Override
            public <T> T inTransaction(Supplier<T> action) {
                return action.get();
            }
        }, new long[]{0L}, __ -> {
        });
        List<Integer> outerRuns = new ArrayList<>();
        List<Integer> innerRuns = new ArrayList<>();

        String result = guard.inTransaction(() -> {
            outerRuns.add(outerRuns.size() + 1);
            guard.inTransaction(() -> {
                innerRuns.add(innerRuns.size() + 1);
                return "inner";
            });
            if (firstAttempt.getAndSet(false)) {
                // 第一次：嵌套段已执行、事务提交时被选为死锁受害者（MySQL 整笔回滚）。
                throw new DeadlockLoserDataAccessException("commit",
                        new SQLException(DEADLOCK_TEXT, "40001", 1213));
            }
            return "outer-" + outerRuns.size();
        });

        assertThat(result).isEqualTo("outer-2");
        assertThat(outerRuns).containsExactly(1, 2);
        assertThat(innerRuns).as("用例重放必须连嵌套段一起重来，而不是只重放内层").containsExactly(1, 2);
    }
}
