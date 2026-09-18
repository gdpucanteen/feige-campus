package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;

import com.feige.v2.identity.domain.Credential;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqCredentialRepository} 的 SQL 与映射断言。
 *
 * <p>三条最容易被写坏的语义：查找只走 HMAC 索引、密文用行绑定的 AAD、
 * 失败次数与锁定时刻<b>只从</b> {@code principal_login_state} 读回来（本类一律不写）。
 */
class JooqCredentialRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> DIGEST = field(name("digest"), byte[].class);
    private static final Field<byte[]> IDENTIFIER_CIPHERTEXT = field(name("identifier_ciphertext"), byte[].class);
    private static final Field<String> IDENTIFIER_HMAC = field(name("identifier_hmac"), String.class);
    private static final Field<Long> PASSWORD_VERSION = field(name("password_version"), Long.class);
    private static final Field<LocalDateTime> LAST_USED_AT = field(name("last_used_at"), LocalDateTime.class);
    private static final Field<byte[]> ROTATED_BY = field(name("rotated_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Integer> FAILED_ATTEMPTS = field(name("failed_attempts"), Integer.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL = field(name("locked_until"), LocalDateTime.class);

    /** 仓储投影里的列顺序：join 出来的两个登录状态列在最后。 */
    private static final Field<?>[] ROW = {ID, ACCOUNT_ID, KIND, DIGEST, IDENTIFIER_CIPHERTEXT, IDENTIFIER_HMAC,
            PASSWORD_VERSION, LAST_USED_AT, ROTATED_BY, CREATED_AT, UPDATED_AT, VERSION, FAILED_ATTEMPTS,
            LOCKED_UNTIL};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String DIGEST_TEXT = "$2b$10$abcdefghijklmnopqrstuv";

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final HmacIndexer index = new HmacIndexer(KEY_32);
    private final JooqCredentialRepository repository = new JooqCredentialRepository(db.dsl(), cipher, index);

    private static Credential credential(PublicId credentialId, PublicId accountId, String identifier) {
        return Credential.issue(credentialId, accountId, identifier, DIGEST_TEXT, T0);
    }

    private byte[] sealedCredentialRow(PublicId credentialId, PublicId accountId, String identifier) {
        return cipher.encrypt(identifier, JooqCredentialRepository.identifierAad(credentialId));
    }

    @Test
    @DisplayName("按登录名查：谓词落在 identifier_hmac，绑的是归一化后的 HMAC，绝不 LIKE 也不解密比对")
    void lookupGoesThroughHmacIndex() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8),
                sealedCredentialRow(credentialId, accountId, "student@feige.edu.cn"),
                index.index("student@feige.edu.cn"), 1L, null, null, UTC_T0, UTC_T0, 1L, null, null});

        Credential loaded = repository.findByIdentifier(" Student@Feige.EDU.cn ").orElseThrow();

        assertThat(loaded.identifier()).isEqualTo("student@feige.edu.cn");
        assertThat(db.wherePart()).contains("`identifier_hmac` = ?");
        assertThat(db.wherePart()).as("查找不得用到密文列").doesNotContain("identifier_ciphertext");
        assertThat(db.lastBindings()[0]).isEqualTo(index.index("student@feige.edu.cn"));
        assertThat(db.lastSql()).doesNotContainIgnoringCase("like");
    }

    @Test
    @DisplayName("标识密文用行绑定的 AAD：换一行就解不开，明文不出现在任何列")
    void ciphertextIsBoundToItsOwnRow() {
        PublicId credentialId = PublicId.random();
        PublicId otherId = PublicId.random();
        PublicId accountId = PublicId.random();
        Credential credential = credential(credentialId, accountId, "student@feige.edu.cn");

        byte[] sealed = repository.sealIdentifier(credential);

        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("feige.edu.cn");
        assertThat(cipher.decryptToText(sealed, JooqCredentialRepository.identifierAad(credentialId)))
                .isEqualTo("student@feige.edu.cn");
        assertThat(cipher.decryptToText(sealed, "credential:" + credentialId.value() + ":identifier"))
                .as("AAD 常量形状必须与文档一致")
                .isEqualTo("student@feige.edu.cn");
        assertThatExceptionOfType(IllegalStateException.class)
                .as("把密文搬到别的凭据行必须解不开")
                .isThrownBy(() -> cipher.decrypt(sealed, JooqCredentialRepository.identifierAad(otherId)));
    }

    @Test
    @DisplayName("口令摘要按字节存进 digest：它本身已是 BCrypt 输出，不再套一层加密")
    void digestStoredAsRawBytes() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();

        byte[] stored = repository.digestBytes(credential(credentialId, accountId, "student@feige.edu.cn"));

        assertThat(new String(stored, StandardCharsets.UTF_8)).isEqualTo(DIGEST_TEXT);
        assertThat(stored).hasSize(DIGEST_TEXT.length());
    }

    @Test
    @DisplayName("失败次数与锁定时刻从 principal_login_state 读回，且没有该行为 0 次/未锁定")
    void loginStateComesFromTheOtherTable() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        Instant lockUntil = T0.plusSeconds(900);
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8),
                sealedCredentialRow(credentialId, accountId, "student@feige.edu.cn"),
                index.index("student@feige.edu.cn"), 1L, null, null, UTC_T0, UTC_T0, 1L, 4,
                LocalDateTime.ofInstant(lockUntil, ZoneOffset.UTC)});

        Credential locked = repository.findById(credentialId).orElseThrow();

        assertThat(locked.failedAttempts()).isEqualTo(4);
        assertThat(locked.lockedAt(T0.plusSeconds(60))).isTrue();
        assertThat(locked.lockedAt(lockUntil.plusSeconds(1))).isFalse();
        // jOOQ 的 MySQL 方言把 leftJoin() 渲染成 `left outer join`，`left join` 这个写法永远匹配不上。
        assertThat(db.lastSql()).containsIgnoringCase("left outer join `principal_login_state`");
        assertThat(db.lastSql()).containsIgnoringCase("on `principal_login_state`.`account_id` = `credential`.`account_id`");

        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8),
                sealedCredentialRow(credentialId, accountId, "student@feige.edu.cn"),
                index.index("student@feige.edu.cn"), 1L, null, null, UTC_T0, UTC_T0, 1L, null, null});
        Credential neverFailed = repository.findById(credentialId).orElseThrow();
        assertThat(neverFailed.failedAttempts()).isZero();
        assertThat(neverFailed.lockedUntil()).isNull();
    }

    @Test
    @DisplayName("identifierTaken 是一次 exists 探测，只按 HMAC")
    void identifierTakenProbesIndex() {
        db.enqueueExists(true);

        assertThat(repository.identifierTaken("Student@Feige.edu.cn")).isTrue();

        assertThat(db.lastSql()).containsIgnoringCase("exists");
        assertThat(db.wherePart()).contains("`identifier_hmac` = ?");
        assertThat(db.lastBindings()).containsExactly(index.index("student@feige.edu.cn"));
    }

    @Test
    @DisplayName("insert 同时写密文与索引列；0 行时区分登录名占用与凭据 ID 重复")
    void insertSurfacesStableDomainErrors() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        Credential credential = credential(credentialId, accountId, "student@feige.edu.cn");
        db.enqueueDuplicateKey("uk_credential_identifier");
        db.enqueueExists(true);

        assertRejected(ErrorCode.CONFLICT, "登录名已被占用", () -> repository.insert(credential));
        assertThat(db.statementCount()).isEqualTo(2);

        db.enqueueDuplicateKey("uk_credential_identifier");
        db.enqueueExists(false);
        assertRejected(ErrorCode.CONFLICT, "uk_credential_id", () -> repository.insert(credential));
    }

    @Test
    @DisplayName("insert 绑定值：kind 固定 PASSWORD，rotated_at 用 updated_at 占位，绝不写失败计数列")
    void insertBindsExpectedColumns() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        Credential credential = credential(credentialId, accountId, "student@feige.edu.cn");
        db.enqueueUpdateCount(1);

        repository.insert(credential);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `credential`");
        assertThat(sql).as("登录状态两列归 principal_login_state 管")
                .doesNotContain("failed_attempts").doesNotContain("locked_until");
        assertThat(sql).contains("`kind`").contains("`identifier_hmac`").contains("`identifier_ciphertext`");

        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(13);
        // 写入顺序：id, account_id, kind, digest, rotated_at, identifier_ciphertext, identifier_hmac,
        //          password_version, last_used_at, rotated_by, created_at, updated_at, version
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(credentialId.uuid()));
        assertThat((byte[]) bindings[1]).isEqualTo(UuidBytes.toBytes(accountId.uuid()));
        assertThat(bindings[2]).isEqualTo("PASSWORD");
        assertThat(new String((byte[]) bindings[3], StandardCharsets.UTF_8)).isEqualTo(DIGEST_TEXT);
        assertThat(bindings[4]).isEqualTo(UTC_T0);
        // 每次加密的 IV 不同，只能验证"绑定值确实是用本行 AAD 封出来的密文"。
        assertThat(cipher.decryptToText((byte[]) bindings[5],
                JooqCredentialRepository.identifierAad(credentialId))).isEqualTo("student@feige.edu.cn");
        assertThat(bindings[6]).isEqualTo(index.index("student@feige.edu.cn"));
        assertThat(bindings[7]).isEqualTo(1L);
        // 行版本是第 13 个绑定（下标 12）；下标 11 是 updated_at——原来写 11 时断言的是时间戳，不是版本。
        assertThat(bindings[11]).isEqualTo(UTC_T0);
        assertThat(bindings[12]).isEqualTo(1L);
    }

    @Test
    @DisplayName("update：SET version = expected + 1，WHERE id = ? AND version = ?，不写 principal_login_state")
    void updateBindsVersionPredicate() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        PublicId rotatedBy = PublicId.random();
        Credential credential = credential(credentialId, accountId, "student@feige.edu.cn");
        Credential rotated = credential.rotatePassword("$2b$10$zzzzzzzzzzzzzzzzzzzzzz", rotatedBy,
                T0.plusSeconds(60));
        db.enqueueUpdateCount(1);

        repository.update(rotated, credential.version());

        assertThat(db.setPart()).contains("`version` = ?").contains("`password_version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("principal_login_state");
        assertThat(db.lastBindings()).containsSubsequence(2L, UuidBytes.toBytes(credentialId.uuid()), 1L);
    }

    @Test
    @DisplayName("零影响行数报乐观锁冲突并点名凭据")
    void updateThrowsOnCasConflict() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        Credential credential = credential(credentialId, accountId, "student@feige.edu.cn");
        db.enqueueUpdateCount(0);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "凭据 " + credentialId,
                () -> repository.update(credential.registerSuccess(T0), credential.version()));
    }

    @Test
    @DisplayName("摘要超出 256 字节列宽时拒绝而不是截断：截断等于把可用摘要变成永久失效")
    void oversizedDigestIsRejected() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        String huge = "x".repeat(JooqCredentialRepository.DIGEST_WIDTH + 1);
        Credential credential = new Credential(credentialId, accountId, "student@feige.edu.cn", huge, 1L, 0, null,
                T0, T0, null, null, 1L);

        assertRejected(ErrorCode.VALIDATION_FAILED, "digest", () -> repository.insert(credential));
    }

    @Test
    @DisplayName("密文列缺失（历史行未回填）时报可定位错误，不返回半截凭据")
    void nullCiphertextFailsLoudly() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8), null,
                index.index("student@feige.edu.cn"), 1L, null, null, UTC_T0, UTC_T0, 1L, 0, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "identifier_ciphertext", () -> repository.findById(credentialId));
    }

    @Test
    @DisplayName("V9 新增的 created_at / updated_at 允许 NULL：历史行会撑不起聚合非空不变量")
    void nullTimestampsFailLoudly() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8),
                sealedCredentialRow(credentialId, accountId, "student@feige.edu.cn"),
                index.index("student@feige.edu.cn"), 1L, null, null, null, UTC_T0, 1L, 0, null});

        assertRejected(ErrorCode.INTERNAL_ERROR, "created_at", () -> repository.findById(credentialId));
    }

    @Test
    @DisplayName("findByAccountId 收窄到 PASSWORD 凭据：TOTP/OAUTH 行不得混进来")
    void findByAccountIdRestrictsKind() {
        PublicId credentialId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(credentialId.uuid()), UuidBytes.toBytes(accountId.uuid()),
                "PASSWORD", DIGEST_TEXT.getBytes(StandardCharsets.UTF_8),
                sealedCredentialRow(credentialId, accountId, "student@feige.edu.cn"),
                index.index("student@feige.edu.cn"), 1L, null, null, UTC_T0, UTC_T0, 1L, 0, null});

        assertThat(repository.findByAccountId(accountId)).isPresent();

        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`kind` = ?");
        assertThat(Arrays.asList(db.lastBindings())).containsExactly(UuidBytes.toBytes(accountId.uuid()), "PASSWORD",
                1L);
    }
}
