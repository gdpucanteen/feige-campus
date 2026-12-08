package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.StudentNumberFingerprint;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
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
 * {@link JooqStudentVerificationRepository} 的 SQL 与映射断言（与 {@link JooqCredentialRepositoryTest}
 * 同一套 MockConnection 手法：不接库，只记录语句形状与绑定值）。
 *
 * <p>本类最容易写错、也最值得钉死的四件事：
 * <ul>
 *   <li>"仍占坑 / 已到期"两个谓词必须展开成 {@code PENDING + review_deadline_at} 与
 *       {@code VERIFIED + expires_at} 两支，且时刻由调用方注入——SQL 里出现 {@code NOW()} 直接失败；</li>
 *   <li>学号指纹走"摘要 + \n + 掩码"的 AES-GCM 容器（V9 缺掩码列的无损等价实现），AAD 必须绑定本行；</li>
 *   <li>update 是 version CAS：WHERE 带期望版本，0 行即乐观锁冲突，版本不连续在碰库前拒绝；</li>
 *   <li>insert 只把数据库明确判定的唯一键冲突翻译成稳定错误，其余失败必须原样冒出
 *       （回归到 INSERT IGNORE / on duplicate key 语义即失败）。</li>
 * </ul>
 */
class JooqStudentVerificationRepositoryTest {

    /** 与仓储 COLUMNS 同序的投影：行按位置填，断言绑定值时也按下标对照。 */
    private static final Field<?>[] ROW = {
            field(name("id"), byte[].class),
            field(name("tenant_id"), Long.class),
            field(name("account_id"), byte[].class),
            field(name("status"), String.class),
            field(name("verification_type"), String.class),
            field(name("verification_source"), String.class),
            field(name("student_number_digest"), byte[].class),
            field(name("student_number_hmac"), String.class),
            field(name("evidence_object_key"), String.class),
            field(name("applied_at"), LocalDateTime.class),
            field(name("verified_at"), LocalDateTime.class),
            field(name("expires_at"), LocalDateTime.class),
            field(name("revoked_at"), LocalDateTime.class),
            field(name("reviewer_id"), byte[].class),
            field(name("reviewed_at"), LocalDateTime.class),
            field(name("review_reason"), String.class),
            field(name("policy_version"), Long.class),
            field(name("version"), Long.class),
            field(name("review_deadline_at"), LocalDateTime.class),
            field(name("revoked_by"), byte[].class),
            field(name("revoke_reason"), String.class),
            field(name("evidence_progress"), String.class), field(name("latest_evidence_version"), Long.class),
            field(name("current_evidence_version"), Long.class), field(name("reviewed_evidence_version"), Long.class)};

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long SCHOOL_ID = 9501L;
    private static final int REVIEW_WINDOW_DAYS = 14;
    /** 摘要列的明文分隔符：与仓储 {@code FINGERPRINT_SEPARATOR} 的约定一致。 */
    private static final String FINGERPRINT_SEPARATOR = "\n";
    private static final String DIGEST = "8f4b1c2d3e4f5061728394a5b6c7d8e9f0a1b2c3d4e5f60718293a4b5c6d7e8f";
    private static final String HMAC = "3d71c90b1f2e3d4c5b6a79880716f5e4d3c2b1a0f9e8d7c6b5a4938271605f4e";
    private static final String MASKED = "2021*****1234";
    private static final String EVIDENCE_KEY = "evidence/student-card/obj-1";
    private static final PublicId REVIEWER = PublicId.random();
    private static final PublicId ACTOR = PublicId.random();

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqStudentVerificationRepository repository =
            new JooqStudentVerificationRepository(db.dsl(), cipher);

    // ---- 行与聚合的构造 ---------------------------------------------------------------

    private static StudentNumberFingerprint fingerprint() {
        return new StudentNumberFingerprint(DIGEST, HMAC, MASKED);
    }

    private static StudentVerification submitted(PublicId verificationId, PublicId accountId) {
        return StudentVerification.submit(verificationId, accountId, SCHOOL_ID, VerificationType.STUDENT_CARD,
                VerificationSource.MANUAL_REVIEW, fingerprint(), EVIDENCE_KEY, 3L, T0,
                IdentityPolicy.standard());
    }

    private byte[] sealedDigest(PublicId verificationId) {
        return cipher.encrypt(DIGEST + FINGERPRINT_SEPARATOR + MASKED,
                JooqStudentVerificationRepository.fingerprintAad(verificationId));
    }

    private Object[] verificationRow(PublicId verificationId, PublicId accountId, String status,
                                     LocalDateTime verifiedAt, LocalDateTime expiresAt, LocalDateTime revokedAt,
                                     byte[] reviewerId, LocalDateTime reviewedAt, String reviewReason,
                                     LocalDateTime reviewDeadlineAt, byte[] revokedBy, String revokeReason) {
        return new Object[] {UuidBytes.toBytes(verificationId.uuid()), SCHOOL_ID,
                UuidBytes.toBytes(accountId.uuid()), status, "STUDENT_CARD", "MANUAL_REVIEW",
                sealedDigest(verificationId), HMAC, EVIDENCE_KEY, UTC_T0, verifiedAt, expiresAt, revokedAt,
                reviewerId, reviewedAt, reviewReason, 3L, 1L, reviewDeadlineAt, revokedBy, revokeReason, "LEGACY_UNCONFIRMED", 0L, null, null};
    }

    private Object[] pendingRow(PublicId verificationId, PublicId accountId) {
        return verificationRow(verificationId, accountId, "PENDING", null, null, null, null, null, null,
                UTC_T0.plusDays(REVIEW_WINDOW_DAYS), null, null);
    }

    private Object[] verifiedRow(PublicId verificationId, PublicId accountId, LocalDateTime verifiedAt,
                                 LocalDateTime expiresAt) {
        return verificationRow(verificationId, accountId, "VERIFIED", verifiedAt, expiresAt, null,
                UuidBytes.toBytes(REVIEWER.uuid()), UTC_T0, "学生证信息清晰", UTC_T0.plusDays(REVIEW_WINDOW_DAYS),
                null, null);
    }

    private Object[] revokedRow(PublicId verificationId, PublicId accountId) {
        return verificationRow(verificationId, accountId, "REVOKED", UTC_T0.plusHours(1),
                UTC_T0.plusDays(365), UTC_T0.plusDays(2), UuidBytes.toBytes(REVIEWER.uuid()),
                UTC_T0.plusHours(1), "学生证信息清晰", UTC_T0.plusDays(REVIEW_WINDOW_DAYS),
                UuidBytes.toBytes(ACTOR.uuid()), "毕业离校注销");
    }

    // ---- 读路径：投影 / 指纹往返 / 缺列防炸 -------------------------------------------

    @Test
    @DisplayName("findById 全列无损往返：显式投影（无 SELECT *），指纹容器按本行 AAD 解出摘要与掩码")
    void findByIdRoundTripsEveryColumn() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, pendingRow(verificationId, accountId));

        StudentVerification loaded = repository.findById(verificationId).orElseThrow();

        assertThat(loaded.verificationId()).isEqualTo(verificationId);
        assertThat(loaded.accountId()).isEqualTo(accountId);
        assertThat(loaded.schoolId()).isEqualTo(SCHOOL_ID);
        assertThat(loaded.status()).isEqualTo(VerificationStatus.PENDING);
        assertThat(loaded.verificationType()).isEqualTo(VerificationType.STUDENT_CARD);
        assertThat(loaded.verificationSource()).isEqualTo(VerificationSource.MANUAL_REVIEW);
        assertThat(loaded.studentNumber().digest()).isEqualTo(DIGEST);
        assertThat(loaded.studentNumber().hmacIndex()).isEqualTo(HMAC);
        assertThat(loaded.studentNumber().maskedValue()).isEqualTo(MASKED);
        assertThat(loaded.evidenceRef()).isEqualTo(EVIDENCE_KEY);
        assertThat(loaded.policyVersionAtSubmit()).isEqualTo(3L);
        assertThat(loaded.submittedAt()).isEqualTo(T0);
        assertThat(loaded.reviewDeadlineAt()).isEqualTo(T0.plus(Duration.ofDays(REVIEW_WINDOW_DAYS)));
        assertThat(loaded.version()).isEqualTo(1L);
        assertThat(db.lastSql())
                .as("内联表没有列元数据，必须显式投影，否则 DATETIME(6) 读回成 Timestamp")
                .doesNotContain("*");
        assertThat(db.wherePart()).contains("`id` = ?");
    }

    @Test
    @DisplayName("查不到就是空 Optional，不造半截聚合")
    void findByIdMissingRowIsEmpty() {
        assertThat(repository.findById(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("指纹容器被换掉或损坏时报可定位错误，不返回伪造的学号")
    void corruptFingerprintContainerFailsLoudly() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        Object[] row = pendingRow(verificationId, accountId);
        row[6] = cipher.encrypt("no-separator-here", JooqStudentVerificationRepository.fingerprintAad(verificationId));
        db.enqueueRows(ROW, row);

        assertRejected(ErrorCode.INTERNAL_ERROR, "指纹容器", () -> repository.findById(verificationId));
    }

    @Test
    @DisplayName("PENDING 缺 review_deadline_at、VERIFIED 缺 expires_at：V9 补列没回填的行必须响亮失败")
    void rowsMissingPolicyColumnsFailLoudly() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        Object[] pendingWithoutDeadline = pendingRow(verificationId, accountId);
        pendingWithoutDeadline[18] = null;
        db.enqueueRows(ROW, pendingWithoutDeadline);
        assertRejected(ErrorCode.INTERNAL_ERROR, "review_deadline_at", () -> repository.findById(verificationId));

        Object[] verifiedWithoutExpiry = verifiedRow(verificationId, accountId,
                UTC_T0.minusHours(1), UTC_T0.plusDays(365));
        verifiedWithoutExpiry[11] = null;
        db.enqueueRows(ROW, verifiedWithoutExpiry);
        assertRejected(ErrorCode.INTERNAL_ERROR, "expires_at", () -> repository.findById(verificationId));
    }

    @Test
    @DisplayName("过期判定读回：库里 VERIFIED 是既成事实，effectiveStatus 过了 expires_at 即 EXPIRED")
    void expiredVerifiedRowKeepsStorageFactButEffectiveStateExpires() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        LocalDateTime past = LocalDateTime.ofInstant(T0.minusSeconds(3600), ZoneOffset.UTC);
        db.enqueueRows(ROW, verifiedRow(verificationId, accountId, past, past));

        StudentVerification loaded = repository.findById(verificationId).orElseThrow();

        assertThat(loaded.status()).as("库内状态是既成事实，读路径不悄悄改写").isEqualTo(VerificationStatus.VERIFIED);
        assertThat(loaded.effectiveStatus(T0)).isEqualTo(VerificationStatus.EXPIRED);
        assertThat(loaded.occupiesSlot(T0)).as("过期后不再占坑").isFalse();
        assertThat(loaded.dueForExpiry(T0)).as("到期任务要能扫到它").isTrue();
    }

    // ---- 占坑判定与审核队列 -----------------------------------------------------------

    @Test
    @DisplayName("findOccupyingSlot：谓词是 PENDING+deadline 与 VERIFIED+expires 两支，时刻由调用方注入，绝无 NOW()")
    void occupyingPredicateInjectsTimeAndScopesAccountAndSchool() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        Instant now = T0.plusSeconds(60);
        db.enqueueRows(ROW, pendingRow(verificationId, accountId));

        assertThat(repository.findOccupyingSlot(accountId, SCHOOL_ID, now)).isPresent();

        assertThat(db.wherePart())
                .contains("`account_id` = ?")
                .contains("`tenant_id` = ?")
                .contains("`status` = ?")
                .contains("`review_deadline_at` > ?")
                .contains("`expires_at` > ?");
        LocalDateTime expected = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // 末尾的 1 是 LIMIT ?：占坑判定只取一条，绑定值同样要显式可见。
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(accountId.uuid()), SCHOOL_ID,
                "PENDING", expected, "VERIFIED", expected, 1L);
        assertThat(db.lastSql()).as("是否仍有效是业务判定，不能下沉给数据库时钟").doesNotContainIgnoringCase("now(");
    }

    @Test
    @DisplayName("findOccupyingHmacIndex：只走 HMAC 索引列，排除自己账号，取 id 最大一条")
    void hmacIndexLookupWalksHmacColumnOnly() {
        PublicId verificationId = PublicId.random();
        PublicId otherAccount = PublicId.random();
        db.enqueueRows(ROW, pendingRow(verificationId, otherAccount));

        assertThat(repository.findOccupyingHmacIndex(HMAC, SCHOOL_ID, PublicId.random(), T0)).isPresent();

        assertThat(db.wherePart())
                .contains("`student_number_hmac` = ?")
                .contains("`tenant_id` = ?")
                .as("占坑判定仍然成立，不是裸查索引")
                .contains("`review_deadline_at` > ?")
                .contains("`expires_at` > ?")
                .as("排除自己：同一账号重新提交不算冲突")
                .contains("`account_id` <> ?");
        assertThat(db.lastBindings()[0]).isEqualTo(HMAC);
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` desc").containsIgnoringCase("limit");

        repository.findOccupyingHmacIndex(" ", SCHOOL_ID, null, T0);
        repository.findOccupyingHmacIndex(null, SCHOOL_ID, null, T0);
        assertThat(db.statementCount()).as("空白索引直接短路，不发 SQL").isEqualTo(1);

        db.enqueueRows(ROW, pendingRow(verificationId, otherAccount));
        repository.findOccupyingHmacIndex(HMAC, SCHOOL_ID, null, T0);
        assertThat(db.executed().get(1).wherePart())
                .doesNotContain("<>")
                .doesNotContain("`account_id`");
    }

    @Test
    @DisplayName("findLatestForAccount：优先仍占坑的那条；没有占坑记录才回退到最新一条历史")
    void latestForAccountPrefersOccupyingRecord() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, pendingRow(verificationId, accountId));
        assertThat(repository.findLatestForAccount(accountId, SCHOOL_ID, T0))
                .as("占坑记录直接作为当前结论")
                .isPresent();
        assertThat(db.statementCount()).as("有占坑记录时只发一条查询").isEqualTo(1);

        // 占坑查询返回空（无预置行）时必须回退：恰好多发一条"取 id 最大"的查询，
        // 且该查询不带状态过滤（历史记录不限 PENDING/VERIFIED）。
        assertThat(repository.findLatestForAccount(accountId, SCHOOL_ID, T0)).isEmpty();
        assertThat(db.statementCount()).as("回退路径恰好多发一条查询").isEqualTo(3);
        assertThat(db.executed().get(2).wherePart())
                .as("回退查询不限状态，按 id 取最新")
                .doesNotContain("`status`")
                .contains("`account_id` = ?");
        assertThat(db.executed().get(2).sql()).containsIgnoringCase("order by `id` desc");

        db.enqueueRows(ROW, revokedRow(verificationId, accountId));
        var latest = repository.findLatestForAccount(accountId, SCHOOL_ID, T0);
        assertThat(latest).isPresent();
        assertThat(latest.get().status()).isEqualTo(VerificationStatus.REVOKED);
        assertThat(db.lastSql()).containsIgnoringCase("order by `id` desc");
    }

    @Test
    @DisplayName("findByAccountAndSchool：全量历史按提交顺序（applied_at, id）返回")
    void historyIsOrderedBySubmission() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, pendingRow(verificationId, accountId), revokedRow(verificationId, accountId));

        List<StudentVerification> history = repository.findByAccountAndSchool(accountId, SCHOOL_ID);

        assertThat(history).hasSize(2);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`tenant_id` = ?");
        assertThat(db.wherePart()).as("历史查询不带状态过滤").doesNotContain("`status`");
        assertThat(db.lastSql()).containsIgnoringCase("order by `applied_at` asc").containsIgnoringCase("`id` asc");
    }

    @Test
    @DisplayName("listForReview：limit+1 探测翻页，游标是本页最后一条的 verificationId")
    void reviewQueuePaginatesByUuidv7Cursor() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId third = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, pendingRow(first, accountId), pendingRow(second, accountId), pendingRow(third, accountId));

        CursorPage<StudentVerification> page =
                repository.listForReview(SCHOOL_ID, VerificationStatus.PENDING, first, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).as("游标与 ORDER BY id 排序键同源").isEqualTo(second.value());
        assertThat(db.wherePart())
                .contains("`tenant_id` = ?")
                .contains("`status` = ?")
                .contains("`id` > ?");

        CursorPage<StudentVerification> empty =
                repository.listForReview(SCHOOL_ID, VerificationStatus.REJECTED, null, 2);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.hasMore()).isFalse();
        assertThat(empty.nextCursor()).isNull();
    }

    @Test
    @DisplayName("findDueForExpiry：同时扫 PENDING 审核超时与 VERIFIED 有效期届满，支持游标推进")
    void expiryScanCoversBothDeadlines() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        LocalDateTime past = LocalDateTime.ofInstant(T0.minusSeconds(3600), ZoneOffset.UTC);
        db.enqueueRows(ROW, verifiedRow(verificationId, accountId, past, past));

        List<StudentVerification> due = repository.findDueForExpiry(T0, null, 50);

        assertThat(due).hasSize(1);
        assertThat(db.wherePart())
                .contains("`status` in")
                .contains("`review_deadline_at` <= ?")
                .contains("`expires_at` <= ?");
        assertThat(db.lastSql()).as("时刻注入，不读数据库时钟").doesNotContainIgnoringCase("now(");
        assertThat(db.lastBindings()).contains("PENDING", "VERIFIED");

        db.enqueueRows(ROW, verifiedRow(verificationId, accountId, past, past));
        repository.findDueForExpiry(T0, verificationId, 50);
        assertThat(db.wherePart()).as("游标是上一批最后一条 verificationId").contains("`id` > ?");
    }

    // ---- insert -----------------------------------------------------------------------

    @Test
    @DisplayName("insert 按序绑定全部 21 列：指纹容器用本行 AAD 封装，绝不写 on duplicate key / ignore")
    void insertBindsEveryColumnAndNeverIgnoresConflict() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        StudentVerification verification = submitted(verificationId, accountId);

        repository.insert(verification);

        String sql = db.lastSql();
        assertThat(sql).startsWith("insert into `student_verification`");
        assertThat(sql).as("回退到 INSERT IGNORE 语义即失败：0 行受影响会把真 bug 伪装成已存在")
                .doesNotContainIgnoringCase("on duplicate key")
                .doesNotContainIgnoringCase("ignore");

        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(25);
        assertThat(bindings[4]).isEqualTo("MISSING");
        assertThat(bindings[5]).isEqualTo(1L);
        assertThat(bindings[6]).isNull();
        assertThat(bindings[7]).isNull();
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(verificationId.uuid()));
        assertThat(bindings[1]).isEqualTo(SCHOOL_ID);
        assertThat((byte[]) bindings[2]).isEqualTo(UuidBytes.toBytes(accountId.uuid()));
        assertThat(bindings[3]).isEqualTo("PENDING");
        assertThat(bindings[8]).isEqualTo("STUDENT_CARD");
        assertThat(bindings[9]).isEqualTo("MANUAL_REVIEW");
        assertThat(cipher.decryptToText((byte[]) bindings[10],
                JooqStudentVerificationRepository.fingerprintAad(verificationId)))
                .as("摘要列里是 digest+换行+掩码 的指纹容器，AAD 绑定本行")
                .isEqualTo(DIGEST + FINGERPRINT_SEPARATOR + MASKED);
        assertThat(bindings[11]).isEqualTo(HMAC);
        assertThat(bindings[12]).isEqualTo(EVIDENCE_KEY);
        assertThat(bindings[13]).isEqualTo(UTC_T0);
        assertThat(bindings[14]).isNull();
        assertThat(bindings[15]).isNull();
        assertThat(bindings[16]).isNull();
        assertThat(bindings[17]).isNull();
        assertThat(bindings[18]).isNull();
        assertThat(bindings[19]).isNull();
        assertThat(bindings[20]).isEqualTo(3L);
        assertThat(bindings[21]).as("新增只允许 version 1").isEqualTo(1L);
        assertThat(bindings[22]).isEqualTo(UTC_T0.plusDays(REVIEW_WINDOW_DAYS));
        assertThat(bindings[23]).isNull();
        assertThat(bindings[24]).isNull();
    }

    @Test
    @DisplayName("审核原因按展示字段截断到 512，而不是拒绝整条写入")
    void insertTruncatesDisplayOnlyReason() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        String reason = "审核意见".repeat(260);
        StudentVerification rejected = new StudentVerification(verificationId, accountId, SCHOOL_ID,
                VerificationStatus.REJECTED, VerificationType.STUDENT_CARD, VerificationSource.MANUAL_REVIEW,
                fingerprint(), EVIDENCE_KEY, 3L, T0, T0.plus(Duration.ofDays(REVIEW_WINDOW_DAYS)), T0, REVIEWER, reason,
                null, null, null, null, null, 1L);

        repository.insert(rejected);

        assertThat((String) db.lastBindings()[19]).hasSize(512).isEqualTo(reason.substring(0, 512));
    }

    @Test
    @DisplayName("承载比较语义的列超宽必须在碰库前拒绝：截断 HMAC/摘要等于永久失效")
    void insertRejectsOverwideSecurityColumnsBeforeTouchingDatabase() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();

        StudentVerification wideHmac = StudentVerification.submit(verificationId, accountId, SCHOOL_ID,
                VerificationType.STUDENT_CARD, VerificationSource.MANUAL_REVIEW,
                new StudentNumberFingerprint(DIGEST, "x".repeat(65), MASKED), EVIDENCE_KEY, 3L, T0,
                IdentityPolicy.standard());
        assertRejected(ErrorCode.VALIDATION_FAILED, "student_number_hmac", () -> repository.insert(wideHmac));

        StudentVerification wideDigest = StudentVerification.submit(verificationId, accountId, SCHOOL_ID,
                VerificationType.STUDENT_CARD, VerificationSource.MANUAL_REVIEW,
                new StudentNumberFingerprint("d".repeat(129), HMAC, MASKED), EVIDENCE_KEY, 3L, T0,
                IdentityPolicy.standard());
        assertRejected(ErrorCode.VALIDATION_FAILED, "student_number 摘要", () -> repository.insert(wideDigest));

        assertThat(db.statementCount()).as("宽度校验发生在语句构造期，根本不发 SQL").isZero();
    }

    @Test
    @DisplayName("拿改过状态的聚合去 insert 在碰库前拒绝：新增只允许 version 1")
    void insertRejectsAlreadyVersionedAggregate() {
        StudentVerification approved = submitted(PublicId.random(), PublicId.random())
                .approve(REVIEWER, "学生证信息清晰", T0.plusSeconds(3600), IdentityPolicy.standard());

        assertThatThrownBy(() -> repository.insert(approved))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version 必须为 1");
        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("唯一键冲突按数据库判定分类：学号占用给 STUDENT_NUMBER_CONFLICT，否则按主键冲突；探测只查 HMAC+学校")
    void insertTranslatesOnlyDatabaseAdjudicatedDuplicateKeys() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        StudentVerification verification = submitted(verificationId, accountId);

        db.enqueueDuplicateKey("uk_verification_number");
        db.enqueueExists(true);
        assertRejected(ErrorCode.STUDENT_NUMBER_CONFLICT, "uk_verification_number",
                () -> repository.insert(verification));
        assertThat(db.statementCount()).as("insert + 一次存在性探测").isEqualTo(2);
        assertThat(db.executed().get(1).wherePart())
                .as("分类探测按唯一键的两列查，不猜")
                .contains("`student_number_hmac` = ?")
                .contains("`tenant_id` = ?");

        db.enqueueDuplicateKey("uk_verification_number");
        db.enqueueExists(false);
        assertRejected(ErrorCode.CONFLICT, "已存在", () -> repository.insert(verification));
    }

    @Test
    @DisplayName("非唯一键冲突（列宽溢出、非空违规……）原样冒出，绝不翻译成已存在")
    void insertLeavesNonDuplicateFailuresUntouched() {
        StudentVerification verification = submitted(PublicId.random(), PublicId.random());
        RuntimeException unrelated = new IllegalStateException("boom-not-a-duplicate");
        db.enqueueFailure(unrelated);

        assertThatThrownBy(() -> repository.insert(verification))
                .as("吞掉或改分类都会把真 bug 变成假冲突")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom-not-a-duplicate");
        assertThat(db.statementCount()).isEqualTo(1);
    }

    // ---- update（VERIFIED → REVOKED 的 CAS）-------------------------------------------

    @Test
    @DisplayName("update：SET version = expected + 1，WHERE id = ? AND version = ?，撤销三件套必须落列")
    void updateCasWritesNewVersionUnderExpectedPredicate() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        StudentVerification approved = submitted(verificationId, accountId)
                .approve(REVIEWER, "学生证信息清晰", T0.plusSeconds(3600), IdentityPolicy.standard());
        StudentVerification revoked = approved.revoke(ACTOR, "毕业离校注销", T0.plusSeconds(7200));
        assertThat(revoked.version()).isEqualTo(3L);
        db.enqueueUpdateCount(1);

        repository.update(revoked, approved.version());

        assertThat(db.setPart())
                .contains("`status` = ?")
                .contains("`revoked_at` = ?")
                .contains("`revoked_by` = ?")
                .contains("`revoke_reason` = ?")
                .contains("`version` = ?");
        assertThat(db.wherePart())
                .as("CAS 谓词必须落在 WHERE 里，而不是先查后改")
                .contains("`id` = ?")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).containsSubsequence(3L, UuidBytes.toBytes(verificationId.uuid()), 2L);
    }

    @Test
    @DisplayName("0 行受影响 = 乐观锁冲突，并点名认证记录")
    void updateZeroRowsIsOptimisticLockConflict() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        StudentVerification approved = submitted(verificationId, accountId)
                .approve(REVIEWER, "学生证信息清晰", T0.plusSeconds(3600), IdentityPolicy.standard());
        StudentVerification revoked = approved.revoke(ACTOR, "毕业离校注销", T0.plusSeconds(7200));
        db.enqueueUpdateCount(0);

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, verificationId.value(),
                () -> repository.update(revoked, approved.version()));
    }

    @Test
    @DisplayName("版本不连续（next != expected + 1）在碰库前拒绝：否则调用方下一轮 CAS 必带错期望")
    void updateRejectsVersionGapBeforeTouchingDatabase() {
        PublicId verificationId = PublicId.random();
        PublicId accountId = PublicId.random();
        StudentVerification approved = submitted(verificationId, accountId)
                .approve(REVIEWER, "学生证信息清晰", T0.plusSeconds(3600), IdentityPolicy.standard());
        StudentVerification revoked = approved.revoke(ACTOR, "毕业离校注销", T0.plusSeconds(7200));

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "版本不连续",
                () -> repository.update(revoked, 1L));
        assertThat(db.statementCount()).as("版本连续性检查发生在语句构造期").isZero();
    }
}
