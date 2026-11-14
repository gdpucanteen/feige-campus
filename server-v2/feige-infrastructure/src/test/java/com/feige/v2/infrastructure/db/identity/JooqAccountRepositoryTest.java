package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAccountRepository} 的 SQL 与映射断言。
 *
 * <p>核心是三件事：{@code credentialId} 只能靠 JOIN 回来（V9 刻意不加冗余列）、
 * MFA 密钥引用按行绑定 AAD 加密、以及注销墓碑必须读得回来。
 */
class JooqAccountRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("home_school_id"), Long.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("display_name"), String.class);
    private static final Field<Boolean> MFA_ENABLED = field(name("mfa_enabled"), Boolean.class);
    private static final Field<byte[]> MFA_SECRET_REF = field(name("mfa_secret_ref"), byte[].class);
    private static final Field<LocalDateTime> MFA_BOUND_AT = field(name("mfa_bound_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_LOGIN_AT = field(name("last_login_at"), LocalDateTime.class);
    private static final Field<byte[]> STATUS_CHANGED_BY = field(name("status_changed_by"), byte[].class);
    private static final Field<String> STATUS_REASON = field(name("status_reason"), String.class);
    private static final Field<LocalDateTime> BANNED_UNTIL = field(name("banned_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> RETENTION_UNTIL = field(name("retention_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> MUTED_UNTIL = field(name("muted_until"), LocalDateTime.class);
    private static final Field<String> MUTE_REASON = field(name("mute_reason"), String.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<byte[]> CREDENTIAL_ID = field(name("credential_id"), byte[].class);

    private static final Field<?>[] ROW = {ID, HOME_SCHOOL_ID, STATUS, DISPLAY_NAME, MFA_ENABLED, MFA_SECRET_REF,
            MFA_BOUND_AT, CREATED_AT, UPDATED_AT, LAST_LOGIN_AT, STATUS_CHANGED_BY, STATUS_REASON, BANNED_UNTIL, RETENTION_UNTIL,
            MUTED_UNTIL, MUTE_REASON, DELETED_AT, VERSION, CREDENTIAL_ID};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqAccountRepository repository = new JooqAccountRepository(db.dsl(), cipher);

    private Object[] row(Account account, byte[] credentialIdBytes, byte[] sealedRef) {
        return new Object[] {UuidBytes.toBytes(account.accountId().uuid()), account.tenantId(),
                account.status().name(), account.displayName(), account.mfaEnrolled(), sealedRef,
                JooqAccountRepositoryTest.utc(account.mfaBoundAt()), utc(account.createdAt()),
                utc(account.updatedAt()), utc(account.lastLoginAt()), IdentityValues.bytes(account.statusChangedBy()),
                account.statusReason(), utc(account.bannedUntil()), utc(account.retentionUntil()), utc(account.mutedUntil()),
                account.muteReason(), utc(JooqAccountRepository.tombstoneAt(account)),
                account.version(), credentialIdBytes};
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    @Test
    @DisplayName("credentialId 靠 JOIN 回来：谓词只按账号主键，取回值来自 credential 表")
    void credentialIdComesFromJoin() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account account = Account.register(accountId, credentialId, 7L, "肥哥", T0);
        db.enqueueRows(ROW, row(account, UuidBytes.toBytes(credentialId.uuid()), null));

        Account loaded = repository.findById(accountId).orElseThrow();

        assertThat(loaded.credentialId()).isEqualTo(credentialId);
        assertThat(loaded.tenantId()).isEqualTo(7L);
        assertThat(loaded.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(loaded.version()).isEqualTo(1L);
        assertThat(loaded.mfaEnrolled()).isFalse();
        // jOOQ 的 MySQL 方言把 leftJoin() 渲染成 `left outer join`（LEFT JOIN 是它的一个语法别名），
        // 两个条件的 ON 会被括成 `on (a = b and c = ?)`；原来的 `left join` 与不带括号的写法永远匹配不上。
        assertThat(db.lastSql()).containsIgnoringCase("left outer join `credential`");
        assertThat(db.lastSql()).containsIgnoringCase(
                "on (`credential`.`account_id` = `account`.`id` and `credential`.`kind` = ?)");
        assertThat(db.wherePart()).contains("`account`.`id` = ?");
        // 绑定顺序跟着 SQL 走：ON 里的 kind 在前，然后才是 WHERE 的账号主键与 LIMIT。
        assertThat(db.lastBindings()).containsExactly("PASSWORD", UuidBytes.toBytes(accountId.uuid()), 1L);
    }

    @Test
    @DisplayName("没有 PASSWORD 凭据行的账号：报 INTERNAL_ERROR 并点名账号，不编一个假 credentialId")
    void accountWithoutCredentialFails() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account account = Account.register(accountId, credentialId, 8L, "肥哥", T0);
        db.enqueueRows(ROW, row(account, null, null));

        assertRejected(ErrorCode.INTERNAL_ERROR, "没有 PASSWORD 凭据行", () -> repository.findById(accountId));
    }

    @Test
    @DisplayName("登录链路反查账号：WHERE 落在 credential.id 上")
    void findByCredentialIdBindsCredentialPrimaryKey() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account account = Account.register(accountId, credentialId, 9L, "肥哥", T0);
        db.enqueueRows(ROW, row(account, UuidBytes.toBytes(credentialId.uuid()), null));

        assertThat(repository.findByCredentialId(credentialId)).isPresent();

        assertThat(db.wherePart()).contains("`credential`.`id` = ?");
        assertThat(db.lastBindings()).containsExactly("PASSWORD", IdentityValues.bytes(credentialId), 1L);
    }

    @Test
    @DisplayName("MFA 密钥引用按行绑定 AAD 加密，enabled 由引用是否为空派生")
    void mfaSecretRefIsEncryptedPerRow() {
        PublicId accountId = PublicId.random();
        PublicId otherAccount = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account bound = Account.register(accountId, credentialId, 10L, "肥哥", T0).bindMfa("ticket-9f2c", T0);

        byte[] sealed = repository.sealMfaSecretRef(bound);

        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("ticket-9f2c");
        assertThat(repository.openMfaSecretRef(accountId, sealed)).isEqualTo("ticket-9f2c");
        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> cipher.decrypt(sealed, JooqAccountRepository.mfaSecretRefAad(otherAccount)),
                IllegalStateException.class)).isNotNull();

        db.enqueueRows(ROW, row(bound, UuidBytes.toBytes(credentialId.uuid()), sealed));
        Account loaded = repository.findById(accountId).orElseThrow();
        assertThat(loaded.mfaSecretRef()).isEqualTo("ticket-9f2c");
        assertThat(loaded.mfaEnrolled()).isTrue();
        assertThat(loaded.mfaBoundAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("insert 写满账号列并把 mfa_enabled 与墓碑一起落")
    void insertWritesDerivedColumns() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        db.enqueueUpdateCount(1);

        repository.insert(Account.register(accountId, credentialId, 11L, "肥哥", T0));

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `account`");
        assertThat(sql).as("password_version / tenant_version / phone_* 不由本类写")
                .doesNotContain("`password_version`").doesNotContain("`tenant_version`")
                .doesNotContain("`phone_ciphertext`").doesNotContain("`phone_hmac_index`");
        assertThat(db.lastBindings()).containsExactly(IdentityValues.bytes(accountId), 11L, "ACTIVE", "肥哥", false,
                null, null, UTC_T0, UTC_T0, null, null, null, null, null, null, null, null, 1L);
    }

    @Test
    @DisplayName("insert 主键冲突：0 行转 CONFLICT；携带历史版本的聚合直接拒绝")
    void insertIsInsertOnly() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        db.enqueueDuplicateKey("uk_account_phone_hmac");
        assertRejected(ErrorCode.CONFLICT, "账号 " + accountId,
                () -> repository.insert(Account.register(accountId, credentialId, 12L, "肥哥", T0)));

        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(new Account(accountId, credentialId, 12L, "肥哥", AccountStatus.ACTIVE,
                        null, null, T0, T0, null, null, null, null, null, null, null, 4L)), IllegalStateException.class)).isNotNull();
    }

    @Test
    @DisplayName("update：SET 不含 home_school_id / created_at，CAS 谓词绑 id 与期望版本")
    void updateKeepsAttributionUntouched() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        PublicId admin = PublicId.random();
        Account account = Account.register(accountId, credentialId, 13L, "肥哥", T0);
        Account banned = account.disable(admin, "违规内容", T0.plusSeconds(60));
        db.enqueueUpdateCount(1);

        repository.update(banned, account.version());

        assertThat(db.setPart()).doesNotContain("`home_school_id`").doesNotContain("`created_at`")
                .contains("`status` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).containsSubsequence("DISABLED", IdentityValues.bytes(admin), "违规内容", 2L,
                IdentityValues.bytes(accountId), 1L);
    }

    @Test
    @DisplayName("零影响行数报乐观锁冲突：两个管理员并发封禁/解封不能后写覆盖先写")
    void updateThrowsOnCasConflict() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        PublicId admin = PublicId.random();
        // 先真的封禁一次再解：Account.enable() 要求当前状态是 DISABLED，
        // 拿 ACTIVE 账号直接 enable 会在聚合里就抛 CONFLICT，根本走不到仓储的 CAS 分支。
        Account banned = Account.register(accountId, credentialId, 14L, "肥哥", T0)
                .disable(admin, "违规内容", T0.plusSeconds(30));
        db.enqueueUpdateCount(0);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "账号 " + accountId,
                () -> repository.update(banned.enable(admin, "误封", T0.plusSeconds(60)), banned.version()));
    }

    @Test
    @DisplayName("注销只写墓碑与保留期：deleted_at 只在 DELETED 时落，判定仍看 status")
    void tombstoneOnlyForDeleted() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        PublicId admin = PublicId.random();
        Account account = Account.register(accountId, credentialId, 15L, "肥哥", T0);
        assertThat(JooqAccountRepository.tombstoneAt(account)).isNull();

        Account deleted = account.markDeleted(admin, "本人申请", T0.plusSeconds(30), Duration.ofDays(400));

        assertThat(JooqAccountRepository.tombstoneAt(deleted)).isEqualTo(deleted.updatedAt());
        db.enqueueRows(ROW, row(deleted, UuidBytes.toBytes(credentialId.uuid()), null));

        Account loaded = repository.findById(accountId).orElseThrow();

        assertThat(loaded.status()).isEqualTo(AccountStatus.DELETED);
        assertThat(loaded.retentionUntil()).isEqualTo(deleted.retentionUntil());
        assertThat(loaded.statusReason()).isEqualTo("本人申请");
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, "已注销", loaded::requireActive);
    }

    @Test
    @DisplayName("管理端按学校翻页：游标是 id 严格大于，取 limit+1 条判定 hasMore，排序交给 BINARY(16)")
    void listByTenantPagesByCursor() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        PublicId cursor = PublicId.random();
        Account first = Account.register(accountId, credentialId, 16L, "甲", T0);
        Account second = Account.register(PublicId.random(), PublicId.random(), 16L, "乙", T0);
        Account third = Account.register(PublicId.random(), PublicId.random(), 16L, "丙", T0);
        db.enqueueRows(ROW, row(first, IdentityValues.bytes(credentialId), null),
                row(second, IdentityValues.bytes(PublicId.random()), null),
                row(third, IdentityValues.bytes(PublicId.random()), null));

        CursorPage<Account> page = repository.listByTenant(16L, cursor, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(second.accountId().value());
        assertThat(db.wherePart()).contains("`home_school_id` = ?").contains("`account`.`id` > ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` asc");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
        assertThat(Arrays.asList(db.lastBindings())).containsExactly("PASSWORD", 16L,
                IdentityValues.bytes(cursor), 3L);
    }

    @Test
    @DisplayName("最后一页：不足 limit+1 条时没有下一页，游标为 null")
    void lastPageHasNoCursor() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account only = Account.register(accountId, credentialId, 17L, "甲", T0);
        db.enqueueRows(ROW, row(only, IdentityValues.bytes(credentialId), null));

        CursorPage<Account> page = repository.listByTenant(17L, null, 5);

        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
        assertThat(db.wherePart()).doesNotContain(" > ?");
        // 首页没有游标谓词，但 ON 里的 `credential`.`kind` = ? 照旧绑定：
        // credentialId 只能靠 join 取回，每条读语句都带这个绑定（见 credentialIdComesFromJoin）。
        assertThat(db.lastBindings()).containsExactly("PASSWORD", 17L, 6L);
    }

    @Test
    @DisplayName("home_school_id 为 NULL 的历史行读成 0（未绑定学校），不抛异常")
    void nullHomeSchoolReadsAsZero() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Object[] values = row(Account.register(accountId, credentialId, 18L, "甲", T0),
                IdentityValues.bytes(credentialId), null);
        values[1] = null;
        db.enqueueRows(ROW, values);

        Account loaded = repository.findById(accountId).orElseThrow();

        assertThat(loaded.tenantId()).isZero();
        assertThat(loaded.belongsTo(0L)).isTrue();
    }

    @Test
    @DisplayName("超长展示名到不了仓储：聚合按 32 先拒，一条 SQL 都不发")
    void oversizedDisplayNameIsRejected() {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        int statementsBefore = db.statementCount();

        // 原来这条用例在 lambda 之外构造 65 个字的 Account 并期待仓储报 "display_name 超过列宽 64"：
        // 那样构造语句自己就先抛错（用例直接 error），而 Account 的紧凑构造器把展示名卡在 32 字
        // （比列宽 VARCHAR(64) 更紧的下界），任何 insert/update 都不可能带进 65 字。
        // 于是"超长不落库"这一真正要保的结论改在这里断言：抛在聚合、且没有任何写入语句发出。
        // 仓储里 displayName() 的 64 宽守卫保留，但只有聚合放宽才会被触发（当前不可达）。
        assertRejected(ErrorCode.VALIDATION_FAILED, "展示名",
                () -> repository.insert(new Account(accountId, credentialId, 19L, "名".repeat(65),
                        AccountStatus.ACTIVE, null, null, T0, T0, null, null, null, null, null, null, null, 1L)));
        assertThat(db.statementCount()).as("拒绝必须发生在发语句之前").isEqualTo(statementsBefore);
    }
}
