package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.identity.port.AccountAnonymizationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@link AccountAnonymizationPort} 的 jOOQ 实现（CP-03：保留期到期后的匿名化调度）。
 *
 * <p>四个身份表 + durable_job 跳过表同库同 schema，像 {@code JooqImRetentionPort} 一样
 * 直接在本适配器内写——不借道各聚合仓储：匿名化是墓碑的收尾动作，不走聚合状态机，
 * 也不该为它给聚合加"反向迁移"方法。
 *
 * <p>原子性：{@code account} 的条件更新是入口闸（0 行 = 已匿名化/并发抢先，整单放弃），
 * 凭据覆写、微信绑定删行、MFA 票据删行与之<b>同一事务</b>——半匿名化（手机号清了、
 * openid 还在）比不匿名更难解释。
 *
 * <p> tombstone 的确定性来源：账号/凭据 tombstone 都是
 * {@code SHA-256("feige-v2:anon:<域>:" + 账号 UUID [+ ":" + kind])} 的十六进制——
 * 按行派生、不含手机号，跨账号不冲突（唯一键安全）、跨轮次稳定（幂等）、
 * 与任何真实标识的 HMAC 都不同值（不会挡住该手机号/微信号日后的重新注册）。
 *
 * <p>NULL 与三值逻辑：{@code status_reason}、{@code phone_ciphertext} 都可空，
 * "尚未匿名化"的判定必须写成 {@code IS NULL OR <> 标记}，不能写裸 {@code <>}
 * （NULL 参与比较得 NULL，会被当成"不等于"漏判，方言行为归集成测试复核）。
 */
public final class JooqAccountAnonymizationAdapter implements AccountAnonymizationPort {

    // ---------------------------------------------------------------- account
    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL = field(name("account", "home_school_id"), Long.class);
    private static final Field<String> STATUS = field(name("account", "status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("account", "display_name"), String.class);
    private static final Field<byte[]> PHONE_CIPHERTEXT =
            field(name("account", "phone_ciphertext"), byte[].class);
    private static final Field<String> PHONE_HMAC = field(name("account", "phone_hmac_index"), String.class);
    private static final Field<Boolean> MFA_ENABLED = field(name("account", "mfa_enabled"), Boolean.class);
    private static final Field<byte[]> MFA_SECRET_REF = field(name("account", "mfa_secret_ref"), byte[].class);
    private static final Field<LocalDateTime> MFA_BOUND_AT =
            field(name("account", "mfa_bound_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("account", "updated_at"), LocalDateTime.class);
    private static final Field<String> STATUS_REASON = field(name("account", "status_reason"), String.class);
    private static final Field<LocalDateTime> RETENTION_UNTIL =
            field(name("account", "retention_until"), LocalDateTime.class);
    private static final Field<LocalDateTime> MUTED_UNTIL =
            field(name("account", "muted_until"), LocalDateTime.class);
    private static final Field<String> MUTE_REASON = field(name("account", "mute_reason"), String.class);
    private static final Field<Long> VERSION = field(name("account", "version"), Long.class);

    // ---------------------------------------------------------------- credential
    private static final Table<?> CREDENTIAL = table(name("credential"));
    private static final Field<byte[]> CREDENTIAL_ID = field(name("credential", "id"), byte[].class);
    private static final Field<byte[]> CREDENTIAL_ACCOUNT =
            field(name("credential", "account_id"), byte[].class);
    private static final Field<String> CREDENTIAL_KIND = field(name("credential", "kind"), String.class);
    private static final Field<byte[]> CREDENTIAL_DIGEST = field(name("credential", "digest"), byte[].class);
    private static final Field<byte[]> IDENTIFIER_CIPHERTEXT =
            field(name("credential", "identifier_ciphertext"), byte[].class);
    private static final Field<String> IDENTIFIER_HMAC =
            field(name("credential", "identifier_hmac"), String.class);
    private static final Field<LocalDateTime> CREDENTIAL_UPDATED_AT =
            field(name("credential", "updated_at"), LocalDateTime.class);
    private static final Field<Long> CREDENTIAL_VERSION = field(name("credential", "version"), Long.class);

    // ---------------------------------------------------------------- wechat_binding / mfa ticket
    private static final Table<?> WECHAT_BINDING = table(name("wechat_binding"));
    private static final Field<byte[]> WECHAT_ACCOUNT =
            field(name("wechat_binding", "account_id"), byte[].class);
    private static final Table<?> MFA_TICKET = table(name("mfa_enrollment_ticket"));
    private static final Field<byte[]> MFA_TICKET_ACCOUNT =
            field(name("mfa_enrollment_ticket", "account_id"), byte[].class);

    // ---------------------------------------------------------------- durable_job 跳过表（同二手评价重加密）
    private static final Table<?> SKIP_JOBS = table(name("durable_job"));
    private static final Field<byte[]> SKIP_JOB_ID = field(name("durable_job", "id"), byte[].class);
    private static final Field<String> SKIP_JOB_TYPE = field(name("durable_job", "job_type"), String.class);
    private static final Field<String> SKIP_JOB_KEY = field(name("durable_job", "business_key"), String.class);
    private static final Field<String> SKIP_JOB_STATE = field(name("durable_job", "state"), String.class);
    private static final Field<String> SKIP_JOB_ERROR = field(name("durable_job", "last_error"), String.class);
    private static final Field<LocalDateTime> SKIP_RUN_AFTER =
            field(name("durable_job", "run_after"), LocalDateTime.class);
    private static final Field<LocalDateTime> SKIP_CREATED_AT =
            field(name("durable_job", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SKIP_UPDATED_AT =
            field(name("durable_job", "updated_at"), LocalDateTime.class);

    /** durable_job 跳过行的类型值（VARCHAR(64) 内；两个 dispatcher 的处理器清单都不含它）。 */
    static final String SKIP_JOB_TYPE_VALUE = "ACCOUNT_ANONYMIZE_SKIP";
    /** 跳过行 business_key 前缀 + 大写 HEX(account.id)：SQL 侧 hex() 与 Java 侧逐字同源。 */
    private static final String SKIP_KEY_PREFIX = "account-anonymize:";

    /** 匿名化后的展示名与 {@code status_reason} 标记：标记即"已匿名化"的幂等判据。 */
    public static final String ANONYMIZED_DISPLAY_NAME = "已注销用户";
    public static final String ANONYMIZED_REASON_MARKER = "已注销账号数据已匿名化";
    /** 口令摘要占位：非 BCrypt 格式，{@code PasswordVerifier#matches} 对它恒为 false。 */
    static final String DIGEST_TOMBSTONE = "anon:credential-digest-cleared";
    /** 登录标识密文占位明文：按行 AAD 加密后写入，任何读路径都能解开（不会 500）。 */
    static final String IDENTIFIER_CIPHERTEXT_MARKER = "anon:identifier-cleared";
    private static final String PHONE_TOMBSTONE_PREFIX = "feige-v2:anon:account-phone:";
    private static final String CREDENTIAL_TOMBSTONE_PREFIX = "feige-v2:anon:credential-identifier:";
    private static final int LAST_ERROR_MAX = 1024;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAccountAnonymizationAdapter(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public List<DueAccount> findDueBatch(Instant now, int limit) {
        if (limit < 1) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("匿名化扫描批次必须为正");
        }
        Objects.requireNonNull(now, "now");
        return dsl.select(ACCOUNT_ID, HOME_SCHOOL)
                .from(ACCOUNT)
                .where(STATUS.eq("DELETED"))
                .and(RETENTION_UNTIL.le(utc(now)))
                .and(notAnonymizedYet())
                .and(notMarkedSkipped())
                .orderBy(RETENTION_UNTIL, ACCOUNT_ID)
                .limit(limit)
                .fetch(row -> new DueAccount(
                        PublicId.of(UuidBytes.fromBytes(row.get(ACCOUNT_ID))),
                        row.get(HOME_SCHOOL) == null ? 0L : row.get(HOME_SCHOOL)));
    }

    @Override
    public boolean anonymize(PublicId accountId, Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(now, "now");
        byte[] accountKey = UuidBytes.toBytes(accountId.uuid());
        LocalDateTime at = utc(now);
        Boolean done = dsl.transactionResult(configuration -> {
            DSLContext tx = configuration.dsl();
            // 入口闸：条件更新 = 匿名化的"占有"。0 行 = 已匿名化或并发副本抢先，整单放弃。
            int claimed = tx.update(ACCOUNT)
                    .set(DISPLAY_NAME, ANONYMIZED_DISPLAY_NAME)
                    .set(PHONE_CIPHERTEXT, (byte[]) null)
                    .set(PHONE_HMAC, phoneTombstone(accountId))
                    .set(STATUS_REASON, ANONYMIZED_REASON_MARKER)
                    .set(MFA_ENABLED, false)
                    .set(MFA_SECRET_REF, (byte[]) null)
                    .set(MFA_BOUND_AT, (LocalDateTime) null)
                    .set(UPDATED_AT, at)
                    // 注销墓碑不再禁言：到期与理由必须成对存在或成对为空（聚合不变量），
                    // 理由是管理员自由文本，同样属于应抹掉的用户关联内容。
                    .set(MUTED_UNTIL, (LocalDateTime) null)
                    .set(MUTE_REASON, (String) null)
                    .set(VERSION, VERSION.add(1))
                    .where(ACCOUNT_ID.eq(accountKey))
                    .and(STATUS.eq("DELETED"))
                    .and(RETENTION_UNTIL.le(at))
                    .and(notAnonymizedYet())
                    .execute();
            if (claimed == 0) {
                return Boolean.FALSE;
            }
            // 凭据行不得删（Account.credentialId 靠 JOIN 凭据行取回，删行=该账号读路径永久
            // INTERNAL_ERROR）：覆写成"可解密的占位密文 + tombstone 索引 + 不可校验摘要"。
            List<Record2<byte[], String>> credentialRows =
                    tx.select(CREDENTIAL_ID, CREDENTIAL_KIND).from(CREDENTIAL)
                            .where(CREDENTIAL_ACCOUNT.eq(accountKey))
                            .fetch();
            for (Record2<byte[], String> row : credentialRows) {
                PublicId credentialId = PublicId.of(UuidBytes.fromBytes(row.get(CREDENTIAL_ID)));
                String kind = Objects.requireNonNull(row.get(CREDENTIAL_KIND), "credential.kind");
                tx.update(CREDENTIAL)
                        .set(CREDENTIAL_DIGEST,
                                DIGEST_TOMBSTONE.getBytes(StandardCharsets.UTF_8))
                        .set(IDENTIFIER_CIPHERTEXT, cipher.encrypt(IDENTIFIER_CIPHERTEXT_MARKER,
                                JooqCredentialRepository.identifierAad(credentialId)))
                        .set(IDENTIFIER_HMAC, credentialTombstone(accountId, kind))
                        .set(CREDENTIAL_UPDATED_AT, at)
                        .set(CREDENTIAL_VERSION, CREDENTIAL_VERSION.add(1))
                        .where(CREDENTIAL_ID.eq(UuidBytes.toBytes(credentialId.uuid())))
                        .and(CREDENTIAL_ACCOUNT.eq(accountKey))
                        .execute();
            }
            // 微信绑定删行（该表语义即"解除=删行"，V56）：释放 uk_wechat_openid，
            // 同一微信号日后可重新绑定新号；openid 是自然人关联面，不在墓碑上保留。
            tx.deleteFrom(WECHAT_BINDING).where(WECHAT_ACCOUNT.eq(accountKey)).execute();
            // TOTP 共享密文是活能力而非历史事实：CONFIRMED 票据同样删行。
            tx.deleteFrom(MFA_TICKET).where(MFA_TICKET_ACCOUNT.eq(accountKey)).execute();
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(done);
    }

    @Override
    public boolean markSkipped(PublicId accountId, String reason, Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(now, "now");
        LocalDateTime at = utc(now);
        try {
            // BLOCKED 而不是 FAILED：语义即"无法自动收敛、不得进入下一次重试、必须人工介入"，
            // 进 feige_v2_durable_job_state{state="BLOCKED"} 与 V2DurableJobFailedOrBlocked 读数。
            dsl.insertInto(SKIP_JOBS)
                    .set(SKIP_JOB_ID, UuidBytes.toBytes(UUID.randomUUID()))
                    .set(SKIP_JOB_TYPE, SKIP_JOB_TYPE_VALUE)
                    .set(SKIP_JOB_KEY, skipKey(accountId))
                    .set(SKIP_JOB_STATE, "BLOCKED")
                    .set(SKIP_JOB_ERROR, truncateLastError(reason))
                    .set(SKIP_RUN_AFTER, at)
                    .set(SKIP_CREATED_AT, at)
                    .set(SKIP_UPDATED_AT, at)
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_job_business_key 撞键 = 已在跳过表（并发副本或上一轮已登记），不算失败。
            return false;
        }
    }

    @Override
    public long dueBacklog(Instant now) {
        Objects.requireNonNull(now, "now");
        // 跳过行仍计数：跳过不是清完，「到期即匿名化」的合规声称在 N>0 时都不成立。
        Integer counted = dsl.selectCount().from(ACCOUNT)
                .where(STATUS.eq("DELETED"))
                .and(RETENTION_UNTIL.le(utc(now)))
                .and(notAnonymizedYet())
                .fetchOne(0, int.class);
        return counted == null ? 0L : counted.longValue();
    }

    /** "尚未匿名化"判定：标记列可空，必须显式 OR IS NULL（三值逻辑，见类注释）。 */
    private org.jooq.Condition notAnonymizedYet() {
        return STATUS_REASON.isNull().or(STATUS_REASON.ne(ANONYMIZED_REASON_MARKER));
    }

    /** 排除已记入跳过表的行：business_key 由 concat(前缀, hex(id)) 在 SQL 侧算出，逐字同源。 */
    private org.jooq.Condition notMarkedSkipped() {
        return DSL.notExists(dsl.selectOne()
                .from(SKIP_JOBS)
                .where(SKIP_JOB_TYPE.eq(SKIP_JOB_TYPE_VALUE))
                .and(SKIP_JOB_KEY.eq(DSL.field(
                        "concat('" + SKIP_KEY_PREFIX + "', hex({0}))", String.class, ACCOUNT_ID))));
    }

    /** 账号手机号 tombstone：按账号派生、64 位十六进制，恰好填满 CHAR(64)，不编码手机号。 */
    static String phoneTombstone(PublicId accountId) {
        return AesGcmCipher.sha256Hex((PHONE_TOMBSTONE_PREFIX + accountId.value())
                .getBytes(StandardCharsets.UTF_8));
    }

    /** 凭据标识 tombstone：按 (账号, kind) 派生，释放 uk_credential_identifier 供重新注册。 */
    static String credentialTombstone(PublicId accountId, String kind) {
        return AesGcmCipher.sha256Hex((CREDENTIAL_TOMBSTONE_PREFIX + accountId.value() + ":" + kind)
                .getBytes(StandardCharsets.UTF_8));
    }

    static String skipKey(PublicId accountId) {
        return SKIP_KEY_PREFIX + java.util.HexFormat.of().withUpperCase()
                .formatHex(UuidBytes.toBytes(accountId.uuid()));
    }

    private static String truncateLastError(String reason) {
        if (reason == null || reason.isBlank()) {
            return "unspecified";
        }
        return reason.length() <= LAST_ERROR_MAX ? reason : reason.substring(0, LAST_ERROR_MAX);
    }
}
