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
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.domain.StudentNumberFingerprint;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.port.StudentVerificationRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectConditionStep;
import org.jooq.Table;

/**
 * {@code student_verification} 的 jOOQ 仓储（审核队列、占坑判定、到期扫描）。
 *
 * <p><b>是否仍然有效由调用方注入的时刻决定</b>：端口每个查询都带 {@code now}，SQL 里绝不出现
 * {@code NOW()}——否则单测验证不了过期分支，多实例时钟偏移也会改变结论。"仍占坑"与"已到期"
 * 两个谓词都展开成 {@code PENDING + review_deadline_at} 与 {@code VERIFIED + expires_at} 两支，
 * 与 {@link StudentVerification#occupiesSlot(Instant)} / {@link StudentVerification#dueForExpiry(Instant)}
 * 同判据（这两处一旦分叉，审核队列与快照就会给出相反结论）。
 *
 * <p><b>V9 少了一列，本类用现有列做无损等价实现</b>：聚合的 {@link StudentNumberFingerprint} 有三个值
 * （{@code digest}/{@code hmacIndex}/{@code maskedValue}），表里只有 {@code student_number_digest}
 * （列注释写着"学号密文"）与 {@code student_number_hmac} 两列，掩码无处可放——而
 * {@link StudentNumberFingerprint} 的构造器要求掩码非空且含 {@code *}（审核页与审计文案
 * {@link StudentVerification#maskedStudentNumber()} 直接用它）。处理：{@code student_number_digest}
 * 按该列语义存 AES-256-GCM 容器，明文是 {@code digest + '\n' + maskedValue}，AAD 绑
 * {@code student-verification:<verificationId>:student-number}；{@code student_number_hmac} 保持明文
 * 十六进制（等值索引，加密就查不动了）。不新增列即可无损往返，代价是"摘要列里放的不是裸摘要"，
 * 导入侧要逐行比对摘要必须先解密。V10 的正解：
 * {@code ALTER TABLE student_verification ADD COLUMN student_number_masked VARCHAR(64) NOT NULL}，
 * 届时本类把摘要列还原成裸摘要。
 *
 * <p>{@code uk_verification_number (tenant_id, student_number_hmac)} 是硬唯一，与端口
 * {@link #findOccupyingHmacIndex} 允许"同一账号重新提交"的语义冲突（详见交付报告）：
 * {@link #insert(StudentVerification)} 命中该索引时抛 {@link ErrorCode#STUDENT_NUMBER_CONFLICT}，
 * 不把 SQL 异常冒成 500。
 */
public final class JooqStudentVerificationRepository implements StudentVerificationRepository {

    private static final Table<?> VERIFICATION = table(name("student_verification"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<String> VERIFICATION_TYPE = field(name("verification_type"), String.class);
    private static final Field<String> VERIFICATION_SOURCE = field(name("verification_source"), String.class);
    private static final Field<byte[]> STUDENT_NUMBER_DIGEST = field(name("student_number_digest"), byte[].class);
    private static final Field<String> STUDENT_NUMBER_HMAC = field(name("student_number_hmac"), String.class);
    private static final Field<String> EVIDENCE_OBJECT_KEY = field(name("evidence_object_key"), String.class);
    private static final Field<LocalDateTime> APPLIED_AT = field(name("applied_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> VERIFIED_AT = field(name("verified_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<byte[]> REVIEWER_ID = field(name("reviewer_id"), byte[].class);
    private static final Field<LocalDateTime> REVIEWED_AT = field(name("reviewed_at"), LocalDateTime.class);
    private static final Field<String> REVIEW_REASON = field(name("review_reason"), String.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> REVIEW_DEADLINE_AT =
            field(name("review_deadline_at"), LocalDateTime.class);
    private static final Field<byte[]> REVOKED_BY = field(name("revoked_by"), byte[].class);
    private static final Field<String> REVOKE_REASON = field(name("revoke_reason"), String.class);

    private static final Field<String> PROGRESS = field(name("evidence_progress"), String.class);
    private static final Field<Long> LATEST = field(name("latest_evidence_version"), Long.class);
    private static final Field<Long> CURRENT = field(name("current_evidence_version"), Long.class);
    private static final Field<Long> REVIEWED = field(name("reviewed_evidence_version"), Long.class);

    static final int REASON_WIDTH = 512;
    static final int EVIDENCE_KEY_WIDTH = 256;
    static final int HMAC_WIDTH = 64;
    static final int DIGEST_WIDTH = 128;
    static final int DIGEST_COLUMN_WIDTH = 512;
    /** 摘要(≤128) + 分隔符(1) + 掩码(学号上限 32) 的明文上限。 */
    static final int FINGERPRINT_PLAINTEXT_WIDTH = 200;

    private static final String PENDING = VerificationStatus.PENDING.name();
    private static final String VERIFIED = VerificationStatus.VERIFIED.name();
    private static final char FINGERPRINT_SEPARATOR = '\n';

    /** 显式投影：内联表没有列元数据，{@code *} 读回的 DATETIME(6) 会变成 java.sql.Timestamp。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, STATUS, VERIFICATION_TYPE,
            VERIFICATION_SOURCE, STUDENT_NUMBER_DIGEST, STUDENT_NUMBER_HMAC, EVIDENCE_OBJECT_KEY, APPLIED_AT,
            VERIFIED_AT, EXPIRES_AT, REVOKED_AT, REVIEWER_ID, REVIEWED_AT, REVIEW_REASON, POLICY_VERSION, VERSION,
            REVIEW_DEADLINE_AT, REVOKED_BY, REVOKE_REASON, PROGRESS, LATEST, CURRENT, REVIEWED};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqStudentVerificationRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override public List<StudentVerification> expiredOccupants(long schoolId, PublicId account, String hmac, Instant now) {
        return dsl.select(COLUMNS).from(VERIFICATION).where(TENANT_ID.eq(schoolId))
                .and(ACCOUNT_ID.eq(IdentityValues.bytes(account)).or(STUDENT_NUMBER_HMAC.eq(hmac)))
                .and(duePredicate(now)).orderBy(ID.asc()).forUpdate().fetch(this::map);
    }

    @Override
    public void insertSlot(Slot slot) {
        dsl.execute("""
            INSERT INTO student_verification_evidence
                (evidence_id,tenant_id,verification_id,evidence_version,staging_object_key,sealed_object_key,
                 status,upload_expires_at,purge_after) VALUES (?,?,?,?,?,?,?,?,?)
            """, IdentityValues.bytes(slot.id()), slot.schoolId(), IdentityValues.bytes(slot.verificationId()),
                slot.version(), slot.stagingKey(), slot.sealedKey(), slot.status(), utc(slot.uploadExpiresAt()),
                utc(slot.purgeAfter()));
    }

    @Override public Optional<Slot> slot(long schoolId, PublicId id, long version) {
        return dsl.fetchOptional("""
            SELECT * FROM student_verification_evidence WHERE tenant_id=? AND verification_id=? AND evidence_version=?
            """, schoolId, IdentityValues.bytes(id), version).map(this::slot);
    }

    private Slot slot(Record row) {
        return new Slot(IdentityValues.id(row.get("evidence_id", byte[].class)), row.get("tenant_id", Long.class),
                IdentityValues.id(row.get("verification_id", byte[].class)), row.get("evidence_version", Long.class),
                row.get("staging_object_key", String.class), row.get("sealed_object_key", String.class),
                row.get("status", String.class), IdentityValues.instant(row.get("upload_expires_at", LocalDateTime.class)),
                IdentityValues.instant(row.get("purge_after", LocalDateTime.class)));
    }

    @Override public void renewSlot(Slot slot, Instant expiresAt, Instant purgeAfter) {
        requireSlotUpdate(dsl.execute("""
            UPDATE student_verification_evidence SET upload_expires_at=GREATEST(upload_expires_at,?),
            purge_after=GREATEST(purge_after,?) WHERE evidence_id=? AND status='STAGED'
            """, utc(expiresAt), utc(purgeAfter), IdentityValues.bytes(slot.id())));
    }

    @Override public void confirmSlot(Slot slot, com.feige.v2.identity.port.VerificationEvidencePort.FrozenEvidence frozen) {
        requireSlotUpdate(dsl.execute("""
            UPDATE student_verification_evidence SET status='CONFIRMED',byte_size=?,detected_mime=?,sha256=?,
            confirmed_at=?,purge_after=NULL WHERE evidence_id=? AND status='STAGED'
            """, frozen.byteSize(), frozen.detectedMime(), frozen.sha256(), utc(frozen.verifiedAt()), IdentityValues.bytes(slot.id())));
    }

    @Override public void schedulePurge(long schoolId, PublicId id, Instant purgeAfter) {
        dsl.execute("""
            UPDATE student_verification_evidence SET purge_after=COALESCE(LEAST(purge_after,GREATEST(upload_expires_at,?)),GREATEST(upload_expires_at,?))
            WHERE tenant_id=? AND verification_id=? AND status IN ('CONFIRMED','LEGACY')
            """, utc(purgeAfter), utc(purgeAfter), schoolId, IdentityValues.bytes(id));
    }

    @Override public List<Slot> dueSlots(Instant now, int limit) {
        return dsl.fetch("""
            SELECT * FROM student_verification_evidence WHERE purge_after<=? AND upload_expires_at<=?
            ORDER BY purge_after,evidence_id LIMIT ?
            """, utc(now), utc(now), limit).map(this::slot);
    }

    @Override public boolean claimPurge(Slot slot, Instant now) {
        return dsl.execute("""
            UPDATE student_verification_evidence SET status='PURGING',purge_after=?
            WHERE evidence_id=? AND purge_after<=? AND upload_expires_at<=?
            """, utc(now.plusSeconds(300)), IdentityValues.bytes(slot.id()), utc(now), utc(now)) == 1;
    }

    @Override public void completePurge(Slot slot) {
        dsl.execute("""
            UPDATE student_verification_evidence e JOIN student_verification v
              ON v.tenant_id=e.tenant_id AND v.id=e.verification_id
            SET e.status='PURGED', e.purge_after=DATE_ADD(e.purge_after, INTERVAL 1 DAY),
                v.evidence_progress=IF(v.current_evidence_version=e.evidence_version AND v.evidence_progress='READY',
                                       'PURGED',v.evidence_progress),
                v.current_evidence_version=IF(v.current_evidence_version=e.evidence_version,NULL,v.current_evidence_version)
            WHERE e.evidence_id=? AND e.status='PURGING'
            """, IdentityValues.bytes(slot.id()));
    }

    @Override public void retryPurge(Slot slot, Instant retryAt) {
        dsl.execute("""
            UPDATE student_verification_evidence SET purge_after=? WHERE evidence_id=? AND status='PURGING'
            """, utc(retryAt), IdentityValues.bytes(slot.id()));
    }

    private static void requireSlotUpdate(int affected) {
        if (affected != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("材料槽状态已变化");
    }

    @Override
    public Optional<StudentVerification> findById(PublicId verificationId) {
        Objects.requireNonNull(verificationId, "verificationId");
        return fetchOne(ID.eq(UuidBytes.toBytes(verificationId.uuid())));
    }

    @Override
    public Optional<StudentVerification> findOccupyingSlot(PublicId accountId, long schoolId, Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        return fetchLatest(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid()))
                .and(TENANT_ID.eq(schoolId))
                .and(occupying(now)));
    }

    @Override
    public Optional<StudentVerification> findOccupyingHmacIndex(String hmacIndex, long schoolId,
                                                               PublicId excludeAccountId, Instant now) {
        if (hmacIndex == null || hmacIndex.isBlank()) {
            return Optional.empty();
        }
        SelectConditionStep<Record> query = dsl.select(COLUMNS).from(VERIFICATION)
                // 只走 HMAC 索引：密文列不可比较，明文学号不在仓储层。
                .where(STUDENT_NUMBER_HMAC.eq(hmacIndex))
                .and(TENANT_ID.eq(schoolId))
                .and(occupying(now));
        if (excludeAccountId != null) {
            query = query.and(ACCOUNT_ID.ne(UuidBytes.toBytes(excludeAccountId.uuid())));
        }
        return query.orderBy(ID.desc()).limit(1).fetch(this::map).stream().findFirst();
    }

    @Override
    public List<StudentVerification> findByAccountAndSchool(PublicId accountId, long schoolId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.select(COLUMNS).from(VERIFICATION)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(TENANT_ID.eq(schoolId))
                .orderBy(APPLIED_AT.asc(), ID.asc())
                .fetch(this::map);
    }

    @Override
    public Optional<StudentVerification> findLatestForAccount(PublicId accountId, long schoolId, Instant now) {
        // 优先仍占坑的那条：审核中的历史记录不得掩盖"当前有效结论"。
        PublicId account = Objects.requireNonNull(accountId, "accountId");
        return findOccupyingSlot(account, schoolId, now).or(() -> fetchLatest(
                ACCOUNT_ID.eq(UuidBytes.toBytes(account.uuid())).and(TENANT_ID.eq(schoolId))));
    }

    @Override
    public CursorPage<StudentVerification> listForReview(long schoolId, VerificationStatus status,
                                                        PublicId afterVerificationId, int limit, StudentVerification.Progress progress) {
        Objects.requireNonNull(status, "status");
        int pageSize = Math.max(1, limit);
        SelectConditionStep<Record> query = dsl.select(COLUMNS).from(VERIFICATION)
                .where(TENANT_ID.eq(schoolId))
                .and(STATUS.eq(status.name()));
        if (progress != null) query = query.and(PROGRESS.eq(progress.name()));
        if (afterVerificationId != null) {
            query = query.and(ID.gt(UuidBytes.toBytes(afterVerificationId.uuid())));
        }
        List<StudentVerification> fetched = query
                // BINARY(16) 是大端 UUIDv7：ORDER BY id 即提交先后序，不在 Java 里重排。
                .orderBy(ID.asc())
                .limit(pageSize + 1)
                .fetch(this::map);
        return IdentityValues.pageOf(fetched, pageSize, verification -> verification.verificationId().value());
    }

    @Override
    public List<StudentVerification> findDueForExpiry(Instant now, PublicId afterVerificationId, int limit) {
        Objects.requireNonNull(now, "now");
        int pageSize = Math.max(1, limit);
        SelectConditionStep<Record> query = dsl.select(COLUMNS).from(VERIFICATION)
                .where(STATUS.in(PENDING, VERIFIED))
                .and(duePredicate(now));
        if (afterVerificationId != null) {
            query = query.and(ID.gt(UuidBytes.toBytes(afterVerificationId.uuid())));
        }
        return query.orderBy(ID.asc()).limit(pageSize).fetch(this::map);
    }

    @Override
    public StudentVerification insert(StudentVerification verification) {
        Objects.requireNonNull(verification, "verification");
        requireFreshVersion(verification.version(), "学生认证记录", verification.verificationId());
        try {
            dsl.insertInto(VERIFICATION)
                    .set(ID, UuidBytes.toBytes(verification.verificationId().uuid()))
                    .set(TENANT_ID, verification.schoolId())
                    .set(ACCOUNT_ID, UuidBytes.toBytes(verification.accountId().uuid()))
                    .set(STATUS, verification.status().name())
                    .set(PROGRESS, verification.material().progress().name())
                    .set(LATEST, verification.material().latestVersion())
                    .set(CURRENT, verification.material().currentVersion())
                    .set(REVIEWED, verification.material().reviewedVersion())
                    .set(VERIFICATION_TYPE, verification.verificationType().name())
                    .set(VERIFICATION_SOURCE, verification.verificationSource().name())
                    .set(STUDENT_NUMBER_DIGEST, sealFingerprint(verification))
                    .set(STUDENT_NUMBER_HMAC, hmacOf(verification))
                    .set(EVIDENCE_OBJECT_KEY, evidenceKey(verification))
                    .set(APPLIED_AT, utc(verification.submittedAt()))
                    .set(VERIFIED_AT, utc(verification.verifiedAt()))
                    .set(EXPIRES_AT, utc(verification.expiresAt()))
                    .set(REVOKED_AT, utc(verification.revokedAt()))
                    .set(REVIEWER_ID, IdentityValues.bytes(verification.reviewerId()))
                    .set(REVIEWED_AT, utc(verification.reviewedAt()))
                    .set(REVIEW_REASON, truncate(verification.reviewReason(), REASON_WIDTH))
                    .set(POLICY_VERSION, verification.policyVersionAtSubmit())
                    .set(VERSION, verification.version())
                    .set(REVIEW_DEADLINE_AT, utc(verification.reviewDeadlineAt()))
                    .set(REVOKED_BY, IdentityValues.bytes(verification.revokedBy()))
                    .set(REVOKE_REASON, truncate(verification.revokeReason(), REASON_WIDTH))
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning，
            // 表现出来就是"0 行受影响 → 已存在"。只有数据库明确判定的唯一键冲突才走下面的分类。
            if (!IdentityValues.isDuplicateKey(ex)) {
                throw ex;
            }
                boolean numberTaken = dsl.fetchExists(dsl.selectOne().from(VERIFICATION)
                        .where(STUDENT_NUMBER_HMAC.eq(verification.studentNumber().hmacIndex()))
                        .and(TENANT_ID.eq(verification.schoolId())));
                if (numberTaken) {
                    throw ErrorCode.STUDENT_NUMBER_CONFLICT.of("该学号在本校已存在认证记录"
                            + "（uk_verification_number 冲突）: " + verification.verificationId());
                }
                throw ErrorCode.CONFLICT.of("学生认证记录 " + verification.verificationId() + " 已存在（主键 id 冲突）");
        }
        return verification;
    }

    @Override
    public StudentVerification update(StudentVerification next, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        IdentityValues.requireNextVersion(next.version(), expectedVersion + 1, "学生认证记录",
                next.verificationId());
        int affected = dsl.update(VERIFICATION)
                .set(TENANT_ID, next.schoolId())
                .set(ACCOUNT_ID, UuidBytes.toBytes(next.accountId().uuid()))
                .set(STATUS, next.status().name())
                .set(PROGRESS, next.material().progress().name())
                .set(LATEST, next.material().latestVersion())
                .set(CURRENT, next.material().currentVersion())
                .set(REVIEWED, next.material().reviewedVersion())
                .set(VERIFICATION_TYPE, next.verificationType().name())
                .set(VERIFICATION_SOURCE, next.verificationSource().name())
                .set(STUDENT_NUMBER_DIGEST, sealFingerprint(next))
                .set(STUDENT_NUMBER_HMAC, hmacOf(next))
                .set(EVIDENCE_OBJECT_KEY, evidenceKey(next))
                .set(APPLIED_AT, utc(next.submittedAt()))
                .set(VERIFIED_AT, utc(next.verifiedAt()))
                .set(EXPIRES_AT, utc(next.expiresAt()))
                .set(REVOKED_AT, utc(next.revokedAt()))
                .set(REVIEWER_ID, IdentityValues.bytes(next.reviewerId()))
                .set(REVIEWED_AT, utc(next.reviewedAt()))
                .set(REVIEW_REASON, truncate(next.reviewReason(), REASON_WIDTH))
                .set(POLICY_VERSION, next.policyVersionAtSubmit())
                .set(REVIEW_DEADLINE_AT, utc(next.reviewDeadlineAt()))
                .set(REVOKED_BY, IdentityValues.bytes(next.revokedBy()))
                .set(REVOKE_REASON, truncate(next.revokeReason(), REASON_WIDTH))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.verificationId().uuid())))
                .and(TENANT_ID.eq(next.schoolId()))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("学生认证记录 " + next.verificationId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return next;
    }

    /**
     * "仍占坑"谓词：{@link StudentVerification#occupiesSlot(Instant)} 的 SQL 等价式。
     *
     * <p>边界用严格大于：{@code effectiveStatus} 里 {@code !now.isBefore(deadline)} 即为 EXPIRED，
     * 所以 {@code now == deadline} 的那条记录已经不再占坑。
     */
    static Condition occupying(Instant now) {
        LocalDateTime at = utc(now);
        return STATUS.eq(PENDING).and(REVIEW_DEADLINE_AT.gt(at))
                .or(STATUS.eq(VERIFIED).and(EXPIRES_AT.gt(at)));
    }

    /** "已到期"谓词：与 {@link StudentVerification#dueForExpiry(Instant)} 同边界（{@code now >= deadline}）。 */
    static Condition duePredicate(Instant now) {
        LocalDateTime at = utc(now);
        return STATUS.eq(PENDING).and(REVIEW_DEADLINE_AT.le(at))
                .or(STATUS.eq(VERIFIED).and(EXPIRES_AT.le(at)));
    }

    /** 包级可见：单测据此复核 AAD 绑定与"摘要 + 掩码"的无损往返。 */
    byte[] sealFingerprint(StudentVerification verification) {
        StudentNumberFingerprint fingerprint = verification.studentNumber();
        IdentityValues.requireWidth(fingerprint.digest(), DIGEST_WIDTH, "student_number 摘要", "学生认证记录");
        String plaintext = fingerprint.digest() + FINGERPRINT_SEPARATOR + fingerprint.maskedValue();
        IdentityValues.requireWidth(plaintext, FINGERPRINT_PLAINTEXT_WIDTH, "student_number 指纹", "学生认证记录");
        return IdentityValues.requireWidth(
                cipher.encrypt(plaintext, fingerprintAad(verification.verificationId())),
                DIGEST_COLUMN_WIDTH, "student_number_digest", "学生认证记录");
    }

    /** @return {@code [digest, maskedValue]}；HMAC 索引不在这个容器里，它单独占一列供等值查询。 */
    String[] openFingerprintParts(PublicId verificationId, byte[] sealed) {
        String plaintext = cipher.decryptToText(sealed, fingerprintAad(verificationId));
        int split = plaintext.indexOf(FINGERPRINT_SEPARATOR);
        if (split <= 0 || split == plaintext.length() - 1) {
            throw ErrorCode.INTERNAL_ERROR.of("学生认证记录 " + verificationId
                    + " 的 student_number_digest 不是本仓储写出的指纹容器（缺分隔符）");
        }
        return new String[] {plaintext.substring(0, split), plaintext.substring(split + 1)};
    }

    static String fingerprintAad(PublicId verificationId) {
        return "student-verification:" + verificationId.value() + ":student-number";
    }

    private String hmacOf(StudentVerification verification) {
        return IdentityValues.requireWidth(verification.studentNumber().hmacIndex(), HMAC_WIDTH,
                "student_number_hmac", "学生认证记录");
    }

    private String evidenceKey(StudentVerification verification) {
        return IdentityValues.requireWidth(verification.evidenceRef(), EVIDENCE_KEY_WIDTH,
                "evidence_object_key", "学生认证记录");
    }

    private Optional<StudentVerification> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(VERIFICATION).where(condition).limit(1).fetch(this::map).stream().findFirst();
    }

    /** 同一账号可能有多条历史记录（驳回后重提），取 id 最大的一条即最新提交。 */
    private Optional<StudentVerification> fetchLatest(Condition condition) {
        return dsl.select(COLUMNS).from(VERIFICATION).where(condition).orderBy(ID.desc()).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    StudentVerification map(Record row) {
        PublicId verificationId = requireColumn(IdentityValues.id(row.get(ID)), "id", "学生认证记录", null);
        Long schoolId = requireColumn(row.get(TENANT_ID), "tenant_id", "学生认证记录", verificationId);
        PublicId accountId = requireColumn(IdentityValues.id(row.get(ACCOUNT_ID)), "account_id", "学生认证记录",
                verificationId);
        VerificationStatus status = VerificationStatus
                .fromStorage(requireColumn(row.get(STATUS), "status", "学生认证记录", verificationId)
                        .trim().toUpperCase(Locale.ROOT));
        StudentNumberFingerprint fingerprint = openFingerprint(row, verificationId);
        LocalDateTime reviewDeadline = row.get(REVIEW_DEADLINE_AT);
        LocalDateTime expiresAt = row.get(EXPIRES_AT);
        // effectiveStatus(now) 在 PENDING 支读 review_deadline_at、VERIFIED 支读 expires_at：
        // 相应状态下这两列必须是事实，NULL 会让聚合抛 NullPointerException 而不是可定位的错误。
        if (status == VerificationStatus.PENDING && reviewDeadline == null) {
            throw ErrorCode.INTERNAL_ERROR.of("学生认证记录 " + verificationId
                    + " 处于 PENDING 但 review_deadline_at 为 NULL（V9 新增列没有回填）");
        }
        if (status == VerificationStatus.VERIFIED && expiresAt == null) {
            throw ErrorCode.INTERNAL_ERROR.of("学生认证记录 " + verificationId
                    + " 处于 VERIFIED 但 expires_at 为 NULL");
        }
        return new StudentVerification(verificationId, accountId, schoolId, status,
                VerificationType.fromStorage(requireColumn(row.get(VERIFICATION_TYPE), "verification_type",
                        "学生认证记录", verificationId)),
                VerificationSource.valueOf(requireColumn(row.get(VERIFICATION_SOURCE), "verification_source",
                        "学生认证记录", verificationId).trim().toUpperCase(Locale.ROOT)),
                fingerprint,
                row.get(EVIDENCE_OBJECT_KEY),
                requireColumn(row.get(POLICY_VERSION), "policy_version", "学生认证记录", verificationId),
                IdentityValues.requireInstant(row.get(APPLIED_AT), "applied_at", "学生认证记录", verificationId),
                IdentityValues.instant(reviewDeadline),
                IdentityValues.instant(row.get(REVIEWED_AT)),
                IdentityValues.id(row.get(REVIEWER_ID)),
                row.get(REVIEW_REASON),
                IdentityValues.instant(row.get(VERIFIED_AT)),
                IdentityValues.instant(expiresAt),
                IdentityValues.instant(row.get(REVOKED_AT)),
                IdentityValues.id(row.get(REVOKED_BY)),
                row.get(REVOKE_REASON),
                requireColumn(row.get(VERSION), "version", "学生认证记录", verificationId),
                new StudentVerification.Material(StudentVerification.Progress.valueOf(row.get(PROGRESS)),
                        row.get(LATEST), row.get(CURRENT), row.get(REVIEWED)));
    }

    private StudentNumberFingerprint openFingerprint(Record row, PublicId verificationId) {
        byte[] sealed = requireColumn(row.get(STUDENT_NUMBER_DIGEST), "student_number_digest", "学生认证记录",
                verificationId);
        String hmacIndex = requireColumn(row.get(STUDENT_NUMBER_HMAC), "student_number_hmac", "学生认证记录",
                verificationId);
        String[] parts = openFingerprintParts(verificationId, sealed);
        return new StudentNumberFingerprint(parts[0], hmacIndex, parts[1]);
    }
}
