package com.feige.v2.infrastructure.db.money;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 资金事务的锁争用守卫：包住 {@link JooqUnitOfWork}，把 MySQL 1213（死锁）/1205（锁等待超时）
 * 在<b>进程内有界重试</b>吸收掉；重试预算耗尽才以稳定的可重试 409 交还调用方——
 * 绝不让死锁以 {@code INTERNAL_ERROR}(500) 的面目泄漏到客户端（W2-E2E-P0-3）。
 *
 * <p><b>为什么在事务边界重试是安全的</b>：争用失败时 jOOQ 已把整笔事务回滚，
 * 重跑同一个动作是从零开始的一次完整用例，不存在"接着半笔资金事实继续写"的形态。
 * 充值下单重跑时，幂等占有（{@code idempotency_record} 先 INSERT 撞 1062 再当前读）会把
 * 同一把 {@code Idempotency-Key} 收敛到赢家已提交的那一张订单——重试者变成重放者，
 * 拿到同一个订单号，这就是"同键并发恰好一张订单、一个订单号"在进程内的最后一道兜底。
 *
 * <p><b>统一锁顺序</b>（资金事务内所有写路径共同遵守，跨用例不出现反序）：
 * <pre>
 *   idempotency_record（幂等占有，唯一键竞争）
 *     → callback_inbox / payment_order / refund_order / settlement_record（业务单与收件）
 *       → money_ledger_entry（分录追加）→ ledger_account（余额检查点 CAS，平台科目在前、用户科目在后）
 *         → wallet_projection_receipt + wallet_account（读模型投影）
 *           → durable_job / outbox / audit（事件与留痕）
 * </pre>
 * 同一用例内两张账的先后由分录腿的给出顺序决定（先平台备付金、后用户/担保户），
 * 不同用例之间不存在"先用户后平台"的路径，因此不构成锁环。本守卫不改变顺序，
 * 只负责把残余的 1213/1205 争用变成"回滚重跑"，让顺序纪律不必依赖零失误。
 *
 * <p>只包资金上下文：交易/内容等上下文的争用语义归各自域负责。嵌套事务（用例套用例）
 * 的重试只发生在外层边界：守卫用 ThreadLocal 深度识别嵌套调用并<b>直通不捕获</b>，
 * 内层 {@code JooqUnitOfWork} 同样直通，争用异常因此一路抛到最外层守卫，由它回滚整笔、
 * 完整重跑用例——绝不出现"只重试半截用例"（MySQL 1213 回滚的是整个事务，
 * 就地重试内层会把半截用例接在已回滚的外层事务后面，留下不同步的半笔资金事实）。
 */
public final class MoneyLockContentionGuard implements UnitOfWork {

    /**
     * 默认退避序列（毫秒）：{0,20,40,80,160}，共 6 次尝试（首次 + 5 次重试）。
     * 同键风暴的收敛靠幂等占有的唯一键竞争而不是靠睡眠，因此这里只给"短抖动吸收"量级，
     * 不做长退避——预算耗尽说明争用已经持续到需要人工/对账介入的量级。
     */
    private static long[] defaultBackoffMillis() {
        return new long[]{0L, 20L, 40L, 80L, 160L};
    }

    private final UnitOfWork delegate;
    private final long[] backoffMillis;
    private final LongConsumer sleeper;
    /**
     * 守卫自己的嵌套深度（与本实例被共享的程度同源：一个资金上下文一个守卫）。
     * 深度 &gt; 0 说明当前线程已在本守卫发起的事务里（用例套用例的常态：
     * {@code handleCallback} → {@code ledger.post}），此时必须直通——
     * 见 {@link #inTransaction} 内注释。
     */
    private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);

    public MoneyLockContentionGuard(UnitOfWork delegate) {
        this(delegate, defaultBackoffMillis(), MoneyLockContentionGuard::sleepMillis);
    }

    /** 测试入口：退避序列与睡眠动作可替换（单测收集退避计划而不是真睡）。 */
    MoneyLockContentionGuard(UnitOfWork delegate, long[] backoffMillis, LongConsumer sleeper) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.backoffMillis = requireBackoff(backoffMillis);
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    private static long[] requireBackoff(long[] backoffMillis) {
        Objects.requireNonNull(backoffMillis, "backoffMillis");
        if (backoffMillis.length == 0) {
            throw new IllegalArgumentException("退避序列不得为空（首元素是首次重试前的等待）");
        }
        for (long wait : backoffMillis) {
            if (wait < 0) {
                throw new IllegalArgumentException("退避等待必须 >= 0，实际 " + wait);
            }
        }
        return Arrays.copyOf(backoffMillis, backoffMillis.length);
    }

    private static void sleepMillis(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            // 被打断说明进程在退出/重启：这不是可重试的争用，如实按内部中止上抛（500 只属于这一类
            // 非争用路径；争用本身的失败见 inTransaction 的可重试 409）。
            throw ErrorCode.INTERNAL_ERROR.of("资金事务重试等待被中断", interrupted);
        }
    }

    /**
     * 边界内可"回滚重跑"的失败：MySQL 1213/1205 争用，以及账本检查点 CAS 的乐观锁冲突。
     * 后者来自 {@code LedgerApplicationService.post} 嵌套守卫时的直通上抛（D-B15-001）：
     * 账本不再就地重试半截分录，冲突一律交给本守卫整笔回滚后完整重跑用例——两者对客户端的
     * 动作指引一致（带同一把 Idempotency-Key 重放），预算耗尽后共用同一个可重试 409。
     */
    private static boolean retryableAtBoundary(RuntimeException ex) {
        if (LockContentions.isLockContention(ex)) {
            return true;
        }
        return ex instanceof V2Exception v2 && v2.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT;
    }

    @Override
    public boolean inTransaction() {
        // 守卫自身处于重试边界（depth>0），或被包住的实现已在意外的更外层边界里。
        // 账本 post 嵌套守卫时据此识别"已在事务内"，把冲突上抛到这里统一回滚重跑（D-B15-001）。
        return depth.get() > 0 || delegate.inTransaction();
    }

    @Override
    public <T> T inTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        if (depth.get() > 0) {
            // 嵌套调用（用例套用例）必须直通，绝不就地重试：MySQL 1213 回滚的是整个事务，
            // 而不只最内层语句。若在这里把争用吞掉重试半截用例，重试的写入会接在
            // "已被服务端回滚"的外层事务之后提交——留下分录已落而订单/收件行丢失的
            // 不同步半笔事实。争用异常必须一路抛到最外层守卫，由它回滚整笔并完整重跑。
            return delegate.inTransaction(action);
        }
        RuntimeException lastContention = null;
        try {
            for (int attempt = 0; attempt <= backoffMillis.length; attempt++) {
                if (attempt > 0) {
                    sleeper.accept(backoffMillis[attempt - 1]);
                }
                depth.set(1);
                try {
                    return delegate.inTransaction(action);
                } catch (RuntimeException ex) {
                    if (!retryableAtBoundary(ex)) {
                        throw ex;
                    }
                    lastContention = ex;
                }
            }
            // 预算耗尽：不泄漏 SQL 异常细节（消息里有索引/锁信息），给客户端一个稳定可重试的 409，
            // 与账本检查点 CAS 失败共用同一个错误码——客户端动作一致：带同一把 Idempotency-Key 重放。
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    "资金事务在数据库锁争用下重试 " + backoffMillis.length + " 次仍未成功，请携带同一 Idempotency-Key 稍后重试",
                    lastContention);
        } finally {
            depth.remove();
        }
    }
}
