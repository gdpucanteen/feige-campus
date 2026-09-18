package com.feige.v2.infrastructure.security;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * access 令牌撤销清单。
 *
 * <p>access 令牌是无状态的，但"登出/封禁/改密/切校/重放族撤销"必须在令牌自然过期前生效，
 * 因此需要一份按 jti 索引的短周期清单。清单只存 jti 与过期时刻，不存载荷。
 */
public interface TokenRevocationStore {

    void revoke(String tokenId, Instant notAfter, String reason);

    boolean isRevoked(String tokenId, Instant now);

    /** 到期条目回收；返回删除数量，供运维看板与告警使用。 */
    int purgeExpired(Instant now);

    /** 测试与单实例开发用实现；生产使用 jOOQ 实现（重启与多副本都不会丢条目）。 */
    final class InMemory implements TokenRevocationStore {

        private final ConcurrentMap<String, Instant> entries = new ConcurrentHashMap<>();

        @Override
        public void revoke(String tokenId, Instant notAfter, String reason) {
            entries.put(Objects.requireNonNull(tokenId, "tokenId"), Objects.requireNonNull(notAfter, "notAfter"));
        }

        @Override
        public boolean isRevoked(String tokenId, Instant now) {
            Instant notAfter = entries.get(tokenId);
            return notAfter != null && !now.isAfter(notAfter);
        }

        @Override
        public int purgeExpired(Instant now) {
            int before = entries.size();
            entries.entrySet().removeIf(entry -> now.isAfter(entry.getValue()));
            return before - entries.size();
        }

        public int size() {
            return entries.size();
        }

        public Optional<Instant> notAfterOf(String tokenId) {
            return Optional.ofNullable(entries.get(tokenId));
        }
    }
}
