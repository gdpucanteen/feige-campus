package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqDeviceSessionRepository} 的 SQL 与映射断言。
 *
 * <p>安全语义优先：族撤销必须是<b>一条</b>语句、按哈希查会话必须能看到已撤销的父会话、
 * refresh 哈希与设备指纹一律不加密也不出现在 SQL 之外的地方。
 */
class JooqDeviceSessionRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> DEVICE_FINGERPRINT = field(name("device_fingerprint"), String.class);
    private static final Field<String> REFRESH_TOKEN_HASH = field(name("refresh_token_hash"), String.class);
    private static final Field<byte[]> PARENT_SESSION_ID = field(name("parent_session_id"), byte[].class);
    private static final Field<byte[]> FAMILY_ID = field(name("family_id"), byte[].class);
    private static final Field<LocalDateTime> ISSUED_AT = field(name("issued_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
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

    private static final Field<?>[] ROW = {ID, TENANT_ID, ACCOUNT_ID, DEVICE_FINGERPRINT, REFRESH_TOKEN_HASH,
            PARENT_SESSION_ID, FAMILY_ID, ISSUED_AT, EXPIRES_AT, REVOKED_AT, REVOKE_REASON, VERSION, DEVICE_ID,
            DEVICE_LABEL, TENANT_VERSION, GENERATION, STATUS, ABSOLUTE_EXPIRES_AT, LAST_USED_AT, REVOKED_BY};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String HASH = "a".repeat(64);
    private static final String FINGERPRINT = "b".repeat(64);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqDeviceSessionRepository repository = new JooqDeviceSessionRepository(db.dsl());

    private static DeviceSession root(PublicId sessionId, PublicId accountId, long tenantId) {
        return DeviceSession.openRoot(sessionId, accountId, "device-1", FINGERPRINT, "iPhone 15", tenantId, 3L,
                HASH, T0, IdentityPolicy.standard());
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /**
     * 按仓储投影的列顺序把一个聚合摊成一行。
     *
     * <p>"原样往返"的用例必须写回聚合真正持有的值：手填的 {@code UTC_T0} 会让
     * {@code expires_at}/{@code absolute_expires_at} 与聚合不一致，测出来的是"映射读错了列"，
     * 而实际上错的是那行测试数据。
     */
    private static Object[] row(DeviceSession session) {
        return new Object[] {UuidBytes.toBytes(session.sessionId().uuid()), session.tenantId(),
                UuidBytes.toBytes(session.accountId().uuid()), session.deviceFingerprint(),
                session.refreshTokenHash(), IdentityValues.bytes(session.parentSessionId()),
                UuidBytes.toBytes(session.familyId().uuid()), utc(session.issuedAt()), utc(session.expiresAt()),
                utc(session.revokedAt()),
                session.revokedReason() == null ? null : session.revokedReason().name(), session.version(),
                session.deviceId(), session.deviceLabel(), session.tenantVersion(), session.generation(),
                session.status().name(), utc(session.absoluteExpiresAt()), utc(session.lastUsedAt()),
                IdentityValues.bytes(session.revokedBy())};
    }

    @Test
    @DisplayName("族根会话原样往返：family_id 等于自身、父指针为空、代次为 1")
    void mapsFamilyRoot() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        DeviceSession session = root(sessionId, accountId, 7L);
        db.enqueueRows(ROW, row(session));

        DeviceSession loaded = repository.findBySessionId(sessionId).orElseThrow();

        assertThat(loaded.sessionId()).isEqualTo(sessionId);
        assertThat(loaded.familyId()).isEqualTo(sessionId);
        assertThat(loaded.isFamilyRoot()).isTrue();
        assertThat(loaded.generation()).isEqualTo(1);
        assertThat(loaded.status()).isEqualTo(SessionStatus.ACTIVE);
        assertThat(loaded.tenantId()).isEqualTo(7L);
        assertThat(loaded.tenantVersion()).isEqualTo(3L);
        assertThat(loaded.issuedAt()).isEqualTo(session.issuedAt());
        assertThat(loaded.expiresAt()).isEqualTo(session.expiresAt());
        assertThat(loaded.absoluteExpiresAt()).isEqualTo(session.absoluteExpiresAt());
        assertThat(loaded.lastUsedAt()).isEqualTo(session.lastUsedAt());
        assertThat(loaded.revokedBy()).isNull();
        assertThat(loaded.isActive(T0.plusSeconds(60))).isTrue();
        assertThat(loaded.sameDevice(new DeviceDescriptor("device-1", FINGERPRINT, null))).isTrue();
        assertThat(db.wherePart()).contains("`id` = ?");
    }

    @Test
    @DisplayName("已撤销的族成员也读得回来，且带撤销人与原因")
    void mapsRevokedMember() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        PublicId familyId = PublicId.random();
        PublicId parent = PublicId.random();
        PublicId revoker = PublicId.random();
        // revoked_by 是 BINARY(16)：这里原先手填了一个 UTC_T0，jOOQ 把 LocalDateTime 塞进 byte[]
        // 槽位后读回来就是一个 version 3 的假 UUID，PublicId 直接拒收（PublicId 只接受 UUIDv7）。
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(sessionId.uuid()), 8L,
                UuidBytes.toBytes(accountId.uuid()), FINGERPRINT, HASH, UuidBytes.toBytes(parent.uuid()),
                UuidBytes.toBytes(familyId.uuid()), UTC_T0, UTC_T0, UTC_T0, "ROTATED", 2L, "device-1", "iPhone 15",
                1L, 2, "REVOKED", UTC_T0, UTC_T0, UuidBytes.toBytes(revoker.uuid())});

        DeviceSession loaded = repository.findBySessionId(sessionId).orElseThrow();

        assertThat(loaded.status()).isEqualTo(SessionStatus.REVOKED);
        assertThat(loaded.revokedReason()).isEqualTo(RevocationReason.ROTATED);
        assertThat(loaded.revokedAt()).isEqualTo(T0);
        assertThat(loaded.revokedBy()).isEqualTo(revoker);
        assertThat(loaded.parentSessionId()).isEqualTo(parent);
        assertThat(loaded.sameFamilyAs(familyId)).isTrue();
        assertThat(loaded.isFamilyRoot()).isFalse();
    }

    @Test
    @DisplayName("按哈希查会话：走 uk_session_refresh 等值，不加状态谓词（重放检测要能命中已撤销的父会话）")
    void lookupByRefreshHashIsStatusAgnostic() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(sessionId.uuid()), 9L,
                UuidBytes.toBytes(accountId.uuid()), FINGERPRINT, HASH, null, UuidBytes.toBytes(sessionId.uuid()),
                UTC_T0, UTC_T0, UTC_T0, "REFRESH_REPLAY", 3L, "device-1", null, 1L, 1, "REVOKED", UTC_T0, null,
                UuidBytes.toBytes(accountId.uuid())});

        DeviceSession replayed = repository.findByRefreshTokenHash(HASH).orElseThrow();

        assertThat(replayed.status()).isEqualTo(SessionStatus.REVOKED);
        assertThat(replayed.revokedReason()).isEqualTo(RevocationReason.REFRESH_REPLAY);
        assertThat(db.wherePart()).contains("`refresh_token_hash` = ?");
        assertThat(db.wherePart()).as("不得按状态收窄，也不得用 LIKE").doesNotContain("status").doesNotContain("like");
        assertThat(db.lastBindings()[0]).isEqualTo(HASH);
    }

    @Test
    @DisplayName("空白哈希不查库：重放检测入口对脏输入直接给空")
    void blankHashSkipsQuery() {
        assertThat(repository.findByRefreshTokenHash(null)).isEmpty();
        assertThat(repository.findByRefreshTokenHash("  ")).isEmpty();
        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("insert 写满会话列；uk_session_refresh 命中时 0 行转 CONFLICT")
    void insertIsInsertOnly() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.insert(root(sessionId, accountId, 10L));

        assertThat(db.lastSql()).containsIgnoringCase("insert into `device_session`");
        assertThat(db.lastBindings()).contains(
                UuidBytes.toBytes(sessionId.uuid()), 10L, UuidBytes.toBytes(accountId.uuid()), FINGERPRINT, HASH);

        db.enqueueDuplicateKey("uk_session_refresh");
        assertRejected(ErrorCode.CONFLICT, "uk_session_refresh", () -> repository.insert(root(sessionId, accountId,
                10L)));
    }

    @Test
    @DisplayName("update：SET version = expected + 1，WHERE id = ? AND version = ?")
    void updateBindsVersionPredicate() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(1);
        DeviceSession session = root(sessionId, accountId, 11L);
        DeviceSession revoked = session.revoke(accountId, RevocationReason.LOGOUT, T0.plusSeconds(30));

        repository.update(revoked, session.version());

        assertThat(db.setPart()).contains("`version` = ?").contains("`status` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).containsSubsequence(revoked.status().name(), 2L,
                UuidBytes.toBytes(sessionId.uuid()), 1L);
    }

    @Test
    @DisplayName("零影响行数报乐观锁冲突并点名会话")
    void updateThrowsOnCasConflict() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(0);
        DeviceSession session = root(sessionId, accountId, 12L);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "设备会话 " + sessionId,
                () -> repository.update(session.touch(T0.plusSeconds(5)), session.version()));
    }

    @Test
    @DisplayName("revokeFamily 是一条原子语句：WHERE family_id AND status = 'ACTIVE' 且行版本自增")
    void revokeFamilyIsSingleAtomicStatement() {
        PublicId familyId = PublicId.random();
        PublicId actor = PublicId.random();
        db.enqueueUpdateCount(3);
        int before = db.statementCount();

        int revoked = repository.revokeFamily(familyId, actor, RevocationReason.REFRESH_REPLAY, T0);

        assertThat(revoked).isEqualTo(3);
        assertThat(db.statementCount() - before).as("逐条读改写会让攻击者在撤销完成前继续用族里另一个 refresh")
                .isEqualTo(1);
        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("update `device_session` set");
        assertThat(sql).doesNotContain("select");
        assertThat(db.setPart()).contains("`status` = ?").contains("version + 1");
        assertThat(db.wherePart()).contains("`family_id` = ?").contains("`status` = ?");
        // SET 的第一个绑定就是目标状态 REVOKED（status 与 WHERE 里的 ACTIVE 一样走绑定，不拼字面量），
        // 其后依次是 revoked_by / revoke_reason / revoked_at / rotated_at，最后才是 WHERE 的两个条件。
        assertThat(db.lastBindings()).containsExactly("REVOKED", UuidBytes.toBytes(actor.uuid()), "REFRESH_REPLAY",
                UTC_T0, UTC_T0, UuidBytes.toBytes(familyId.uuid()), "ACTIVE");
    }

    @Test
    @DisplayName("revokeAllForAccount 按账号收窄，同样一条语句")
    void revokeAllForAccountIsSingleStatement() {
        PublicId accountId = PublicId.random();
        PublicId actor = PublicId.random();
        db.enqueueUpdateCount(2);
        int before = db.statementCount();

        assertThat(repository.revokeAllForAccount(accountId, actor, RevocationReason.PASSWORD_ROTATED, T0))
                .isEqualTo(2);
        assertThat(db.statementCount() - before).isEqualTo(1);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`status` = ?");
        // 与 revokeFamily 同一套绑定顺序：SET 首位是目标状态 REVOKED。
        assertThat(db.lastBindings()).containsExactly("REVOKED", UuidBytes.toBytes(actor.uuid()), "PASSWORD_ROTATED",
                UTC_T0, UTC_T0, UuidBytes.toBytes(accountId.uuid()), "ACTIVE");
    }

    @Test
    @DisplayName("族与账号列表按 id 排序：轮换链的时间序由 UUIDv7 给出，不在 Java 里重排")
    void listsAreOrderedById() {
        PublicId familyId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW);
        repository.findByFamily(familyId);
        assertThat(db.wherePart()).contains("`family_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` asc");

        db.enqueueRows(ROW);
        repository.findByAccount(accountId);
        assertThat(db.wherePart()).contains("`account_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` asc");
    }

    @Test
    @DisplayName("rotated_at 是 V1 遗留占位列：被撤销时取撤销时刻，否则取签发时刻")
    void rotatedAtPlaceholder() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        DeviceSession session = root(sessionId, accountId, 13L);
        assertThat(JooqDeviceSessionRepository.rotatedAtOf(session)).isEqualTo(T0);

        Instant later = T0.plus(Duration.ofMinutes(4));
        DeviceSession revoked = session.revoke(accountId, RevocationReason.LOGOUT, later);
        assertThat(JooqDeviceSessionRepository.rotatedAtOf(revoked)).isEqualTo(later);
        assertThat(JooqDeviceSessionRepository.revokeReasonOf(revoked)).isEqualTo("LOGOUT");
        assertThat(JooqDeviceSessionRepository.revokeReasonOf(session))
                .as("ACTIVE 行不得留下撤销原因，否则撤销事实会漂在轮换之后").isNull();
    }

    @Test
    @DisplayName("V9 新增列 device_id / absolute_expires_at 为 NULL 时报可定位错误")
    void nullV9ColumnFailsLoudly() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(sessionId.uuid()), 14L,
                UuidBytes.toBytes(accountId.uuid()), FINGERPRINT, HASH, null, UuidBytes.toBytes(sessionId.uuid()),
                UTC_T0, UTC_T0, null, null, 1L, null, null, 1L, 1, "ACTIVE", UTC_T0, null, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "device_id", () -> repository.findBySessionId(sessionId));
    }

    @Test
    @DisplayName("绝对到期缺失时同样报错：轮换上限不能靠 Java 兜默认值")
    void nullAbsoluteExpiryFailsLoudly() {
        PublicId sessionId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(sessionId.uuid()), 15L,
                UuidBytes.toBytes(accountId.uuid()), FINGERPRINT, HASH, null, UuidBytes.toBytes(sessionId.uuid()),
                UTC_T0, UTC_T0, null, null, 1L, "device-1", null, 1L, 1, "ACTIVE", null, null, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "absolute_expires_at", () -> repository.findBySessionId(sessionId));
    }

    @Test
    @DisplayName("列表映射逐行进行，不吞掉任何一代")
    void mapsEveryRowInFamily() {
        PublicId familyId = PublicId.random();
        PublicId accountId = PublicId.random();
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        db.enqueueRows(ROW,
                new Object[] {UuidBytes.toBytes(first.uuid()), 16L, UuidBytes.toBytes(accountId.uuid()), FINGERPRINT,
                        HASH, null, UuidBytes.toBytes(familyId.uuid()), UTC_T0, UTC_T0, UTC_T0, "ROTATED", 2L,
                        "device-1", null, 1L, 1, "REVOKED", UTC_T0, UTC_T0, UuidBytes.toBytes(accountId.uuid())},
                new Object[] {UuidBytes.toBytes(second.uuid()), 16L, UuidBytes.toBytes(accountId.uuid()), FINGERPRINT,
                        "c".repeat(64), UuidBytes.toBytes(first.uuid()), UuidBytes.toBytes(familyId.uuid()), UTC_T0,
                        UTC_T0, null, null, 1L, "device-1", null, 1L, 2, "ACTIVE", UTC_T0, UTC_T0, null});

        List<DeviceSession> loaded = repository.findByFamily(familyId);

        assertThat(loaded).hasSize(2);
        assertThat(loaded).extracting(DeviceSession::generation).containsExactly(1, 2);
        assertThat(loaded.get(1).parentSessionId()).isEqualTo(first);
    }
}
