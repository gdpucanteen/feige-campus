package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.identity.domain.PasswordResetChallenge;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 忘记密码挑战存储端口（实现在 feige-infrastructure）。
 *
 * <p>并发不变量：{@link #replaceIfStatus} 按"期望状态"收窄写入——两个并发 confirm 只有一个
 * 能把 PENDING 换成 CONSUMED，答案错误计数不会丢更新；期望状态不匹配返回 false，
 * 由应用层翻译成"挑战已失效"，绝不静默覆盖。
 */
public interface PasswordResetChallengeStore {

    PasswordResetChallenge insert(PasswordResetChallenge challenge);

    Optional<PasswordResetChallenge> find(PublicId challengeId);

    /** CAS 状态迁移：仅当当前状态等于 {@code expected} 时写入 {@code next}。 */
    boolean replaceIfStatus(PublicId challengeId, String expected, PasswordResetChallenge next);

    /** 删除已终结（CONSUMED/INVALIDATED）或已过期的行（尽力而为）。 */
    void purgeFinished(Instant now);

    final class InMemory implements PasswordResetChallengeStore {

        private final Map<PublicId, PasswordResetChallenge> rows = new ConcurrentHashMap<>();

        @Override
        public PasswordResetChallenge insert(PasswordResetChallenge challenge) {
            if (rows.putIfAbsent(challenge.challengeId(), challenge) != null) {
                throw ErrorCode.CONFLICT.of("重置挑战标识重复: " + challenge.challengeId());
            }
            return challenge;
        }

        @Override
        public Optional<PasswordResetChallenge> find(PublicId challengeId) {
            return Optional.ofNullable(rows.get(challengeId));
        }

        @Override
        public boolean replaceIfStatus(PublicId challengeId, String expected, PasswordResetChallenge next) {
            PasswordResetChallenge current = rows.get(challengeId);
            if (current == null || !expected.equals(current.status())) {
                return false;
            }
            return rows.replace(challengeId, current, Objects.requireNonNull(next, "next"));
        }

        @Override
        public void purgeFinished(Instant now) {
            rows.values().removeIf(row -> !PasswordResetChallenge.STATUS_PENDING.equals(row.status())
                    || row.expiredAt(now));
        }

        /** 测试观测用：当前存活行数。 */
        public int size() {
            return rows.size();
        }
    }
}
