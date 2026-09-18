package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireInstant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireWidth;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code device_session} 的 jOOQ 仓储：refresh 轮换与重放吊销的事实表。
 *
 * <p>三条实现要点：
 * <ol>
 *   <li>{@code refresh_token_hash} 是 {@code CHAR(64)} 唯一索引，本身就是不可逆摘要，
 *       因此不加密、也不出现在任何日志字段里；端口只收发哈希，明文永不进本类。</li>
 *   <li>{@link #revokeFamily} 与 {@link #revokeAllForAccount} 是<b>单条</b>原子语句
 *       （{@code WHERE ... AND status = 'ACTIVE'}），并同时 {@code version = version + 1}：
 *       逐条读—改—写会让重放攻击者在撤销完成前继续用族里另一个 refresh；而不 bump 版本
 *       又会让并发的单个 {@code update} 把撤销结果覆盖回去。</li>
 *   <li>{@code status} 是判定依据（{@code revoked_at} 只记时刻），过期不单独建状态：
 *       {@code expires_at}/{@code absolute_expires_at} 是事实，是否可用由 {@code TimeProvider} 现算。</li>
 * </ol>
 *
 * <p>{@code rotated_at}（V1 {@code NOT NULL}）在聚合里没有对应字段：轮换事实已经由
 * {@code generation} + {@code parent_session_id} + {@code revoke_reason = 'ROTATED'} 完整表达，
 * 因此写入时按"被撤销就记撤销时刻，否则记签发时刻"填充占位值，读取时忽略该列。
 * V9 没把它改成 NULL，是遗留列（V10 候选：{@code DROP COLUMN rotated_at}）。
 * {@code client_minimum_version} 同理不属于会话聚合，本类不写。
 */
public final class JooqDeviceSessionRepository implements DeviceSessionRepository {

    private static final Table<?> SESSION = table(name("device_session"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> DEVICE_FINGERPRINT = field(name("device_fingerprint"), String.class);
    private static final Field<String> REFRESH_TOKEN_HASH = field(name("refresh_token_hash"), String.class);
    private static final Field<byte[]> PARENT_SESSION_ID = field(name("parent_session_id"), byte[].class);
    private static final Field<byte[]> FAMILY_ID = field(name("family_id"), byte[].class);
    private static final Field<LocalDateTime> ISSUED_AT = field(name("issued_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> ROTATED_AT = field(name("rotated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<String> REVOKE_REASON = field(name("revoke_reason"), String.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<String> DEVICE_ID = field(name("device_id"), String.class);
    private static final Field<String> DEVICE_LABEL = field(name("device_label"), String.class);
    private static final Field<Long> TENANT_VERSION = field(name("tenant_version"), Long.class);
    private static final Field<Integer> GENERATION = field(name("generation"), Integer.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<LocalDateTime> ABSOLUTE_EXPIRES_AT =
            field(name("absolute_expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_USED_AT = field(name("last_used_at"), LocalDateTime.class);
    private static final Field<byte[]> REVOKED_BY = field(name("revoked_by"), byte[].class);

    /** 会话族原子撤销写入的目标状态。 */
    private static final String ACTIVE = SessionStatus.ACTIVE.name();

    private static final int HASH_WIDTH = 64;
    private static final int FINGERPRINT_WIDTH = 128;
    private static final int DEVICE_ID_WIDTH = 128;
    private static final int DEVICE_LABEL_WIDTH = 64;
    private static final int REASON_WIDTH = 64;

    /**
     * 会话的显式投影。刻意不读 {@code rotated_at} 与 {@code client_minimum_version}：
     * 前者只是 V1 遗留的 NOT NULL 占位列，后者不属于会话聚合。
     */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, DEVICE_FINGERPRINT, REFRESH_TOKEN_HASH,
            PARENT_SESSION_ID, FAMILY_ID, ISSUED_AT, EXPIRES_AT, REVOKED_AT, REVOKE_REASON, VERSION, DEVICE_ID,
            DEVICE_LABEL, TENANT_VERSION, GENERATION, STATUS, ABSOLUTE_EXPIRES_AT, LAST_USED_AT, REVOKED_BY};

    private final DSLContext dsl;

    public JooqDeviceSessionRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<DeviceSession> findBySessionId(PublicId sessionId) {
        Objects.requireNonNull(sessionId, "sessionId");
        return fetchOne(fieldCondition(ID, UuidBytes.toBytes(sessionId.uuid())));
    }

    @Override
    public Optional<DeviceSession> findByRefreshTokenHash(String refreshTokenHash) {
        if (refreshTokenHash == null || refreshTokenHash.isBlank()) {
            return Optional.empty();
        }
        // 重放检测入口：命中已撤销的父会话也要返回，所以不加 status 谓词。
        return fetchOne(REFRESH_TOKEN_HASH.eq(refreshTokenHash));
    }

    @Override
    public List<DeviceSession> findByFamily(PublicId familyId) {
        Objects.requireNonNull(familyId, "familyId");
        return dsl.select(COLUMNS).from(SESSION)
                .where(FAMILY_ID.eq(UuidBytes.toBytes(familyId.uuid())))
                .orderBy(ID.asc())
                .fetch(JooqDeviceSessionRepository::map);
    }

    @Override
    public List<DeviceSession> findByAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.select(COLUMNS).from(SESSION)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .orderBy(ID.asc())
                .fetch(JooqDeviceSessionRepository::map);
    }

    @Override
    public DeviceSession insert(DeviceSession session) {
        Objects.requireNonNull(session, "session");
        requireFreshVersion(session.version(), "设备会话", session.sessionId());
        try {
            dsl.insertInto(SESSION)
                    .set(ID, UuidBytes.toBytes(session.sessionId().uuid()))
                    .set(TENANT_ID, session.tenantId())
                    .set(ACCOUNT_ID, UuidBytes.toBytes(session.accountId().uuid()))
                    .set(DEVICE_FINGERPRINT, requireWidth(session.deviceFingerprint(), FINGERPRINT_WIDTH,
                    "device_fingerprint", "设备会话"))
                    .set(REFRESH_TOKEN_HASH, requireWidth(session.refreshTokenHash(), HASH_WIDTH,
                    "refresh_token_hash", "设备会话"))
                    .set(PARENT_SESSION_ID, bytes(session.parentSessionId()))
                    .set(FAMILY_ID, UuidBytes.toBytes(session.familyId().uuid()))
                    .set(ISSUED_AT, utc(session.issuedAt()))
                    .set(EXPIRES_AT, utc(session.expiresAt()))
                    .set(ROTATED_AT, utc(rotatedAtOf(session)))
                    .set(REVOKED_AT, utc(session.revokedAt()))
                    .set(REVOKE_REASON, revokeReasonOf(session))
                    .set(VERSION, session.version())
                    .set(DEVICE_ID, requireWidth(session.deviceId(), DEVICE_ID_WIDTH, "device_id", "设备会话"))
                    .set(DEVICE_LABEL, IdentityValues.truncate(session.deviceLabel(), DEVICE_LABEL_WIDTH))
                    .set(TENANT_VERSION, session.tenantVersion())
                    .set(GENERATION, session.generation())
                    .set(STATUS, session.status().name())
                    .set(ABSOLUTE_EXPIRES_AT, utc(session.absoluteExpiresAt()))
                    .set(LAST_USED_AT, utc(session.lastUsedAt()))
                    .set(REVOKED_BY, bytes(session.revokedBy()))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                throw ErrorCode.CONFLICT.of("设备会话 " + session.sessionId()
                        + " 写入被唯一索引拒绝（id 或 uk_session_refresh 冲突）：同一 refresh 哈希不得签发两个会话");
        }
        return session;
    }

    @Override
    public DeviceSession update(DeviceSession next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectedVersion + 1, "设备会话", next.sessionId());
        int affected = dsl.update(SESSION)
                .set(TENANT_ID, next.tenantId())
                .set(ACCOUNT_ID, UuidBytes.toBytes(next.accountId().uuid()))
                .set(DEVICE_FINGERPRINT, requireWidth(next.deviceFingerprint(), FINGERPRINT_WIDTH,
                        "device_fingerprint", "设备会话"))
                .set(REFRESH_TOKEN_HASH, requireWidth(next.refreshTokenHash(), HASH_WIDTH,
                        "refresh_token_hash", "设备会话"))
                .set(PARENT_SESSION_ID, bytes(next.parentSessionId()))
                .set(FAMILY_ID, UuidBytes.toBytes(next.familyId().uuid()))
                .set(ISSUED_AT, utc(next.issuedAt()))
                .set(EXPIRES_AT, utc(next.expiresAt()))
                .set(ROTATED_AT, utc(rotatedAtOf(next)))
                .set(REVOKED_AT, utc(next.revokedAt()))
                .set(REVOKE_REASON, revokeReasonOf(next))
                .set(DEVICE_ID, requireWidth(next.deviceId(), DEVICE_ID_WIDTH, "device_id", "设备会话"))
                .set(DEVICE_LABEL, IdentityValues.truncate(next.deviceLabel(), DEVICE_LABEL_WIDTH))
                .set(TENANT_VERSION, next.tenantVersion())
                .set(GENERATION, next.generation())
                .set(STATUS, next.status().name())
                .set(ABSOLUTE_EXPIRES_AT, utc(next.absoluteExpiresAt()))
                .set(LAST_USED_AT, utc(next.lastUsedAt()))
                .set(REVOKED_BY, bytes(next.revokedBy()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.sessionId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("设备会话 " + next.sessionId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    @Override
    public int revokeFamily(PublicId familyId, PublicId actorId, RevocationReason reason, Instant now) {
        Objects.requireNonNull(familyId, "familyId");
        return bulkRevoke(fieldCondition(FAMILY_ID, UuidBytes.toBytes(familyId.uuid())), actorId, reason, now);
    }

    @Override
    public int revokeAllForAccount(PublicId accountId, PublicId actorId, RevocationReason reason, Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        return bulkRevoke(fieldCondition(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid())), actorId, reason, now);
    }

    /**
     * 族撤销/全设备撤销共用的单条原子语句。
     *
     * <p>{@code status = 'ACTIVE'} 既是过滤条件也是并发保护：两个并发撤销互相只会看到对方撤销后的行，
     * 返回数相加不会超过族内 ACTIVE 会话数；已撤销/已过期的成员不被改写，审计里的
     * {@code revoked_at} 保持首次撤销时刻。
     */
    private int bulkRevoke(org.jooq.Condition scope, PublicId actorId, RevocationReason reason, Instant now) {
        Objects.requireNonNull(reason, "reason");
        Instant at = Objects.requireNonNull(now, "now");
        return dsl.update(SESSION)
                .set(STATUS, SessionStatus.REVOKED.name())
                .set(REVOKED_BY, bytes(Objects.requireNonNull(actorId, "actorId")))
                .set(REVOKE_REASON, reason.name())
                .set(REVOKED_AT, utc(at))
                .set(ROTATED_AT, utc(at))
                // 裸列自增：jOOQ 的动态 Field<Long> 拿不到 NumberField 的算术方法，这里用 SQL 模板表达式。
                .set(VERSION, field("version + 1", Long.class))
                .where(scope)
                .and(STATUS.eq(ACTIVE))
                .execute();
    }

    static DeviceSession map(Record row) {
        PublicId sessionId = requireColumn(id(row.get(ID)), "id", "设备会话", null);
        PublicId accountId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "设备会话", sessionId);
        String status = requireColumn(row.get(STATUS), "status", "设备会话", sessionId);
        String reason = row.get(REVOKE_REASON);
        return new DeviceSession(sessionId,
                requireColumn(id(row.get(FAMILY_ID)), "family_id", "设备会话", sessionId),
                id(row.get(PARENT_SESSION_ID)),
                accountId,
                requireColumn(row.get(DEVICE_ID), "device_id", "设备会话", sessionId),
                requireColumn(row.get(DEVICE_FINGERPRINT), "device_fingerprint", "设备会话", sessionId),
                row.get(DEVICE_LABEL),
                requireColumn(row.get(TENANT_ID), "tenant_id", "设备会话", sessionId),
                requireColumn(row.get(TENANT_VERSION), "tenant_version", "设备会话", sessionId),
                requireColumn(row.get(REFRESH_TOKEN_HASH), "refresh_token_hash", "设备会话", sessionId),
                requireColumn(row.get(GENERATION), "generation", "设备会话", sessionId),
                SessionStatus.valueOf(status.trim().toUpperCase(Locale.ROOT)),
                id(row.get(REVOKED_BY)),
                reason == null || reason.isBlank() ? null : RevocationReason.valueOf(reason.trim()
                        .toUpperCase(Locale.ROOT)),
                requireInstant(row.get(ISSUED_AT), "issued_at", "设备会话", sessionId),
                requireInstant(row.get(EXPIRES_AT), "expires_at", "设备会话", sessionId),
                requireInstant(row.get(ABSOLUTE_EXPIRES_AT), "absolute_expires_at", "设备会话", sessionId),
                IdentityValues.instant(row.get(LAST_USED_AT)),
                IdentityValues.instant(row.get(REVOKED_AT)),
                requireColumn(row.get(VERSION), "version", "设备会话", sessionId));
    }

    /** {@code rotated_at} 的占位写：见类注释——真正的轮换事实是 generation + parent_session_id。 */
    static Instant rotatedAtOf(DeviceSession session) {
        return session.revokedAt() != null ? session.revokedAt() : session.issuedAt();
    }

    /** {@code revoke_reason} 与 {@code status} 必须同步：非 REVOKED 的行不得留下原因，否则撤销原因会漂在轮换之后。 */
    static String revokeReasonOf(DeviceSession session) {
        return session.status() == SessionStatus.REVOKED && session.revokedReason() != null
                ? session.revokedReason().name()
                : null;
    }

    private Optional<DeviceSession> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(SESSION)
                .where(condition)
                .limit(1)
                .fetch(JooqDeviceSessionRepository::map)
                .stream()
                .findFirst();
    }

    private static org.jooq.Condition fieldCondition(Field<byte[]> column, byte[] value) {
        return column.eq(value);
    }
}
