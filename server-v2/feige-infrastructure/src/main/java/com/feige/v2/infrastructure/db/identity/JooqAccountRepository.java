package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.truncate;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@code account} 的 jOOQ 仓储。
 *
 * <p>{@link Account#credentialId()} 没有列（V9 第二条设计选择：{@code credential.account_id} 已是主键前缀，
 * 两处存同一个引用迟早漂移），因此每条读语句都带
 * {@code LEFT JOIN credential ON credential.account_id = account.id AND credential.kind = 'PASSWORD'}，
 * 由 join 结果给出凭据 ID。join 不上（账号没有密码凭据）时聚合无法构造，按
 * {@link ErrorCode#INTERNAL_ERROR} 报错并点名账号 ID——这是数据完整性事故，不能编一个假 ID。
 *
 * <p>三处"不写"是有意为之：
 * <ul>
 *   <li>{@code password_version} / {@code tenant_version}：事实源分别是 {@code credential.password_version}
 *       与 {@code tenant_membership.tenant_version}。本类 insert 时吃列默认值，update 永不覆写，
 *       否则冗余列会追着真源跑。</li>
 *   <li>{@code phone_ciphertext} / {@code phone_hmac_index}：{@link Account} 里没有手机号字段，
 *       绑定手机号是另一条链路。两列都允许 NULL，{@code idx_account_phone_hmac} 对多个 NULL 不冲突。</li>
 *   <li>{@code home_school_id} 与 {@code created_at} 不在 update 的 SET 列表里：换归属不是账号聚合的动作。</li>
 * </ul>
 *
 * <p>{@code mfa_secret_ref} 按 AES-256-GCM 存（V9 已把它登记进 {@code pii_columns}），AAD 绑
 * {@code account:<accountId>:mfa-secret-ref}。代价是 {@code idx_account_mfa_ref} 用不上、
 * 也不能再从 account 侧按引用等值 join（按 {@code account_id} 查票据要走 {@code idx_mfa_account}）。
 *
 * <p>{@code deleted_at}：{@link AccountStatus#DELETED} 是墓碑而不是消失——账本与订单要能继续追溯到该账号，
 * 所以本类写 {@code deleted_at = updated_at} 只让"注销影响了哪些列"在库里可读，
 * 所有查询都<b>不</b>按 {@code deleted_at IS NULL} 收窄，判定一律看 {@code status}。
 */
public final class JooqAccountRepository implements AccountRepository {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> CREDENTIAL = table(name("credential"));

    /**
     * 账号侧列一律限定到 {@code account}。
     *
     * <p>这不是风格问题：{@code account} 与 {@code credential} 同名的列有 {@code id}、{@code created_at}、
     * {@code updated_at}、{@code version} 四个，裸列名出现在投影、ON 或 WHERE 里，MySQL 直接
     * {@code ERROR 1052 Column 'id' in where clause is ambiguous}。只有 ORDER BY 例外，见
     * {@link #PROJECTED_ID}。
     */
    private static final Field<byte[]> ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("account", "home_school_id"), Long.class);
    private static final Field<String> STATUS = field(name("account", "status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("account", "display_name"), String.class);
    private static final Field<Boolean> MFA_ENABLED = field(name("account", "mfa_enabled"), Boolean.class);
    private static final Field<byte[]> MFA_SECRET_REF = field(name("account", "mfa_secret_ref"), byte[].class);
    private static final Field<LocalDateTime> MFA_BOUND_AT =
            field(name("account", "mfa_bound_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("account", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("account", "updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_LOGIN_AT =
            field(name("account", "last_login_at"), LocalDateTime.class);
    private static final Field<byte[]> STATUS_CHANGED_BY =
            field(name("account", "status_changed_by"), byte[].class);
    private static final Field<String> STATUS_REASON = field(name("account", "status_reason"), String.class);
    private static final Field<LocalDateTime> BANNED_UNTIL =
            field(name("account", "banned_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> RETENTION_UNTIL =
            field(name("account", "retention_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> MUTED_UNTIL =
            field(name("account", "muted_until"), LocalDateTime.class);
    private static final Field<String> MUTE_REASON =
            field(name("account", "mute_reason"), String.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("account", "deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("account", "version"), Long.class);

    private static final Field<byte[]> CREDENTIAL_ID_COLUMN = field(name("credential", "id"), byte[].class);
    private static final Field<byte[]> CREDENTIAL_ACCOUNT_ID = field(name("credential", "account_id"), byte[].class);
    private static final Field<String> CREDENTIAL_KIND = field(name("credential", "kind"), String.class);
    /** join 出来的凭据 ID 只认这个别名，避免与 {@code account.id} 混。 */
    private static final Field<byte[]> CREDENTIAL_ID = field(name("credential_id"), byte[].class);
    /**
     * 排序键按投影列名给出：MySQL 解析 {@code ORDER BY} 的裸列名时先查 select list
     * （投影里只有 {@code account.id} 叫 {@code id}，{@code credential.id} 已改名 {@code credential_id}），
     * 解析不到才回到 FROM 的表——所以这里指向的就是唯一那一列。谓词不能用这个写法，见 {@link #ID}。
     */
    private static final Field<byte[]> PROJECTED_ID = field(name("id"), byte[].class);


    static final String KIND_PASSWORD = "PASSWORD";
    static final int DISPLAY_NAME_WIDTH = 64;
    static final int STATUS_REASON_WIDTH = 512;
    static final int MUTE_REASON_WIDTH = 500;
    static final int MFA_REF_COLUMN_WIDTH = 256;
    /** AES-GCM 容器比明文多 29 字节（1B 版本 + 12B IV + 16B tag），留 27 字节余量。 */
    static final int MFA_REF_PLAINTEXT_WIDTH = 200;

    /**
     * 账号列 + join 出来的凭据 ID 别名列的显式投影。
     *
     * <p>不用 {@code account.*}：内联表没有列元数据，星号读回来的 DATETIME(6) 会是
     * {@code java.sql.Timestamp}，类型化 {@code Field<LocalDateTime>} 直接 ClassCastException。
     * 投影里也没有 {@code phone_*} 与 {@code password_version}/{@code tenant_version}——
     * 它们不属于 {@link Account} 聚合，读回来也没人用。
     */
    private static final Field<?>[] COLUMNS = {ID, HOME_SCHOOL_ID, STATUS, DISPLAY_NAME, MFA_ENABLED,
            MFA_SECRET_REF, MFA_BOUND_AT, CREATED_AT, UPDATED_AT, LAST_LOGIN_AT, STATUS_CHANGED_BY, STATUS_REASON,
            BANNED_UNTIL, RETENTION_UNTIL, MUTED_UNTIL, MUTE_REASON, DELETED_AT, VERSION,
            CREDENTIAL_ID_COLUMN.as(CREDENTIAL_ID)};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAccountRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<Account> findById(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return fetchOne(ID.eq(UuidBytes.toBytes(accountId.uuid())));
    }

    @Override
    public Optional<Account> findByCredentialId(PublicId credentialId) {
        Objects.requireNonNull(credentialId, "credentialId");
        return fetchOne(CREDENTIAL_ID_COLUMN.eq(UuidBytes.toBytes(credentialId.uuid())));
    }

    @Override
    public Account insert(Account account) {
        Objects.requireNonNull(account, "account");
        requireFreshVersion(account.version(), "账号", account.accountId());
        try {
            dsl.insertInto(ACCOUNT)
                    .set(ID, UuidBytes.toBytes(account.accountId().uuid()))
                    .set(HOME_SCHOOL_ID, account.tenantId())
                    .set(STATUS, account.status().name())
                    .set(DISPLAY_NAME, displayName(account))
                    .set(MFA_ENABLED, account.mfaEnrolled())
                    .set(MFA_SECRET_REF, sealMfaSecretRef(account))
                    .set(MFA_BOUND_AT, utc(account.mfaBoundAt()))
                    .set(CREATED_AT, utc(account.createdAt()))
                    .set(UPDATED_AT, utc(account.updatedAt()))
                    .set(LAST_LOGIN_AT, utc(account.lastLoginAt()))
                    .set(STATUS_CHANGED_BY, IdentityValues.bytes(account.statusChangedBy()))
                    .set(STATUS_REASON, truncate(account.statusReason(), STATUS_REASON_WIDTH))
                    .set(BANNED_UNTIL, utc(account.bannedUntil()))
                    .set(RETENTION_UNTIL, utc(account.retentionUntil()))
                    .set(MUTED_UNTIL, utc(account.mutedUntil()))
                    .set(MUTE_REASON, truncate(account.muteReason(), MUTE_REASON_WIDTH))
                    .set(DELETED_AT, utc(tombstoneAt(account)))
                    .set(VERSION, account.version())
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                throw ErrorCode.CONFLICT.of("账号 " + account.accountId() + " 已存在（主键 id 冲突）");
        }
        return account;
    }

    @Override
    public Account update(Account next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        IdentityValues.requireNextVersion(next.version(), expectedVersion + 1, "账号", next.accountId());
        int affected = dsl.update(ACCOUNT)
                .set(STATUS, next.status().name())
                .set(DISPLAY_NAME, displayName(next))
                .set(MFA_ENABLED, next.mfaEnrolled())
                .set(MFA_SECRET_REF, sealMfaSecretRef(next))
                .set(MFA_BOUND_AT, utc(next.mfaBoundAt()))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(LAST_LOGIN_AT, utc(next.lastLoginAt()))
                .set(STATUS_CHANGED_BY, IdentityValues.bytes(next.statusChangedBy()))
                .set(STATUS_REASON, truncate(next.statusReason(), STATUS_REASON_WIDTH))
                .set(BANNED_UNTIL, utc(next.bannedUntil()))
                .set(RETENTION_UNTIL, utc(next.retentionUntil()))
                .set(MUTED_UNTIL, utc(next.mutedUntil()))
                .set(MUTE_REASON, truncate(next.muteReason(), MUTE_REASON_WIDTH))
                .set(DELETED_AT, utc(tombstoneAt(next)))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.accountId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账号 " + next.accountId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    @Override
    public CursorPage<Account> listByTenant(long tenantId, PublicId afterAccountId, int limit) {
        int pageSize = Math.max(1, limit);
        Condition cursor = afterAccountId == null
                ? DSL.noCondition()
                : ID.gt(UuidBytes.toBytes(afterAccountId.uuid()));
        List<Account> fetched = accountJoin()
                .where(HOME_SCHOOL_ID.eq(tenantId))
                .and(cursor)
                // BINARY(16) 存大端 UUIDv7，ORDER BY 投影列 id 即创建时间序；不在 Java 里重排。
                .orderBy(PROJECTED_ID.asc())
                .limit(pageSize + 1)
                .fetch(this::map);
        return IdentityValues.<Account>pageOf(fetched, pageSize, account -> account.accountId().value());
    }

    @Override
    public List<Account> findExpiredBans(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        int pageSize = Math.max(1, limit);
        return accountJoin()
                .where(STATUS.eq(AccountStatus.DISABLED.name()))
                .and(BANNED_UNTIL.isNotNull())
                .and(BANNED_UNTIL.le(utc(now)))
                .orderBy(PROJECTED_ID.asc())
                .limit(pageSize)
                .fetch(this::map);
    }

    /** 包级可见：单测据此复核 AAD 绑定——换一行的 ID 就解不开这段密文。 */
    byte[] sealMfaSecretRef(Account account) {
        if (account.mfaSecretRef() == null) {
            return null;
        }
        IdentityValues.requireWidth(account.mfaSecretRef(), MFA_REF_PLAINTEXT_WIDTH, "mfa_secret_ref", "账号");
        return IdentityValues.requireWidth(
                cipher.encrypt(account.mfaSecretRef(), mfaSecretRefAad(account.accountId())),
                MFA_REF_COLUMN_WIDTH, "mfa_secret_ref", "账号");
    }

    String openMfaSecretRef(PublicId accountId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, mfaSecretRefAad(accountId));
    }

    static String mfaSecretRefAad(PublicId accountId) {
        return "account:" + accountId.value() + ":mfa-secret-ref";
    }

    /** 墓碑时刻：只有 DELETED 写 {@code deleted_at}，其余状态一律保持 NULL。 */
    static Instant tombstoneAt(Account account) {
        return account.status() == AccountStatus.DELETED ? account.updatedAt() : null;
    }

    private Account map(Record row) {
        PublicId accountId = requireColumn(IdentityValues.id(row.get(ID)), "id", "账号", null);
        byte[] credentialId = row.get(CREDENTIAL_ID);
        if (credentialId == null) {
            throw ErrorCode.INTERNAL_ERROR.of("账号 " + accountId + " 没有 PASSWORD 凭据行，Account.credentialId"
                    + " 无从 JOIN 取得（credential.account_id 是凭据主键前缀，V9 刻意不在 account 上冗余）");
        }
        byte[] sealedRef = row.get(MFA_SECRET_REF);
        return new Account(accountId,
                PublicId.of(UuidBytes.fromBytes(credentialId)),
                // home_school_id 允许 NULL（未绑定学校），聚合侧用 0 表达"无归属"。
                row.get(HOME_SCHOOL_ID) == null ? 0L : row.get(HOME_SCHOOL_ID),
                requireColumn(row.get(DISPLAY_NAME), "display_name", "账号", accountId),
                AccountStatus.fromStorage(requireColumn(row.get(STATUS), "status", "账号", accountId)),
                sealedRef == null ? null : openMfaSecretRef(accountId, sealedRef),
                IdentityValues.instant(row.get(MFA_BOUND_AT)),
                IdentityValues.requireInstant(row.get(CREATED_AT), "created_at", "账号", accountId),
                IdentityValues.requireInstant(row.get(UPDATED_AT), "updated_at", "账号", accountId),
                IdentityValues.instant(row.get(LAST_LOGIN_AT)),
                IdentityValues.id(row.get(STATUS_CHANGED_BY)),
                row.get(STATUS_REASON),
                IdentityValues.instant(row.get(BANNED_UNTIL)),
                IdentityValues.instant(row.get(RETENTION_UNTIL)),
                IdentityValues.instant(row.get(MUTED_UNTIL)),
                row.get(MUTE_REASON),
                requireColumn(row.get(VERSION), "version", "账号", accountId));
    }

    private String displayName(Account account) {
        return IdentityValues.requireWidth(account.displayName(), DISPLAY_NAME_WIDTH, "display_name", "账号");
    }

    private Optional<Account> fetchOne(Condition condition) {
        return accountJoin().where(condition).limit(1).fetch(this::map).stream().findFirst();
    }

    /**
     * 账号与密码凭据的固定 join：{@code credential} 的主键是 {@code (account_id, kind)}，
     * 一个账号最多一条 PASSWORD 行，因此 LEFT JOIN 不会把账号行翻倍。
     */
    private SelectOnConditionStep<Record> accountJoin() {
        return dsl.select(COLUMNS)
                .from(ACCOUNT)
                .leftJoin(CREDENTIAL)
                .on(CREDENTIAL_ACCOUNT_ID.eq(ID))
                .and(CREDENTIAL_KIND.eq(KIND_PASSWORD));
    }
}
