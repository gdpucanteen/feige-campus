package com.feige.v2.identity.fakes;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 故障注入端口：委托给真实的内存替身，但可以在指定写语句上抛错，用来复现
 * BUG-02 的"多写之第二步失败"场景——断言第一步被回滚、没有半完成状态/审计。
 *
 * <p>异常统一用 {@link ErrorCode#INTERNAL_ERROR}（生产上等价于仓储/数据库故障：
 * 应用层不捕获、工作单元回滚后原样穿透），这样测试同时锁住"异常码不被事务边界改写"。
 */
public final class FaultInjectingPorts {

    private FaultInjectingPorts() {
    }

    /** 会话仓储故障注入：每个写方法可单独开关；读方法全部委托。 */
    public static final class FaultyDeviceSessions implements DeviceSessionRepository {

        private final DeviceSessionRepository delegate;

        public boolean failInsert;
        public boolean failUpdate;
        public boolean failRevokeFamily;
        public boolean failRevokeAll;

        public FaultyDeviceSessions(DeviceSessionRepository delegate) {
            this.delegate = Objects.requireNonNull(delegate, "delegate");
        }

        @Override
        public Optional<DeviceSession> findBySessionId(PublicId sessionId) {
            return delegate.findBySessionId(sessionId);
        }

        @Override
        public Optional<DeviceSession> findByRefreshTokenHash(String refreshTokenHash) {
            return delegate.findByRefreshTokenHash(refreshTokenHash);
        }

        @Override
        public List<DeviceSession> findByFamily(PublicId familyId) {
            return delegate.findByFamily(familyId);
        }

        @Override
        public List<DeviceSession> findByAccount(PublicId accountId) {
            return delegate.findByAccount(accountId);
        }

        @Override
        public DeviceSession insert(DeviceSession session) {
            if (failInsert) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟会话仓储 insert 失败（故障注入）");
            }
            return delegate.insert(session);
        }

        @Override
        public DeviceSession update(DeviceSession next, long expectedVersion) {
            if (failUpdate) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟会话仓储 update 失败（故障注入）");
            }
            return delegate.update(next, expectedVersion);
        }

        @Override
        public int revokeFamily(PublicId familyId, PublicId actorId, RevocationReason reason, Instant now) {
            if (failRevokeFamily) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟会话族撤销失败（故障注入）");
            }
            return delegate.revokeFamily(familyId, actorId, reason, now);
        }

        @Override
        public int revokeAllForAccount(PublicId accountId, PublicId actorId, RevocationReason reason, Instant now) {
            if (failRevokeAll) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟账号会话全撤销失败（故障注入）");
            }
            return delegate.revokeAllForAccount(accountId, actorId, reason, now);
        }
    }

    /** 审计端口故障注入：按动作/结果选择性失败，未命中时照常留痕。 */
    public static final class FailingAuditTrail implements AuditTrailPort {

        private final AuditTrailPort delegate;
        private Predicate<Fact> failWhen = fact -> false;

        public FailingAuditTrail(AuditTrailPort delegate) {
            this.delegate = Objects.requireNonNull(delegate, "delegate");
        }

        /** 命中 predicate 的审计行写入失败；不命中则委托。 */
        public void failWhen(Predicate<Fact> predicate) {
            this.failWhen = Objects.requireNonNull(predicate, "predicate");
        }

        @Override
        public void record(Fact fact) {
            if (failWhen.test(fact)) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟审计写入失败（故障注入）");
            }
            delegate.record(fact);
        }
    }

    /** access 令牌撤销清单故障注入：打开后 denyAccessToken 的写入失败。 */
    public static final class FailingTokenVerifier implements TokenVerifier {

        private final TokenVerifier delegate;

        public boolean failRevoke;

        public FailingTokenVerifier(TokenVerifier delegate) {
            this.delegate = Objects.requireNonNull(delegate, "delegate");
        }

        @Override
        public Optional<TokenClaims> verify(String accessTokenValue) {
            return delegate.verify(accessTokenValue);
        }

        @Override
        public boolean isRevoked(String tokenId, Instant now) {
            return delegate.isRevoked(tokenId, now);
        }

        @Override
        public void revoke(String tokenId, Instant notAfter) {
            if (failRevoke) {
                throw ErrorCode.INTERNAL_ERROR.of("模拟令牌黑名单写入失败（故障注入）");
            }
            delegate.revoke(tokenId, notAfter);
        }
    }
}
