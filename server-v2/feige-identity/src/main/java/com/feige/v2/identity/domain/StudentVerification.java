package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学生认证记录（一次提交 = 一条不可改写的结论历史）。
 *
 * <p>不变量：
 * <ul>
 *   <li>学号只以 {@link StudentNumberFingerprint}（摘要 + HMAC 索引 + 掩码）存在，原文不出 domain；</li>
 *   <li>任何进入 VERIFIED/REJECTED/REVOKED 的迁移都必须带审核人与原因，缺一个就拒绝迁移；</li>
 *   <li>前置状态按 {@link VerificationStatusTransitions} 校验，且用 {@link #effectiveStatus(Instant)}
 *       而不是"库里的状态"——已过期但批量任务还没跑的记录不得被审核成 VERIFIED；</li>
 *   <li>过期判定一律由调用方注入的 {@code TimeProvider} 当前时刻推导，本聚合不读系统时钟。</li>
 * </ul>
 */
public record StudentVerification(
        PublicId verificationId,
        PublicId accountId,
        long schoolId,
        VerificationStatus status,
        VerificationType verificationType,
        VerificationSource verificationSource,
        StudentNumberFingerprint studentNumber,
        String evidenceRef,
        long policyVersionAtSubmit,
        Instant submittedAt,
        Instant reviewDeadlineAt,
        Instant reviewedAt,
        PublicId reviewerId,
        String reviewReason,
        Instant verifiedAt,
        Instant expiresAt,
        Instant revokedAt,
        PublicId revokedBy,
        String revokeReason,
        long version,
        Material material) {

    public enum Progress { MISSING, UPLOADING, READY, NOT_REQUIRED, LEGACY_UNCONFIRMED, PURGED }

    public record Material(Progress progress, long latestVersion, Long currentVersion, Long reviewedVersion) {
        public boolean ready() {
            return progress == Progress.READY && currentVersion != null && currentVersion == latestVersion;
        }
    }

    public StudentVerification(
        PublicId verificationId,
        PublicId accountId,
        long schoolId,
        VerificationStatus status,
        VerificationType verificationType,
        VerificationSource verificationSource,
        StudentNumberFingerprint studentNumber,
        String evidenceRef,
        long policyVersionAtSubmit,
        Instant submittedAt,
        Instant reviewDeadlineAt,
        Instant reviewedAt,
        PublicId reviewerId,
        String reviewReason,
        Instant verifiedAt,
        Instant expiresAt,
        Instant revokedAt,
        PublicId revokedBy,
        String revokeReason,
        long version) {
        this(verificationId, accountId, schoolId, status, verificationType, verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit, submittedAt, reviewDeadlineAt, reviewedAt, reviewerId, reviewReason, verifiedAt, expiresAt, revokedAt, revokedBy, revokeReason, version,
                new Material(verificationType.requiresUploadedEvidence() ? Progress.LEGACY_UNCONFIRMED : Progress.NOT_REQUIRED, 0L, null, null));
    }

    public StudentVerification withMaterial(Material next) {
        return new StudentVerification(verificationId, accountId, schoolId, status, verificationType,
                verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit, submittedAt, reviewDeadlineAt,
                reviewedAt, reviewerId, reviewReason, verifiedAt, expiresAt, revokedAt, revokedBy, revokeReason,
                version + 1, next);
    }

    public StudentVerification {
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(verificationId, "verificationId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(verificationType, "verificationType");
        Objects.requireNonNull(verificationSource, "verificationSource");
        Objects.requireNonNull(studentNumber, "studentNumber");
        Objects.requireNonNull(submittedAt, "submittedAt");
        if (schoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("认证所属学校非法: " + schoolId);
        }
        if (verificationType.requiresUploadedEvidence() && (evidenceRef == null || evidenceRef.isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("该认证方式必须附证明材料引用");
        }
        if (!verificationType.requiresUploadedEvidence() && evidenceRef != null) {
            throw ErrorCode.VALIDATION_FAILED.of("该认证方式不接受上传材料");
        }
        if (status.verified() && (verifiedAt == null || expiresAt == null || reviewerId == null)) {
            throw new IllegalStateException("VERIFIED 记录必须有 verifiedAt/expiresAt/审核人");
        }
        if (status == VerificationStatus.REVOKED && (revokedBy == null || revokeReason == null)) {
            throw new IllegalStateException("REVOKED 记录必须有撤销操作者与原因");
        }
        if (version < 1) {
            throw new IllegalStateException("StudentVerification version 必须 >= 1");
        }
    }

    public static StudentVerification submit(PublicId verificationId,
                                             PublicId accountId,
                                             long schoolId,
                                             VerificationType type,
                                             VerificationSource source,
                                             StudentNumberFingerprint fingerprint,
                                             String evidenceRef,
                                             long policyVersion,
                                             Instant now,
                                             IdentityPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        DomainGuard.requireState(source.acceptableForNewSubmission(), ErrorCode.VALIDATION_FAILED,
                "历史导入来源不能作为 V2 新提交");
        return new StudentVerification(verificationId, accountId, schoolId, VerificationStatus.PENDING, type, source,
                fingerprint, evidenceRef, policyVersion, Objects.requireNonNull(now, "now"),
                now.plus(policy.pendingReviewWindow()), null, null, null, null, null, null, null, null, 1L,
                new Material(type.requiresUploadedEvidence() ? Progress.MISSING : Progress.NOT_REQUIRED,
                        type.requiresUploadedEvidence() ? 1L : 0L, null, null));
    }

    /**
     * 审核通过。
     *
     * <p>{@code validFor} 由 {@link IdentityPolicy#studentVerificationValidFor()} 决定；管理员可以传入
     * {@code requestedExpiresAt} 把有效期**缩短**到具体日期，但不得超过策略默认上限——否则"随便延一年"
     * 没有审计边界。上限与"必须晚于通过时刻"的裁决在应用服务完成，领域只守住"到期必须晚于生效"。
     */
    public StudentVerification approve(PublicId reviewer, String reason, Instant now, IdentityPolicy policy) {
        return approve(reviewer, reason, now, policy, null);
    }

    public StudentVerification approve(PublicId reviewer, String reason, Instant now, IdentityPolicy policy,
                                       Instant requestedExpiresAt) {
        Objects.requireNonNull(policy, "policy");
        requireReviewerAndReason(reviewer, reason, "通过");
        requireTransition(VerificationStatus.VERIFIED, now, "审核通过");
        Instant verifiedAt = Objects.requireNonNull(now, "now");
        Instant expiresAt = requestedExpiresAt == null
                ? verifiedAt.plus(policy.studentVerificationValidFor()) : requestedExpiresAt;
        if (!expiresAt.isAfter(verifiedAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("认证有效期必须晚于审核通过时刻");
        }
        return new StudentVerification(verificationId, accountId, schoolId, VerificationStatus.VERIFIED,
                verificationType, verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit,
                submittedAt, reviewDeadlineAt, verifiedAt, reviewer, reason.trim(), verifiedAt,
                expiresAt, null, null, null, version + 1, new Material(material.progress(), material.latestVersion(),
                        material.currentVersion(), material.currentVersion()));
    }

    public StudentVerification reject(PublicId reviewer, String reason, Instant now) {
        return reject(reviewer, reason, now, null);
    }

    public StudentVerification reject(PublicId reviewer, String reason, Instant now, Long reviewedEvidenceVersion) {
        requireReviewerAndReason(reviewer, reason, "驳回");
        requireTransition(VerificationStatus.REJECTED, now, "审核驳回");
        return new StudentVerification(verificationId, accountId, schoolId, VerificationStatus.REJECTED,
                verificationType, verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit,
                submittedAt, reviewDeadlineAt, now, reviewer, reason.trim(), null, null, null, null, null,
                version + 1, new Material(material.progress(), material.latestVersion(), material.currentVersion(), reviewedEvidenceVersion));
    }

    public String decisionMaterialSnapshot() {
        return String.join("|", "review1", material.progress().name(), Long.toString(material.latestVersion()),
                String.valueOf(material.currentVersion()), String.valueOf(material.reviewedVersion()));
    }

    /** 申请身份与首次审核字段在撤销、到期和物理清理后仍保留；材料取第一次决定的快照。 */
    public StudentVerification originalDecision(boolean approved, long decidedVersion, String snapshot) {
        if (snapshot == null) throw ErrorCode.CONFLICT.of("审核尚未完成");
        Material original = material;
        if (snapshot.startsWith("review1|")) {
            String[] fields = snapshot.split("\\|");
            original = new Material(Progress.valueOf(fields[1]), Long.parseLong(fields[2]),
                    optionalVersion(fields[3]), optionalVersion(fields[4]));
        } else if (!snapshot.equals(verificationId.value()) || material.progress() == Progress.PURGED) {
            throw ErrorCode.CONFLICT.of("缺少原审核材料快照");
        }
        return new StudentVerification(verificationId, accountId, schoolId,
                approved ? VerificationStatus.VERIFIED : VerificationStatus.REJECTED, verificationType, verificationSource,
                studentNumber, evidenceRef, policyVersionAtSubmit, submittedAt, reviewDeadlineAt, reviewedAt, reviewerId,
                reviewReason, verifiedAt, expiresAt, null, null, null, decidedVersion, original);
    }

    private static Long optionalVersion(String value) {
        return "null".equals(value) ? null : Long.valueOf(value);
    }

    /** 管理员撤销已生效的认证：必须留撤销人与原因，且同样走迁移矩阵。 */
    public StudentVerification revoke(PublicId actorId, String reason, Instant now) {
        requireReviewerAndReason(actorId, reason, "撤销");
        requireTransition(VerificationStatus.REVOKED, now, "撤销认证");
        // 通过时的 verifiedAt/expiresAt 是既成事实，撤销不抹除它们。
        return new StudentVerification(verificationId, accountId, schoolId, VerificationStatus.REVOKED,
                verificationType, verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit,
                submittedAt, reviewDeadlineAt, reviewedAt, reviewerId, reviewReason, verifiedAt, expiresAt,
                now, actorId, reason.trim(), version + 1, material);
    }

    /**
     * 到期（审核超时或认证有效期届满）：由批量任务落库，不带审核人。
     *
     * <p>这里校验的是**库内状态**而不是 {@link #effectiveStatus(Instant)}：到期记录的 effective 状态
     * 已经是 EXPIRED，若用它去查迁移矩阵就会得到 "EXPIRED -> EXPIRED 非法"，任务反而永远写不进事实。
     */
    public StudentVerification expire(Instant now) {
        DomainGuard.requireState(dueForExpiry(now), ErrorCode.CONFLICT, "认证记录尚未到期，不得置为 EXPIRED");
        VerificationStatusTransitions.require(status, VerificationStatus.EXPIRED, "到期处理");
        // verifiedAt/expiresAt 原样保留：PENDING 超时时它们本就是 null，VERIFIED 到期时它们是历史事实。
        return new StudentVerification(verificationId, accountId, schoolId, VerificationStatus.EXPIRED,
                verificationType, verificationSource, studentNumber, evidenceRef, policyVersionAtSubmit,
                submittedAt, reviewDeadlineAt, reviewedAt, reviewerId, reviewReason, verifiedAt, expiresAt,
                null, null, null, version + 1, material);
    }

    /**
     * 结合当前时刻的有效状态：库里的 VERIFIED 一旦过了 {@code expiresAt} 即为 EXPIRED。
     *
     * <p>批量任务只是把这个事实落库并触发缓存失效；读路径必须用本方法，
     * 否则任务延迟几分钟就等于给过期认证放行几分钟。
     */
    public VerificationStatus effectiveStatus(Instant now) {
        Objects.requireNonNull(now, "now");
        return switch (status) {
            case PENDING -> !now.isBefore(reviewDeadlineAt) ? VerificationStatus.EXPIRED : VerificationStatus.PENDING;
            case VERIFIED -> !now.isBefore(expiresAt) ? VerificationStatus.EXPIRED : VerificationStatus.VERIFIED;
            default -> status;
        };
    }

    /** 是否仍占用"一个账号一校一条有效认证"的名额。 */
    public boolean occupiesSlot(Instant now) {
        VerificationStatus effective = effectiveStatus(now);
        return effective == VerificationStatus.PENDING || effective == VerificationStatus.VERIFIED;
    }

    /** 到期任务扫描用：返回需要被落库为 EXPIRED 的到期时刻，未到期返回 {@code null}。 */
    public Instant deadline() {
        return switch (status) {
            case PENDING -> reviewDeadlineAt;
            case VERIFIED -> expiresAt;
            default -> null;
        };
    }

    public boolean dueForExpiry(Instant now) {
        Instant deadline = deadline();
        return deadline != null && !now.isBefore(deadline);
    }

    public boolean verifiedAtSchool(long candidateSchoolId) {
        return schoolId == candidateSchoolId;
    }

    public boolean ownedBy(PublicId candidateAccountId) {
        return accountId.equals(candidateAccountId);
    }

    public String maskedStudentNumber() {
        return studentNumber.maskedValue();
    }

    public Set<VerificationStatus> nextStates(Instant now) {
        return VerificationStatusTransitions.allowedTargets(effectiveStatus(now));
    }

    private void requireTransition(VerificationStatus target, Instant now, String context) {
        VerificationStatusTransitions.require(effectiveStatus(now), target, context);
    }

    private static void requireReviewerAndReason(PublicId reviewer, String reason, String action) {
        DomainGuard.requireNotNull(reviewer, ErrorCode.VALIDATION_FAILED, action + "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, action + "原因");
    }

    @Override
    public String toString() {
        return "StudentVerification{" + verificationId + ", account=" + accountId + ", school=" + schoolId
                + ", status=" + status + ", student=" + studentNumber.maskedValue() + ", v" + version + '}';
    }
}
