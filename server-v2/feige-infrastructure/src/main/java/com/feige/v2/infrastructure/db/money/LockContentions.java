package com.feige.v2.infrastructure.db.money;

import java.sql.SQLException;

import com.feige.v2.kernel.error.V2Exception;

/**
 * "这次失败到底是不是数据库锁争用"——资金侧只有这一个判定点（与 {@link DuplicateKeys}
 * 对 1062 的做法同款：沿 cause 链走，而不是只看最外层类型）。
 *
 * <p>覆盖两种包装，取决于 DSLContext 的事务提供者怎么翻译 SQLException：
 * <ul>
 *   <li>Spring 翻译器注册时：MySQL 1213（死锁受害者）→ {@code DeadlockLoserDataAccessException}，
 *       1205（锁等待超时）→ {@code CannotAcquireLockException}——两者都是
 *       {@code PessimisticLockingFailureException} 的子类，按父类一并认定；</li>
 *   <li>纯 jOOQ 包装时：{@code org.jooq.exception.DataAccessException} 里包着原始
 *       {@code SQLException}——按 MySQL 错误号 1213/1205 认定。</li>
 * </ul>
 * 消息文案作为最后兜底，避免换个驱动包装类就漏判。
 *
 * <p>这两类失败与 {@code OPTIMISTIC_LOCK_CONFLICT} 同属"可恢复争用"：事务已被整笔回滚，
 * 重跑同一个用例不会留下半笔资金事实；调用方（{@link MoneyLockContentionGuard}）据此决定
 * 有界重试。领域拒绝（{@code V2Exception}，如余额不足、状态机拒绝）不是争用，绝不重试。
 */
final class LockContentions {

    /** MySQL 死锁（当前事务被选为受害者，整笔回滚）。 */
    private static final int MYSQL_DEADLOCK = 1213;
    /** MySQL 锁等待超时（默认只回滚语句；我们的事务边界会把整笔一起回滚）。 */
    private static final int MYSQL_LOCK_WAIT_TIMEOUT = 1205;

    private static final String[] DEADLOCK_MARKERS = {
            "Deadlock found when trying to get lock",
            "Lock wait timeout exceeded",
    };

    private LockContentions() {
    }

    static boolean isLockContention(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof V2Exception) {
                // 已经是领域判定（余额不足/状态拒绝/幂等冲突…）：不是争用，重试改变不了结局。
                return false;
            }
            if (current instanceof org.springframework.dao.PessimisticLockingFailureException) {
                return true;
            }
            if (current instanceof SQLException sql
                    && (sql.getErrorCode() == MYSQL_DEADLOCK || sql.getErrorCode() == MYSQL_LOCK_WAIT_TIMEOUT)) {
                return true;
            }
            String message = current.getMessage();
            if (message != null) {
                for (String marker : DEADLOCK_MARKERS) {
                    if (message.contains(marker)) {
                        return true;
                    }
                }
            }
            if (current.getCause() == current) {
                break;   // 防御自引用 cause 造成的死循环
            }
        }
        return false;
    }
}
