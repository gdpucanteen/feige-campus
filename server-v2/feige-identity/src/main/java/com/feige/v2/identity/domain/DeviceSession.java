package com.feige.v2.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 设备会话（refresh token 的服务端事实）。
 *
 * <p>安全模型：
 * <ul>
 *   <li>refresh 明文只在签发瞬间返回一次，本聚合只保存其哈希（{@code refreshTokenHash}），
 *       仓储按哈希查会话；库被拖走也拿不到可用的 refresh。</li>
 *   <li>每次轮换都留下 {@code parentSessionId} 与 {@code generation}，形成一条会话族
 *       （{@code familyId} = 族根 sessionId）。已被轮换掉的父会话的哈希再次出现即为重放，
 *       此时整族撤销——因为攻击者可能已经拿到过同一个族里的任意一个未用 refresh。</li>
 *   <li>会话绑定签发时的 {@code tenantId}/{@code tenantVersion}：切校后旧租户的会话立即失去意义。</li>
 * </ul>
 *
 * <p>{@code deviceFingerprint} 存的是设备指纹的不可逆散列，原始指纹不得进入 domain。
 */
public record DeviceSession(
        PublicId sessionId,
        PublicId familyId,
        PublicId parentSessionId,
        PublicId accountId,
        String deviceId,
        String deviceFingerprint,
        String deviceLabel,
        long tenantId,
        long tenantVersion,
        String refreshTokenHash,
        int generation,
        SessionStatus status,
        PublicId revokedBy,
        RevocationReason revokedReason,
        Instant issuedAt,
        Instant expiresAt,
        Instant absoluteExpiresAt,
        Instant lastUsedAt,
        Instant revokedAt,
        long version) {

    public DeviceSession {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(familyId, "familyId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(absoluteExpiresAt, "absoluteExpiresAt");
        DomainGuard.requireMaxLength(deviceId, 128, ErrorCode.VALIDATION_FAILED, "设备标识");
        DomainGuard.requireText(refreshTokenHash, ErrorCode.VALIDATION_FAILED, "refresh 令牌哈希");
        DomainGuard.requireText(deviceFingerprint, ErrorCode.VALIDATION_FAILED, "设备指纹散列");
        if (generation < 1) {
            throw new IllegalStateException("会话代次必须 >= 1");
        }
        if (expiresAt.isAfter(absoluteExpiresAt)) {
            throw new IllegalStateException("会话到期时间不得晚于绝对到期时间");
        }
        if (status == SessionStatus.REVOKED && revokedReason == null) {
            throw new IllegalStateException("撤销会话必须记录原因");
        }
        if (version < 1) {
            throw new IllegalStateException("DeviceSession version 必须 >= 1");
        }
    }

    public static DeviceSession openRoot(PublicId sessionId,
                                         PublicId accountId,
                                         String deviceId,
                                         String deviceFingerprint,
                                         String deviceLabel,
                                         long tenantId,
                                         long tenantVersion,
                                         String refreshTokenHash,
                                         Instant now,
                                         IdentityPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        Instant absoluteExpiresAt = now.plus(policy.sessionAbsoluteTtl());
        return new DeviceSession(sessionId, sessionId, null, accountId, deviceId, deviceFingerprint, deviceLabel,
                tenantId, tenantVersion, refreshTokenHash, 1, SessionStatus.ACTIVE, null, null,
                now, capped(now.plus(policy.refreshTokenTtl()), absoluteExpiresAt), absoluteExpiresAt, now, null, 1L);
    }

    /**
     * 轮换：父会话作废并留下子会话；子会话继承族根、设备与绝对到期时间。
     *
     * <p>父会话已撤销时抛 {@code AUTH_REFRESH_REPLAY}，已过期时抛 {@code AUTH_TOKEN_EXPIRED}。
     */
    public SessionRotation rotate(PublicId nextSessionId,
                                  String nextRefreshTokenHash,
                                  Instant now,
                                  IdentityPolicy policy) {
        return rotateInternal(nextSessionId, nextRefreshTokenHash, now, policy, tenantId, tenantVersion);
    }

    /** 切校时复用同一设备族，但把会话绑到新租户与新的 tenantVersion 上。 */
    public SessionRotation rotateForTenant(PublicId nextSessionId,
                                           String nextRefreshTokenHash,
                                           long nextTenantId,
                                           long nextTenantVersion,
                                           Instant now,
                                           IdentityPolicy policy) {
        return rotateInternal(nextSessionId, nextRefreshTokenHash, now, policy, nextTenantId, nextTenantVersion);
    }

    /**
     * 轮换后子会话的到期时刻：与 {@link #rotate} 内部使用同一计算，
     * 签发方据此给出与落库会话完全一致的 refresh 有效期（两者不一致会让令牌比会话活得久）。
     */
    public Instant rotatedExpiryAt(Instant now, IdentityPolicy policy) {
        return capped(now.plus(policy.effectiveRefreshTtl(Duration.between(now, absoluteExpiresAt))),
                absoluteExpiresAt);
    }

    private SessionRotation rotateInternal(PublicId nextSessionId,
                                           String nextRefreshTokenHash,
                                           Instant now,
                                           IdentityPolicy policy,
                                           long nextTenantId,
                                           long nextTenantVersion) {
        Objects.requireNonNull(nextSessionId, "nextSessionId");
        Objects.requireNonNull(now, "now");
        DomainGuard.requireState(status == SessionStatus.ACTIVE, ErrorCode.AUTH_REFRESH_REPLAY,
                "会话族 " + familyId + " 的会话代次 " + generation + " 已被使用或撤销");
        DomainGuard.requireState(!expiresAt.isBefore(now) && !absoluteExpiresAt.isBefore(now),
                ErrorCode.AUTH_TOKEN_EXPIRED, "刷新令牌已过期");
        DeviceSession retired = new DeviceSession(sessionId, familyId, parentSessionId, accountId, deviceId,
                deviceFingerprint, deviceLabel, tenantId, tenantVersion, refreshTokenHash, generation,
                SessionStatus.REVOKED, accountId, RevocationReason.ROTATED, issuedAt, expiresAt, absoluteExpiresAt,
                now, now, version + 1);
        Instant childExpiry = rotatedExpiryAt(now, policy);
        DeviceSession child = new DeviceSession(nextSessionId, familyId, sessionId, accountId, deviceId,
                deviceFingerprint, deviceLabel, nextTenantId, nextTenantVersion, nextRefreshTokenHash,
                generation + 1, SessionStatus.ACTIVE, null, null, now, childExpiry, absoluteExpiresAt, now, null, 1L);
        return new SessionRotation(retired, child);
    }

    /** 严格撤销：已撤销会抛冲突，用于管理端/用户端单个吊销。 */
    public DeviceSession revoke(PublicId actorId, RevocationReason reason, Instant now) {
        DomainGuard.requireState(status == SessionStatus.ACTIVE, ErrorCode.CONFLICT, "会话已撤销");
        return revokedInstance(actorId, reason, now);
    }

    /** 幂等撤销：族撤销与登出的附带效果使用，已撤销时返回空。 */
    public Optional<DeviceSession> tryRevoke(PublicId actorId, RevocationReason reason, Instant now) {
        return status == SessionStatus.ACTIVE
                ? Optional.of(revokedInstance(actorId, reason, now))
                : Optional.empty();
    }

    private DeviceSession revokedInstance(PublicId actorId, RevocationReason reason, Instant now) {
        Objects.requireNonNull(reason, "reason");
        return new DeviceSession(sessionId, familyId, parentSessionId, accountId, deviceId, deviceFingerprint,
                deviceLabel, tenantId, tenantVersion, refreshTokenHash, generation, SessionStatus.REVOKED,
                actorId, reason, issuedAt, expiresAt, absoluteExpiresAt, lastUsedAt,
                Objects.requireNonNull(now, "now"), version + 1);
    }

    public boolean isActive(Instant now) {
        return status == SessionStatus.ACTIVE && !isExpired(now);
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt) || !now.isBefore(absoluteExpiresAt);
    }

    public boolean belongsTo(PublicId candidateAccountId) {
        return accountId.equals(candidateAccountId);
    }

    /** 设备绑定校验：refresh 明文离开原设备（指纹变化）时按重放处理。 */
    public boolean sameDevice(DeviceDescriptor other) {
        Objects.requireNonNull(other, "other");
        return deviceId.equals(other.deviceId()) && deviceFingerprint.equals(other.fingerprintHash());
    }

    public boolean sameFamilyAs(PublicId candidateFamilyId) {
        return familyId.equals(candidateFamilyId);
    }

    /** 族根即本会话：轮换链上的任何成员都能回答"我是第几代"。 */
    public boolean isFamilyRoot() {
        return parentSessionId == null;
    }

    public DeviceSession touch(Instant now) {
        return new DeviceSession(sessionId, familyId, parentSessionId, accountId, deviceId, deviceFingerprint,
                deviceLabel, tenantId, tenantVersion, refreshTokenHash, generation, status, revokedBy,
                revokedReason, issuedAt, expiresAt, absoluteExpiresAt, now, revokedAt, version + 1);
    }

    private static Instant capped(Instant sliding, Instant absolute) {
        return sliding.isBefore(absolute) ? sliding : absolute;
    }

    /**
     * @param retired  已用完的父会话（必须落库，重放检测依赖它的存在）
     * @param active   新会话
     */
    public record SessionRotation(DeviceSession retired, DeviceSession active) {

        public SessionRotation {
            Objects.requireNonNull(retired, "retired");
            Objects.requireNonNull(active, "active");
            if (!active.parentSessionId().equals(retired.sessionId())) {
                throw new IllegalStateException("子会话必须记录父会话以支持重放检测");
            }
        }
    }

    @Override
    public String toString() {
        // refresh 哈希本身是"等价于口令"的东西：拿到它就等于能刷新会话，不进日志。
        return "DeviceSession{" + sessionId + ", family=" + familyId + ", gen=" + generation
                + ", status=" + status + ", tenant=" + tenantId + "@" + tenantVersion + '}';
    }
}
