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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.Table;

/**
 * {@code credential} 的 jOOQ 仓储。
 *
 * <p><b>两张表分摊一份登录状态（V9 的第三条设计选择，改动前请先读它）</b>：
 * <ul>
 *   <li>{@code credential} 持口令摘要与其版本、登录标识密文/HMAC 索引；</li>
 *   <li>{@code principal_login_state}（V8）持 {@code failed_attempts}/{@code locked_until}，
 *       因为锁定是"账号 × 学校"维度的事实，而一个账号可能有多种凭据。</li>
 * </ul>
 * {@link Credential} 聚合却把失败次数与锁定时刻和摘要放在一处，所以本类<b>只读不写</b>这两个值：
 * 每个 find 方法用一条 {@code LEFT JOIN principal_login_state ON account_id} 把它们捞回来
 * （没有登录状态行时按 0 次失败、未锁定处理——那正是"从没失败过"的语义）。
 * {@link #insert(Credential)} 与 {@link #update(Credential, long)} 都不碰
 * {@code principal_login_state}，写它会覆盖掉另一个凭据链路刚记录的失败计数。
 *
 * <p>标识与密文：{@code identifier_ciphertext} 用 AES-256-GCM，AAD 绑
 * {@code credential:<credentialId>:identifier}，密文搬到别的行就解不开；
 * 等值查找只走 {@code identifier_hmac}（{@code uk_credential_identifier} 全局唯一），
 * 永不 LIKE、永不解密比对。索引按 {@link Credential#normalize(String)} 归一化后的值计算，
 * 密文保留聚合给出的原值，因此"以不同大小写重复注册"会被索引挡下。
 *
 * <p>{@code digest} 存 BCrypt 摘要本身的字节：它已是单向 KDF 输出，再套一层对称加密既不增加强度
 * （口令校验要拿明文比对哈希）又会让"改密钥"变成迁移。摘要不出仓储、不进日志与契约。
 *
 * <p>{@code kind} 列固定 {@code PASSWORD}：V2 的 TOTP/OAUTH 凭据另有归属，本端口只管密码凭据。
 * {@code rotated_at}（V1 {@code NOT NULL}）没有对应的聚合字段，轮换事实由
 * {@code password_version} + {@code rotated_by} 表达，写入时用 {@code updated_at} 占位、读取时忽略。
 */
public final class JooqCredentialRepository implements CredentialRepository {

    private static final Table<?> CREDENTIAL = table(name("credential"));
    private static final Table<?> LOGIN_STATE = table(name("principal_login_state"));

    /**
     * 凭据侧列一律限定到 {@code credential}。
     *
     * <p>{@code credential} 与 {@code principal_login_state} 同名列有 {@code account_id} 与 {@code version}
     * 两个：join 的 ON 里裸写 {@code account_id}、投影里裸写 {@code version}、{@code findByAccountId} 的
     * WHERE 里裸写 {@code account_id} 都会在 MySQL 上直接 {@code ERROR 1052 Column ... is ambiguous}。
     */
    private static final Field<byte[]> ID = field(name("credential", "id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("credential", "account_id"), byte[].class);
    private static final Field<String> KIND = field(name("credential", "kind"), String.class);
    private static final Field<byte[]> DIGEST = field(name("credential", "digest"), byte[].class);
    private static final Field<LocalDateTime> ROTATED_AT =
            field(name("credential", "rotated_at"), LocalDateTime.class);
    private static final Field<byte[]> IDENTIFIER_CIPHERTEXT =
            field(name("credential", "identifier_ciphertext"), byte[].class);
    private static final Field<String> IDENTIFIER_HMAC = field(name("credential", "identifier_hmac"), String.class);
    private static final Field<Long> PASSWORD_VERSION =
            field(name("credential", "password_version"), Long.class);
    private static final Field<LocalDateTime> LAST_USED_AT =
            field(name("credential", "last_used_at"), LocalDateTime.class);
    private static final Field<byte[]> ROTATED_BY = field(name("credential", "rotated_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("credential", "created_at"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("credential", "updated_at"),
            LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("credential", "version"), Long.class);

    private static final Field<Integer> STATE_FAILED_ATTEMPTS =
            field(name("principal_login_state", "failed_attempts"), Integer.class);
    private static final Field<LocalDateTime> STATE_LOCKED_UNTIL =
            field(name("principal_login_state", "locked_until"), LocalDateTime.class);
    private static final Field<byte[]> STATE_ACCOUNT_ID =
            field(name("principal_login_state", "account_id"), byte[].class);
    /** join 后按别名读取登录状态两列，避免与 {@code credential} 自身列名混在一起。 */
    private static final Field<Integer> FAILED_ATTEMPTS = field(name("failed_attempts"), Integer.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL = field(name("locked_until"), LocalDateTime.class);

    static final String KIND_PASSWORD = "PASSWORD";
    static final int DIGEST_WIDTH = 256;

    /**
     * 凭据列 + 登录状态别名列的显式投影。
     *
     * <p>不用 {@code credential.*}：内联表没有列元数据，星号读回来的 DATETIME(6) 会是
     * {@code java.sql.Timestamp}，类型化 {@code Field<LocalDateTime>} 直接 ClassCastException；
     * 而且聚合不读 {@code rotated_at}，多读一列只会多一处出错点。
     */
    private static final Field<?>[] COLUMNS = {ID, ACCOUNT_ID, KIND, DIGEST, IDENTIFIER_CIPHERTEXT,
            IDENTIFIER_HMAC, PASSWORD_VERSION, LAST_USED_AT, ROTATED_BY, CREATED_AT, UPDATED_AT, VERSION,
            STATE_FAILED_ATTEMPTS.as(FAILED_ATTEMPTS), STATE_LOCKED_UNTIL.as(LOCKED_UNTIL)};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final HmacIndexer identifierIndex;

    public JooqCredentialRepository(DSLContext dsl, AesGcmCipher cipher, HmacIndexer identifierIndex) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.identifierIndex = Objects.requireNonNull(identifierIndex, "identifierIndex");
    }

    @Override
    public Optional<Credential> findByIdentifier(String identifier) {
        String hmac = identifierIndex.index(Credential.normalize(requireIdentifier(identifier)));
        return fetchOne(IDENTIFIER_HMAC.eq(hmac));
    }

    @Override
    public Optional<Credential> findByAccountId(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return fetchOne(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())).and(KIND.eq(KIND_PASSWORD)));
    }

    @Override
    public Optional<Credential> findById(PublicId credentialId) {
        Objects.requireNonNull(credentialId, "credentialId");
        return fetchOne(ID.eq(UuidBytes.toBytes(credentialId.uuid())));
    }

    @Override
    public boolean identifierTaken(String identifier) {
        String normalized = Credential.normalize(requireIdentifier(identifier));
        return dsl.fetchExists(dsl.selectOne().from(CREDENTIAL).where(IDENTIFIER_HMAC.eq(identifierIndex.index(
                normalized))));
    }

    @Override
    public Credential insert(Credential credential) {
        Objects.requireNonNull(credential, "credential");
        requireFreshVersion(credential.version(), "凭据", credential.credentialId());
        byte[] credentialId = UuidBytes.toBytes(credential.credentialId().uuid());
        try {
            dsl.insertInto(CREDENTIAL)
                    .set(ID, credentialId)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(credential.accountId().uuid()))
                    .set(KIND, KIND_PASSWORD)
                    .set(DIGEST, requireWidth(digestBytes(credential), DIGEST_WIDTH, "digest", "凭据"))
                    .set(ROTATED_AT, utc(credential.updatedAt()))
                    .set(IDENTIFIER_CIPHERTEXT, sealIdentifier(credential))
                    .set(IDENTIFIER_HMAC, identifierIndex.index(Credential.normalize(credential.identifier())))
                    .set(PASSWORD_VERSION, credential.passwordVersion())
                    .set(LAST_USED_AT, utc(credential.lastUsedAt()))
                    .set(ROTATED_BY, bytes(credential.rotatedBy()))
                    .set(CREATED_AT, utc(credential.createdAt()))
                    .set(UPDATED_AT, utc(credential.updatedAt()))
                    .set(VERSION, credential.version())
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                // 唯一键冲突必须落到稳定的 409：先查后插挡不住并发注册，但事后区分原因不影响并发结论。
                boolean identifierTaken = dsl.fetchExists(dsl.selectOne().from(CREDENTIAL)
                        .where(IDENTIFIER_HMAC.eq(identifierIndex.index(Credential.normalize(credential.identifier())))));
                throw ErrorCode.CONFLICT.of(identifierTaken
                        ? "登录名已被占用（uk_credential_identifier 冲突）: " + credential.credentialId()
                        : "凭据 " + credential.credentialId() + " 已存在："
                            + IdentityValues.duplicateKeyDetail(ex));
        }
        return credential;
    }

    @Override
    public Credential update(Credential next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectedVersion + 1, "凭据", next.credentialId());
        int affected = dsl.update(CREDENTIAL)
                .set(DIGEST, requireWidth(digestBytes(next), DIGEST_WIDTH, "digest", "凭据"))
                .set(ROTATED_AT, utc(next.updatedAt()))
                .set(IDENTIFIER_CIPHERTEXT, sealIdentifier(next))
                .set(IDENTIFIER_HMAC, identifierIndex.index(Credential.normalize(next.identifier())))
                .set(PASSWORD_VERSION, next.passwordVersion())
                .set(LAST_USED_AT, utc(next.lastUsedAt()))
                .set(ROTATED_BY, bytes(next.rotatedBy()))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.credentialId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("凭据 " + next.credentialId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    /**
     * 成功登录只刷新 {@code last_used_at}：无版本谓词的绝对写入——last_used_at 是"最后访问时刻"的
     * 记录性事实，并发两次成功登录后写覆盖先写是正确语义；version 不动
     * （version 只属于真实凭据变更，登录递增它会让并发登录以假乐观锁冲突互踢，HANDOFF §2.1）。
     * 0 行受影响即凭据刚被删除的竞态，对"记录访问时刻"无害，静默返回。
     */
    @Override
    public void markUsed(PublicId credentialId, Instant usedAt) {
        Objects.requireNonNull(credentialId, "credentialId");
        Objects.requireNonNull(usedAt, "usedAt");
        dsl.update(CREDENTIAL)
                .set(LAST_USED_AT, utc(usedAt))
                .where(ID.eq(UuidBytes.toBytes(credentialId.uuid())))
                .execute();
    }

    /** 供单测复核 AAD 绑定：密文与行的对应关系只能由这一处定义。 */
    byte[] sealIdentifier(Credential credential) {
        return requireWidth(cipher.encrypt(credential.identifier(), identifierAad(credential.credentialId())),
                1024, "identifier_ciphertext", "凭据");
    }

    String openIdentifier(PublicId credentialId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, identifierAad(credentialId));
    }

    static String identifierAad(PublicId credentialId) {
        return "credential:" + credentialId.value() + ":identifier";
    }

    byte[] digestBytes(Credential credential) {
        return requireColumn(credential.passwordDigest(), "passwordDigest", "凭据", credential.credentialId())
                .getBytes(StandardCharsets.UTF_8);
    }

    private Optional<Credential> fetchOne(Condition condition) {
        return credentialJoin().where(condition).limit(1).fetch(this::map).stream().findFirst();
    }

    /**
     * 凭据 + 登录状态的单条读取语句：登录链路每多一次往返就多一分被拖慢后超时的概率，
     * 而失败计数与摘要必须在同一瞬间一致地取出。
     *
     * <p>{@code principal_login_state} 的主键是 {@code account_id}，一个账号一行，
     * LEFT JOIN 不会把凭据行翻倍；没有该行时失败次数按 0、锁定向 NULL。
     */
    private SelectOnConditionStep<Record> credentialJoin() {
        return dsl.select(COLUMNS)
                .from(CREDENTIAL)
                .leftJoin(LOGIN_STATE).on(STATE_ACCOUNT_ID.eq(ACCOUNT_ID));
    }

    Credential map(Record row) {
        PublicId credentialId = requireColumn(id(row.get(ID)), "id", "凭据", null);
        PublicId accountId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "凭据", credentialId);
        byte[] ciphertext = requireColumn(row.get(IDENTIFIER_CIPHERTEXT), "identifier_ciphertext", "凭据",
                credentialId);
        byte[] digest = requireColumn(row.get(DIGEST), "digest", "凭据", credentialId);
        return new Credential(credentialId,
                accountId,
                openIdentifier(credentialId, ciphertext),
                new String(digest, StandardCharsets.UTF_8),
                requireColumn(row.get(PASSWORD_VERSION), "password_version", "凭据", credentialId),
                // 失败次数/锁定时刻来自 principal_login_state；无行即从未失败过。
                row.get(FAILED_ATTEMPTS) == null ? 0 : row.get(FAILED_ATTEMPTS),
                IdentityValues.instant(row.get(LOCKED_UNTIL)),
                requireInstant(row.get(CREATED_AT), "created_at", "凭据", credentialId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "凭据", credentialId),
                IdentityValues.instant(row.get(LAST_USED_AT)),
                id(row.get(ROTATED_BY)),
                requireColumn(row.get(VERSION), "version", "凭据", credentialId));
    }

    private static String requireIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("登录名 不得为空");
        }
        return identifier;
    }
}
