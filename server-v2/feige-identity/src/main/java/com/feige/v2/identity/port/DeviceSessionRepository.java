package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.kernel.id.PublicId;

/**
 * 设备会话仓储端口。
 *
 * <p>refresh 明文永不落库：本端口只接受与返回 {@code refreshTokenHash}。
 * {@link #revokeFamily} 必须是单条原子语句（{@code WHERE family_id = ? AND status = 'ACTIVE'}），
 * 逐条读改写会让重放攻击者在撤销完成前继续用族里另一个 refresh。
 */
public interface DeviceSessionRepository {

    Optional<DeviceSession> findBySessionId(PublicId sessionId);

    /** 重放检测入口：同一个哈希可能命中已撤销的父会话，因此不能只查 ACTIVE。 */
    Optional<DeviceSession> findByRefreshTokenHash(String refreshTokenHash);

    /** 包含已撤销/已过期的族成员，用于审计"这条族里发生过几次轮换"。 */
    List<DeviceSession> findByFamily(PublicId familyId);

    List<DeviceSession> findByAccount(PublicId accountId);

    DeviceSession insert(DeviceSession session);

    DeviceSession update(DeviceSession next, long expectedVersion);

    /** @return 实际被撤销的会话数 */
    int revokeFamily(PublicId familyId, PublicId actorId, RevocationReason reason, Instant now);

    int revokeAllForAccount(PublicId accountId, PublicId actorId, RevocationReason reason, Instant now);
}
