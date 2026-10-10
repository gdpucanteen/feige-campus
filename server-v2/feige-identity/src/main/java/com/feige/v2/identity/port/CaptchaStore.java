package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 图形验证码存储端口（实现在 feige-infrastructure）。
 *
 * <p>两条并发不变量：
 * <ul>
 *   <li>{@link #consume}：{@code consumed_at} 从 NULL 到时刻的 CAS，两个并发请求只有一个成功——
 *       一次性语义（答对作废、答错同样作废）靠这条保证，否则同一验证码可被并发重放；</li>
 *   <li>{@link #purgeExpired}：清理是尽力而为的卫生动作，失败不得影响签发主路径。</li>
 * </ul>
 */
public interface CaptchaStore {

    CaptchaChallenge insert(CaptchaChallenge challenge);

    Optional<CaptchaChallenge> find(PublicId captchaId);

    /** CAS 消费：{@code consumed_at IS NULL → now}；返回 false 表示已被并发请求消费或不存在。 */
    boolean consume(PublicId captchaId, Instant now);

    /** 删除已消费或已过期的行（尽力而为，不参与判定）。 */
    void purgeExpired(Instant now);

    /** 单实例/测试实现；生产使用 jOOQ 实现（多实例共享同一张表）。 */
    final class InMemory implements CaptchaStore {

        private final Map<PublicId, CaptchaChallenge> rows = new ConcurrentHashMap<>();

        @Override
        public CaptchaChallenge insert(CaptchaChallenge challenge) {
            if (rows.putIfAbsent(challenge.captchaId(), challenge) != null) {
                throw ErrorCode.CONFLICT.of("验证码标识重复: " + challenge.captchaId());
            }
            return challenge;
        }

        @Override
        public Optional<CaptchaChallenge> find(PublicId captchaId) {
            return Optional.ofNullable(rows.get(captchaId));
        }

        @Override
        public boolean consume(PublicId captchaId, Instant now) {
            CaptchaChallenge current = rows.get(captchaId);
            if (current == null || current.consumed()) {
                return false;
            }
            return rows.replace(captchaId, current, current.consume(now));
        }

        @Override
        public void purgeExpired(Instant now) {
            rows.values().removeIf(row -> row.consumed() || row.expiredAt(now));
        }
    }
}
