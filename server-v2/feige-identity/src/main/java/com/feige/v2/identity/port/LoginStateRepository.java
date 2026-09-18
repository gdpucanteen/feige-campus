package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 登录失败计数与锁定的持久化端口（{@code principal_login_state}，V8）。
 *
 * <p>实现方契约（三条都是硬性的，真库 IT 会逐条验证）：
 * <ol>
 *   <li><b>条件更新并检查影响行数</b>：递增必须带版本（CAS）谓词，0 行受影响视为并发冲突，
 *       重读后按最新行重新计算再试；禁止"读-算-写"裸奔，也禁止用 INSERT IGNORE 的
 *       "0 行受影响"伪装冲突语义。</li>
 *   <li><b>首行插入显式处理唯一键冲突</b>：并发首败时两个实例都会尝试 INSERT，
 *       冲突方必须转回条件更新路径，而不是吞掉或抛 500。</li>
 *   <li><b>锁定判定只认本端口读出的持久化状态</b>：计数落在库里多实例共享，
 *       重启不归零；内存/进程内实现只允许出现在测试装配里。</li>
 * </ol>
 */
public interface LoginStateRepository {

    /**
     * 原子记一次失败：达到 {@code policy.maxFailedAttempts()} 时置 {@code locked_until} 并清零计数。
     *
     * <p>返回落库后的最新状态；锁定期内调用直接原样返回当前状态（不累计、不写入）。
     * 并发失败共享同一预算：实现内部以 CAS + 重读重试收敛，<b>不得</b>向调用方抛
     * {@code OPTIMISTIC_LOCK_CONFLICT} 打断登录失败路径（那会把攻击面变成可用性事故）。
     */
    PrincipalLoginState recordFailure(PublicId accountId, long tenantId, LoginLockPolicy policy, Instant now);

    /**
     * 成功登录清零：计数与 {@code locked_until} 一并清除。
     *
     * @return 是否确实清掉了一条已存在的失败状态（从未失败过的账号返回 false，属正常路径）
     */
    boolean resetOnSuccess(PublicId accountId);

    /** 读当前状态；无行 = 该账号从未失败过。锁定判定必须走这里，而不是凭据行上的读模型快照。 */
    Optional<PrincipalLoginState> findByAccount(PublicId accountId);

    /**
     * 不落库的内存实现：<b>只允许</b>出现在内存测试台与迁移期的既有真库竖切片装配里——
     * 进程重启即清零的失败计数等于给攻击者无限重试预算，生产装配必须提供
     * {@code JooqLoginStateRepository}。
     */
    static LoginStateRepository inMemory() {
        return new InMemory();
    }

    /** 与真库同语义的内存版：CAS + 重读重试，锁定窗口内不累计。 */
    final class InMemory implements LoginStateRepository {

        private static final int MAX_CAS_RETRIES = 8;

        private final Map<PublicId, PrincipalLoginState> rows = new ConcurrentHashMap<>();

        @Override
        public PrincipalLoginState recordFailure(PublicId accountId, long tenantId, LoginLockPolicy policy,
                                                 Instant now) {
            for (int retry = 0; retry <= MAX_CAS_RETRIES; retry++) {
                PrincipalLoginState current = rows.get(accountId);
                if (current == null) {
                    PrincipalLoginState first = PrincipalLoginState.firstFailure(accountId, tenantId, now);
                    if (rows.putIfAbsent(accountId, first) == null) {
                        return first;
                    }
                    continue;
                }
                if (current.isLockedAt(now)) {
                    return current;
                }
                PrincipalLoginState next = current.afterFailure(now, policy);
                if (rows.replace(accountId, current, next)) {
                    return next;
                }
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("登录失败计数 " + accountId + " 并发冲突：重试已用尽");
        }

        @Override
        public boolean resetOnSuccess(PublicId accountId) {
            for (int retry = 0; retry <= MAX_CAS_RETRIES; retry++) {
                PrincipalLoginState current = rows.get(accountId);
                if (current == null) {
                    return false;
                }
                if (rows.replace(accountId, current, current.cleared())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public Optional<PrincipalLoginState> findByAccount(PublicId accountId) {
            return Optional.ofNullable(rows.get(accountId));
        }

        public int size() {
            return rows.size();
        }
    }
}
