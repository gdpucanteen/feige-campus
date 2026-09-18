package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.AccessTokenDraft;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 会话与令牌签发的共用协作对象（登录、刷新、切校三条路径必须给出同一套绑定关系）。
 *
 * <p>之所以独立成一个内部对象而不是复制三遍：会话到期时刻、refresh 有效期、access 声明里的
 * {@code tenantVersion}/{@code passwordVersion} 三者必须同源，任何一处少写一个字段，
 * 就会出现"令牌比会话活得久"或"切校后旧令牌仍被接受"。
 *
 * <p>公开仅为让 {@code identity.config} 的组装根能构造它；对外的用例入口只有三个应用服务。
 */
public final class SessionTokenIssuer {

    private final DeviceSessionRepository sessions;
    private final TokenIssuer tokens;
    private final TokenVerifier tokenVerifier;
    private final IdentityPolicy policy;
    private final TimeProvider time;
    private final DomainEventFactory ids;

    public SessionTokenIssuer(DeviceSessionRepository sessions,
                              TokenIssuer tokens,
                              TokenVerifier tokenVerifier,
                              IdentityPolicy policy,
                              TimeProvider time,
                              DomainEventFactory ids) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.tokens = Objects.requireNonNull(tokens, "tokens");
        this.tokenVerifier = Objects.requireNonNull(tokenVerifier, "tokenVerifier");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    /** 新登录：开一条新的会话族（族根 = 自身 sessionId）。 */
    IssuedTokens openFamily(Account account, Credential credential, TenantMembership membership,
                            DeviceDescriptor device) {
        Instant now = time.now();
        PublicId sessionId = ids.nextId();
        Instant absolute = now.plus(policy.sessionAbsoluteTtl());
        Instant sliding = now.plus(policy.refreshTokenTtl());
        Instant refreshExpiry = sliding.isBefore(absolute) ? sliding : absolute;
        TokenIssuer.IssuedRefreshToken refresh = tokens.issueRefreshToken(account.accountId(), sessionId,
                refreshExpiry);
        DeviceSession session = DeviceSession.openRoot(sessionId, account.accountId(), device.deviceId(),
                device.fingerprintHash(), device.label(), membership.schoolId(), membership.tenantVersion(),
                refresh.secretHash(), now, policy);
        requireSameLifetime(session, refresh);
        sessions.insert(session);
        return assemble(account, credential, membership, session, refresh, now);
    }

    /** refresh 轮换：旧会话带 {@code ROTATED} 撤销落库，重放检测正是依赖这一行仍然存在。 */
    IssuedTokens rotate(DeviceSession current, Account account, Credential credential,
                        TenantMembership membership) {
        return rotateInternal(current, account, credential, membership, membership.schoolId(),
                membership.tenantVersion());
    }

    /** 切校轮换：同一设备族内换绑到目标租户与新的 tenantVersion。 */
    IssuedTokens rotateForTenant(DeviceSession current, Account account, Credential credential,
                                 TenantMembership membership, long tenantVersion) {
        return rotateInternal(current, account, credential, membership, membership.schoolId(), tenantVersion);
    }

    private IssuedTokens rotateInternal(DeviceSession current, Account account, Credential credential,
                                         TenantMembership membership, long tenantId, long tenantVersion) {
        Instant now = time.now();
        PublicId nextSessionId = ids.nextId();
        TokenIssuer.IssuedRefreshToken refresh = tokens.issueRefreshToken(account.accountId(), nextSessionId,
                current.rotatedExpiryAt(now, policy));
        DeviceSession.SessionRotation rotation =
                tenantId == current.tenantId() && tenantVersion == current.tenantVersion()
                        ? current.rotate(nextSessionId, refresh.secretHash(), now, policy)
                        : current.rotateForTenant(nextSessionId, refresh.secretHash(), tenantId, tenantVersion,
                                now, policy);
        if (!rotation.active().expiresAt().equals(refresh.material().expiresAt())) {
            throw ErrorCode.INTERNAL_ERROR.of("refresh 令牌有效期与会话到期时刻不一致，拒绝签发");
        }
        sessions.update(rotation.retired(), current.version());
        sessions.insert(rotation.active());
        return assemble(account, credential, membership, rotation.active(), refresh, now);
    }

    void denyAccessToken(String tokenId, Instant notAfter) {
        if (tokenId != null && !tokenId.isBlank()) {
            tokenVerifier.revoke(tokenId, notAfter);
        }
    }

    /**
     * 族撤销：一条原子语句覆盖族内全部 ACTIVE 会话。
     *
     * <p>不需要逐个 access 令牌进拒绝清单——令牌校验会检查会话是否存活，
     * 会话一旦撤销，该会话签发出的所有 access 令牌在下一次请求即失效。
     */
    int revokeFamily(PublicId familyId, PublicId actorId, RevocationReason reason) {
        return sessions.revokeFamily(familyId, actorId, reason, time.now());
    }

    int revokeAllForAccount(PublicId accountId, PublicId actorId, RevocationReason reason) {
        return sessions.revokeAllForAccount(accountId, actorId, reason, time.now());
    }

    private IssuedTokens assemble(Account account, Credential credential, TenantMembership membership,
                                  DeviceSession session, TokenIssuer.IssuedRefreshToken refresh, Instant now) {
        AccessTokenDraft draft = new AccessTokenDraft(account.accountId(), session.sessionId(), session.tenantId(),
                session.tenantVersion(), credential.passwordVersion(), membership.role(), session.deviceId(), now,
                now.plus(policy.accessTokenTtl()));
        TokenIssuer.IssuedAccessToken access = tokens.issueAccessToken(draft);
        return new IssuedTokens(account.accountId(), session.sessionId(), session.familyId(), session.generation(),
                session.tenantId(), session.tenantVersion(), draft, access.tokenId(), access.material(),
                refresh.secretHash(), refresh.material(), now);
    }

    private static void requireSameLifetime(DeviceSession session, TokenIssuer.IssuedRefreshToken refresh) {
        if (!session.expiresAt().equals(refresh.material().expiresAt())) {
            throw ErrorCode.INTERNAL_ERROR.of("refresh 令牌有效期与会话到期时刻不一致，拒绝签发");
        }
    }
}
