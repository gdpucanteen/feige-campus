package com.feige.v2.identity.application;

import java.io.InputStream;
import java.time.Instant;
import java.time.Duration;
import com.feige.v2.identity.domain.StudentVerification.Material;
import com.feige.v2.identity.domain.StudentVerification.Progress;
import com.feige.v2.identity.port.StudentVerificationRepository.Slot;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AuthorizedViewScope;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.EvidenceAccessRule;
import com.feige.v2.identity.domain.EvidenceDescriptor;
import com.feige.v2.identity.domain.EvidenceReader;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.domain.StudentNumber;
import com.feige.v2.identity.domain.StudentNumberFingerprint;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.domain.event.AccessPolicyChanged;
import com.feige.v2.identity.domain.event.StudentVerificationChanged;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.DomainEventPublisher;
import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.SchoolAccessPolicyRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.StudentVerificationRepository;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 学生认证与学校访问策略用例。
 *
 * <p>三组不变量：
 * <ol>
 *   <li>认证归属学校永远取 {@link ActiveTenant#tenantId()}，不接受命令里的学校参数；</li>
 *   <li>任何状态迁移都过 {@link com.feige.v2.identity.domain.VerificationStatusTransitions} 并写审核审计，
 *       已过期/已撤销的记录不得被"补审"成 VERIFIED；</li>
 *   <li>认证状态变化只发 {@code STUDENT_VERIFICATION_CHANGED}，学校策略变化只发
 *       {@code ACCESS_POLICY_CHANGED}；缓存与索引失效由事件驱动，写路径顺手删缓存会在多实例下漏。</li>
 * </ol>
 */
public class StudentVerificationApplicationService {

    private static final String EXPIRY_JOB_ACTOR = "job:student-verification-expiry";

    private final StudentVerificationRepository verifications;
    private final AccountRepository accounts;
    private final SchoolRepository schools;
    private final SchoolAccessPolicyRepository policies;
    private final HmacIndexer hmacIndexer;
    private final VerificationEvidencePort evidence;
    private final AuditTrailPort audit;
    private final IdempotentRequestLog idempotency;
    private final DomainEventPublisher events;
    private final DomainEventFactory envelopes;
    private final AdminMfaService adminMfa;
    private final IdentityPolicy policy;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private static final Duration PREVIEW_TTL = Duration.ofMinutes(3);
    private static final Duration IN_FLIGHT_GRACE = Duration.ofMinutes(10);
    public Instant now() { return time.now(); }
    /**
     * 本实例策略变更后的同步失效钩子：内容侧有按租户的访问策略快照缓存，
     * 事件消费者（同一 JVM 也要走 outbox）之前先把它清掉，避免"改完策略仍按旧策略放行"。
     * 多副本仍由 {@code accessPolicy.changed} 事件逐个副本失效。
     */
    private java.util.function.LongConsumer policyChangeListener = schoolId -> { };

    public void setPolicyChangeListener(java.util.function.LongConsumer listener) {
        this.policyChangeListener = Objects.requireNonNull(listener, "listener");
    }

    public StudentVerificationApplicationService(StudentVerificationRepository verifications,
                                                 AccountRepository accounts,
                                                 SchoolRepository schools,
                                                 SchoolAccessPolicyRepository policies,
                                                 HmacIndexer hmacIndexer,
                                                 VerificationEvidencePort evidence,
                                                 AuditTrailPort audit,
                                                 IdempotentRequestLog idempotency,
                                                 DomainEventPublisher events,
                                                 DomainEventFactory envelopes,
                                                 AdminMfaService adminMfa,
                                                 IdentityPolicy policy,
                                                 TimeProvider time, UnitOfWork unitOfWork) {
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.schools = Objects.requireNonNull(schools, "schools");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.hmacIndexer = Objects.requireNonNull(hmacIndexer, "hmacIndexer");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.envelopes = Objects.requireNonNull(envelopes, "envelopes");
        this.adminMfa = Objects.requireNonNull(adminMfa, "adminMfa");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 提交认证申请。
     *
     * <p>开关未开时直接 {@code STUDENT_VERIFICATION_DISABLED}：让未启用学生认证的学校积累 PENDING 队列，
     * 会在开关打开的瞬间凭空出现一批"待审核"记录。
     */
    public ApplicationReceipt apply(ActiveTenant actor, RequestContext ctx, ApplyCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        long schoolId = actor.tenantId();
        Account account = requireAccount(actor.actorId());
        requireStudentStatus(account);
        StudentNumberFingerprint fingerprint = fingerprint(cmd.studentNumber());
        // 幂等指纹带上 HMAC 索引：只比类型与来源的话，"换个学号重提"会被当成同一次请求而返回首次结果。
        String requestFingerprint = canonicalHash(cmd.fingerprint() + "|student=" + fingerprint.hmacIndex());

        String scopedKey = ctx.hasIdempotencyKey()
                ? ctx.scopedIdempotencyKey(actor.actorId(), "verification.apply." + schoolId) : null;
        ApplicationReceipt previous = replayApplication(scopedKey, requestFingerprint);
        if (previous != null) return previous;

        requirePolicy(schoolId); // 为首次使用认证功能的学校建立默认关闭策略，后续判断使用锁内读值。
        // stage 位于两个短事务之间。两次都先锁校策略、再复查回执，才可给出关闭或占位结论。
        ApplicationReceipt beforeStage = unitOfWork.inTransaction(() ->
                checkApplication(policies.lockForIntake(schoolId), account, fingerprint, scopedKey, requestFingerprint, now));
        if (beforeStage != null) return beforeStage;

        VerificationEvidencePort.StagedEvidence staged = cmd.verificationType().requiresUploadedEvidence()
                ? evidence.stage(account.accountId(), schoolId, cmd.verificationType(), now,
                        policy.evidenceUploadWindow())
                : null;
        return unitOfWork.inTransaction(() -> {
            SchoolAccessPolicy currentPolicy = policies.lockForIntake(schoolId);
            ApplicationReceipt concurrent = checkApplication(currentPolicy, account, fingerprint, scopedKey, requestFingerprint, now);
            if (concurrent != null) return concurrent;
            StudentVerification verification = StudentVerification.submit(envelopes.nextId(), account.accountId(),
                    schoolId, cmd.verificationType(), cmd.verificationSource(), fingerprint,
                    staged == null ? null : staged.evidenceRef(), currentPolicy.policyVersion(), now, policy);
            releaseExpiredOccupants(account.accountId(), schoolId, fingerprint, now, currentPolicy, ctx);
            StudentVerification saved = verifications.insert(verification);
            if (staged != null) insertSlot(saved, staged);
            if (scopedKey != null) idempotency.record(scopedKey, requestFingerprint, saved.verificationId().value(), now);
            audit.allow(actor, "verification.apply", "student_verification", saved.verificationId().value(),
                    cmd.verificationType().name(), now, ctx.traceId());
            publishChange(VerificationStatus.UNVERIFIED, saved, currentPolicy, ctx.traceId());
            return receipt(saved, staged == null ? null : staged.uploadUrl(),
                    staged == null ? null : staged.uploadExpiresAt(), false);
        });
    }

    private ApplicationReceipt checkApplication(SchoolAccessPolicy locked, Account account, StudentNumberFingerprint fingerprint,
                                                String scopedKey, String requestFingerprint, Instant now) {
        ApplicationReceipt replay = replayApplication(scopedKey, requestFingerprint);
        if (replay != null) return replay;
        requireOpenIntake(locked);
        verifications.findOccupyingSlot(account.accountId(), locked.schoolId(), now).ifPresent(existing -> {
            throw ErrorCode.STUDENT_VERIFICATION_DUPLICATE.of("账号在该校已有 " + existing.effectiveStatus(now) + " 的认证记录");
        });
        verifications.findOccupyingHmacIndex(fingerprint.hmacIndex(), locked.schoolId(), account.accountId(), now)
                .ifPresent(conflict -> { throw ErrorCode.STUDENT_NUMBER_CONFLICT.of("该学号已被其他账号在该校绑定"); });
        return null;
    }

    private ApplicationReceipt replayApplication(String scopedKey, String requestFingerprint) {
        if (scopedKey == null) return null;
        IdempotentRequestLog.RecordedResult recorded = idempotency.find(scopedKey).orElse(null);
        if (recorded == null) return null;
        if (!recorded.requestFingerprint().equals(requestFingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键已被不同的认证请求体使用");
        }
        return receipt(requireVerification(PublicId.parse(recorded.resultRef())), null, null, true);
    }

    private void requireOpenIntake(SchoolAccessPolicy current) {
        if (!current.studentVerificationEnabled()) {
            throw ErrorCode.STUDENT_VERIFICATION_DISABLED.of("学校暂停受理新认证申请");
        }
    }

    private void releaseExpiredOccupants(PublicId account, long school, StudentNumberFingerprint number,
                                         Instant now, SchoolAccessPolicy schoolPolicy, RequestContext ctx) {
        for (var previous : verifications.expiredOccupants(school, account, number.hmacIndex(), now)) {
            var expired = verifications.update(previous.expire(now), previous.version());
            scheduleEvidencePurge(expired, now.plus(policy.accountDataRetention()), "到期");
            publishChange(previous.status(), expired, schoolPolicy, ctx.traceId());
            audit.recordSystem(EXPIRY_JOB_ACTOR, school, "verification.expire", "student_verification",
                    expired.verificationId().value(), "认证已到期", now, ctx.traceId(), AuditTrailPort.Outcome.ALLOWED);
        }
    }

    private void insertSlot(StudentVerification target, VerificationEvidencePort.StagedEvidence staged) {
        PublicId evidenceId = envelopes.nextId();
        verifications.insertSlot(new Slot(evidenceId, target.schoolId(), target.verificationId(),
                target.material().latestVersion(), staged.evidenceRef(), "verification-sealed/" + evidenceId.value(),
                "STAGED", staged.uploadExpiresAt(), staged.uploadExpiresAt().plus(IN_FLIGHT_GRACE)));
    }

    private ApplicationReceipt receipt(StudentVerification target, String url, Instant expires, boolean replayed) {
        return new ApplicationReceipt(target.verificationId(), target.effectiveStatus(time.now()), target.reviewDeadlineAt(),
                url, expires, replayed, target.version(), target.material().latestVersion(), target.material().progress());
    }

    /**
     * 管理员手动认证（线下窗口场景）：为从未提交过认证的账号补一条已通过的 {@code OFFLINE_COUNTER}。
     *
     * <p>为什么必须有这条用例：认证的自助通道覆盖不到"学生带着学生证到办公室当面核验"，
     * 而此前管理端只有"审核已有申请"——未认证且没提交过材料的账号在后台无从处置。
     * 这条路径把线下核验落成与自助认证同构的事实：同校、同一份策略版本、同一条学生认证表、
     * 同样受"一人一条生效记录 / 学号唯一"约束，并同样发 {@code STUDENT_VERIFICATION_CHANGED}。
     *
     * <p>门禁顺序与审核一致：校级管理员 → 二次因子 → 目标账号在本校治理范围 → 认证开关 →
     * 学生身份 → 槽位与学号冲突。{@code OFFLINE_COUNTER} 是契约声明的免材料通道，
     * 因此不要求 {@code evidenceRef}；审核人（本管理员）与理由照常进入 {@code reviewedBy/reviewNote}，
     * 事后可撤销、可追责。
     */
    public StudentVerification grant(ActiveTenant admin, RequestContext ctx, GrantCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        DomainGuard.requireState(admin.role().schoolAdministrator(), ErrorCode.ACCESS_DENIED,
                "当前角色无手动认证权限");
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.STUDENT_VERIFICATION_GRANT, cmd.otpCode());
        Account target = requireAccount(cmd.accountId());
        long schoolId = target.tenantId();
        requireViewScope(admin, schoolId, "手动认证");
        SchoolAccessPolicy currentPolicy = requirePolicy(schoolId);
        if (!currentPolicy.studentVerificationEnabled()) {
            throw ErrorCode.STUDENT_VERIFICATION_DISABLED.of("学校 " + schoolId + " 未开启学生认证");
        }
        requireStudentStatus(target);
        StudentNumberFingerprint fingerprint = fingerprint(cmd.studentNumber());
        verifications.findOccupyingSlot(target.accountId(), schoolId, now).ifPresent(existing -> {
            throw ErrorCode.STUDENT_VERIFICATION_DUPLICATE.of(
                    "账号在该校已有 " + existing.effectiveStatus(now) + " 的认证记录");
        });
        verifications.findOccupyingHmacIndex(fingerprint.hmacIndex(), schoolId, target.accountId(), now)
                .ifPresent(conflict -> {
                    throw ErrorCode.STUDENT_NUMBER_CONFLICT.of("该学号已被其他账号在该校绑定");
                });

        return unitOfWork.inTransaction(() -> {
            SchoolAccessPolicy locked = policies.lockForIntake(schoolId);
            requireOpenIntake(locked);
            StudentVerification pending = StudentVerification.submit(envelopes.nextId(), target.accountId(),
                    schoolId, VerificationType.OFFLINE_COUNTER, VerificationSource.MANUAL_REVIEW, fingerprint,
                    null, locked.policyVersion(), now, policy);
            releaseExpiredOccupants(target.accountId(), schoolId, fingerprint, now, locked, ctx);
            StudentVerification inserted = verifications.insert(pending);
            Instant expiresAt = boundedExpiry(cmd.expiresAt(), now, policy);
            StudentVerification approved = inserted.approve(admin.actorId(), cmd.reason(), now, policy, expiresAt);
            return finish(inserted, approved, admin, locked, ctx, "verification.grant", cmd.reason(),
                    "有效期至 " + approved.expiresAt());
        });
    }

    /**
     * 审核（通过或驳回）。
     *
     * <p>门禁顺序：管理员 → 二次因子 → 同校（平台管理员可跨校）→ 版本前置检查 → 状态迁移。
     * 版本参数 {@code expectedVersion} 让"两个人同时点通过"里后提交者收到冲突而不是静默覆盖。
     */
    public StudentVerification review(ActiveTenant reviewer, RequestContext ctx, ReviewCommand cmd) {
        return review(reviewer, ctx, cmd, ignored -> {});
    }

    public StudentVerification review(ActiveTenant reviewer, RequestContext ctx, ReviewCommand cmd,
                                      java.util.function.Consumer<StudentVerification> recordOperation) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        DomainGuard.requireState(reviewer.role().canReviewVerification(), ErrorCode.ACCESS_DENIED,
                "当前角色无审核权限");
        var existing = requireVerification(cmd.verificationId());
        requireReviewScope(reviewer, existing, "审核");
        String key = ctx.hasIdempotencyKey() ? ctx.scopedIdempotencyKey(reviewer.actorId(),
                "verification.review." + reviewer.tenantId()) : null;
        String fingerprint = canonicalHash(cmd.verificationId().value() + "|" + cmd.expectedVersion() + "|"
                + cmd.expectedEvidenceVersion() + "|" + cmd.decision() + "|" + cmd.reason() + "|" + cmd.expiresAt()
                + "|" + cmd.reviewEvidenceToken());
        ReviewResult result = unitOfWork.inTransaction(() -> {
            if (key != null && !idempotency.tryReserve(key, fingerprint, now)) {
                var replay = idempotency.find(key);
                if (replay.isPresent()) {
                    if (!fingerprint.equals(replay.get().requestFingerprint())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("审核请求已变化");
                    return new ReviewResult(requireVerification(cmd.verificationId()).originalDecision(
                            cmd.decision() == ReviewDecision.APPROVE, cmd.expectedVersion() + 1, replay.get().resultRef()), null);
                }
                throw ErrorCode.CONFLICT.of("审核命令正在提交");
            }
            try {
                adminMfa.requireSecondFactor(reviewer, ctx, HighRiskAction.STUDENT_VERIFICATION_REVIEW, cmd.otpCode());
            } catch (com.feige.v2.kernel.error.V2Exception denied) {
                if (denied.errorCode() != ErrorCode.AUTH_MFA_REQUIRED && denied.errorCode() != ErrorCode.AUTH_MFA_INVALID) {
                    throw denied;
                }
                // 在决定写入前提交失败预算与拒绝审计，并释放本次临时占位。提交之后再返回领域错误。
                if (key != null) idempotency.abandon(key);
                return new ReviewResult(null, denied);
            }
            StudentVerification target = requireVerification(cmd.verificationId());
            requireReviewScope(reviewer, target, "审核");
            SchoolAccessPolicy currentPolicy = requirePolicy(target.schoolId());
            requireExpectedVersion(target.version(), cmd.expectedVersion());
            if (cmd.decision() == ReviewDecision.APPROVE || cmd.expectedEvidenceVersion() != null || cmd.reviewEvidenceToken() != null) {
                requirePreview(reviewer, target, cmd);
            }
            StudentVerification decided = cmd.decision() == ReviewDecision.APPROVE
                    ? target.approve(reviewer.actorId(), cmd.reason(), now, policy,
                            boundedExpiry(cmd.expiresAt(), now, policy))
                    : target.reject(reviewer.actorId(), cmd.reason(), now, cmd.expectedEvidenceVersion());
            StudentVerification saved = finish(target, decided, reviewer, currentPolicy, ctx,
                    cmd.decision() == ReviewDecision.APPROVE ? "verification.approve" : "verification.reject",
                    cmd.reason(), cmd.decision() == ReviewDecision.APPROVE ? "有效期至 " + decided.expiresAt() : null);
            recordOperation.accept(saved);
            if (key != null) idempotency.complete(key, fingerprint, saved.decisionMaterialSnapshot(), now);
            if (cmd.decision() == ReviewDecision.REJECT) {
                // 驳回材料按保留期排程清除；立即物理删除会断掉申诉与申诉期复核的证据链。
                scheduleEvidencePurge(saved, now.plus(policy.accountDataRetention()), "认证被驳回");
            }
            return new ReviewResult(saved, null);
        });
        if (result.denial() != null) throw result.denial();
        return result.decision();
    }

    private record ReviewResult(StudentVerification decision, com.feige.v2.kernel.error.V2Exception denial) {}

    /** 撤销已生效的认证：影响面比驳回更大（内容可能已按认证身份发布），因此单独的高风险动作。 */
    public StudentVerification revoke(ActiveTenant admin, RequestContext ctx, RevokeCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        // 撤销认证与审核通过同档（契约 adminRevokeVerification 只给 SCHOOL_ADMIN/PLATFORM_ADMIN）。
        // 原先只有 requireSecondFactor 那道 isAdmin()——那是 administrative() 的四角色并集，
        // 内容版主拿到 MFA 也能撤销任意学生的认证。
        DomainGuard.requireState(admin.role().schoolAdministrator(), ErrorCode.ACCESS_DENIED,
                "当前角色无撤销认证权限");
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.STUDENT_VERIFICATION_REVOKE, cmd.otpCode());
        return unitOfWork.inTransaction(() -> {
        StudentVerification target = requireVerification(cmd.verificationId());
        requireReviewScope(admin, target, "撤销认证");
        SchoolAccessPolicy currentPolicy = requirePolicy(target.schoolId());
        requireExpectedVersion(target.version(), cmd.expectedVersion());
        StudentVerification revoked = target.revoke(admin.actorId(), cmd.reason(), now);
        StudentVerification saved = finish(target, revoked, admin, currentPolicy, ctx, "verification.revoke",
                cmd.reason(), null);
        scheduleEvidencePurge(saved, now.plus(policy.accountDataRetention()), "认证被撤销");
        return saved;
        });
    }

    /**
     * 到期批处理：把"库里还写着 VERIFIED/PENDING 但其实已过期"的记录落成 EXPIRED。
     *
     * <p>读路径始终用 {@link StudentVerification#effectiveStatus(Instant)}，所以任务延迟只影响审计外观，
     * 不会放行已过期的认证。并发实例已处理过的记录按 CAS 冲突跳过，留给下一轮。
     */
    public CursorPage<StudentVerification> expireDueVerifications(RequestContext ctx, int limit) {
        Instant now = time.now();
        DomainGuard.requireState(limit > 0 && limit <= 500, ErrorCode.VALIDATION_FAILED, "批量到期条数");
        List<StudentVerification> due = verifications.findDueForExpiry(now, null, limit);
        List<StudentVerification> expired = new ArrayList<>();
        int skipped = 0;
        for (StudentVerification candidate : due) {
            try {
                StudentVerification next = unitOfWork.inTransaction(() -> {
                    var saved = verifications.update(candidate.expire(now), candidate.version());
                    scheduleEvidencePurge(saved, now.plus(policy.accountDataRetention()), "到期");
                    publishChange(candidate.status(), saved, requirePolicy(saved.schoolId()), ctx.traceId());
                    return saved;
                });
                expired.add(next);
            } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                if (conflict.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                    throw conflict;
                }
                skipped++;
            }
        }
        audit.recordSystem(EXPIRY_JOB_ACTOR, 0L, "verification.expire", "student_verification",
                String.valueOf(expired.size()), "到期 " + expired.size() + " 条，跳过并发处理 " + skipped + " 条",
                now, ctx.traceId(), AuditTrailPort.Outcome.ALLOWED);
        String nextCursor = due.size() < limit ? null : due.get(due.size() - 1).verificationId().value();
        return CursorPage.of(expired, nextCursor);
    }

    /**
     * 变更学校访问策略：每次变更递增 {@code policyVersion} 并发事件。
     *
     * <p>{@code studentVerificationEnabled=false} 只暂停新申请受理，不覆写已存的 {@code mode}
     * （见 {@link SchoolAccessPolicy#effectiveMode()}）：既有认证和帖子阅读规则各自继续生效。
     */
    public SchoolAccessPolicy changePolicy(ActiveTenant admin, RequestContext ctx, ChangePolicyCommand cmd) {
        return changePolicy(admin,ctx,cmd, ignored -> {});
    }

    public SchoolAccessPolicy changePolicy(ActiveTenant admin, RequestContext ctx, ChangePolicyCommand cmd,
            java.util.function.Consumer<SchoolAccessPolicy> recordOperation) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = time.now();
        // 改的是整所学校的准入策略，权限档与审核认证同档（契约 adminUpdateSchoolAccessPolicy）。
        // 先判角色再判参数：否则越权调用者能靠报文字段的对错探出服务端校验规则。
        DomainGuard.requireState(admin.role().schoolAdministrator(), ErrorCode.ACCESS_DENIED,
                "当前角色无改准入策略权限");
        DomainGuard.requireText(cmd.reason(), ErrorCode.VALIDATION_FAILED, "策略变更原因");
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCESS_POLICY_CHANGE, cmd.otpCode());
        admin.requireSameTenant(cmd.schoolId());
        School school = requireSchool(cmd.schoolId());
        school.requireAcceptsWrites();
        return unitOfWork.inTransaction(() -> {
            SchoolAccessPolicy before = requirePolicy(cmd.schoolId());
            requireExpectedVersion(before.policyVersion(), cmd.expectedVersion());
            boolean intake = cmd.studentVerificationEnabled() == null ? before.studentVerificationEnabled()
                    : cmd.studentVerificationEnabled();
            SchoolAccessPolicy after = policies.update(
                    before.change(admin.actorId(), cmd.mode(), intake, cmd.reason(), now), cmd.expectedVersion());
            unitOfWork.afterCommit(() -> policyChangeListener.accept(after.schoolId()));
            audit.allow(admin, "policy.change", "school_access_policy", String.valueOf(after.schoolId()),
                    before.effectiveMode() + " -> " + after.effectiveMode() + " v" + before.policyVersion() + "->v"
                            + after.policyVersion() + "：" + cmd.reason(), now, ctx.traceId());
            publishPolicyChange(after, admin.actorId(), ctx.traceId());
            recordOperation.accept(after);
            return after;
        });
    }

    /** 管理端审核队列（游标翻页）。 */
    public CursorPage<StudentVerification> reviewQueue(ActiveTenant reviewer, RequestContext ctx,
                                                       ReviewQueueQuery query) {
        Instant now = time.now();
        DomainGuard.requireState(reviewer.role().canReviewVerification(), ErrorCode.ACCESS_DENIED,
                "当前角色无审核权限");
        long schoolId = query.schoolId() == null ? reviewer.tenantId() : query.schoolId();
        requireViewScope(reviewer, schoolId, "审核队列");
        CursorPage<StudentVerification> page = verifications.listForReview(schoolId, query.status(),
                query.cursor(), query.limit(), query.progress());
        audit.allow(reviewer, "verification.queue", "school", String.valueOf(schoolId),
                "读取 " + query.status() + " 队列 " + page.size() + " 条（" + now + "）", now, ctx.traceId());
        return page;
    }

    /**
     * 本人视角的认证历史（{@code GET /api/v2/verifications}）。
     *
     * <p>两个谓词一律取自令牌上下文：账号是 {@code actor.actorId()}、学校是 {@code actor.tenantId()}。
     * 请求体/查询参数里不接受 accountId 或 schoolId——那是"用别人的学号翻别人的认证记录"唯一的入口，
     * 而它并不带来任何能力（看别人是审核队列的活儿，走 {@code /admin/verifications}）。
     *
     * <p>游标是记录 ID 的排它下界（UUIDv7 时间有序，见 {@link PublicId#compare}）：
     * 单账号在单校的行数是个位数，所以按 ID 排序后在进程内切片，而不是给 {@code student_verification}
     * 再加一条按账号的索引——迁移代价换不来读取收益。
     */
    public CursorPage<StudentVerification> historyFor(ActiveTenant actor, RequestContext ctx,
                                                      VerificationStatus status, String cursor, int limit) {
        Instant now = time.now();
        int pageSize = Math.max(1, Math.min(limit, 100));
        PublicId after = cursor == null || cursor.isBlank() ? null : PublicId.parse(cursor);
        List<StudentVerification> owned = verifications.findByAccountAndSchool(actor.actorId(), actor.tenantId())
                .stream()
                .sorted((left, right) -> PublicId.compare(left.verificationId(), right.verificationId()))
                .filter(verification -> status == null || verification.effectiveStatus(now) == status)
                .filter(verification -> after == null || PublicId.compare(verification.verificationId(), after) > 0)
                .toList();
        boolean hasMore = owned.size() > pageSize;
        List<StudentVerification> page = hasMore ? owned.subList(0, pageSize) : owned;
        audit.allow(actor, "verification.history", "account", actor.actorId().value(),
                "读取本人认证记录 " + page.size() + " 条（状态过滤 " + status + "）", now, ctx.traceId());
        return CursorPage.of(page, hasMore ? page.get(page.size() - 1).verificationId().value() : null);
    }

    /** 当前生效的那条认证（{@code GET /api/v2/verifications/me}）；从未提交过时为空，由交付层回 UNVERIFIED 占位。 */
    public Optional<StudentVerification> latestFor(ActiveTenant actor) {
        return verifications.findLatestForAccount(actor.actorId(), actor.tenantId(), time.now());
    }

    /**
     * 管理端治理读：目标账号在指定校的最近一条认证（只暴露掩码学号，不返回原文）。
     *
     * <p>调用方必须是管理员且目标校在治理范围内（平台管理员按 PLATFORM_SCOPE 跨校）。
     * 本方法自身不写审计——揭示动作由调用方（审核台的 reveal 端点）统一落一条
     * {@code CONTENT_AUTHOR_REVEAL} 操作审计，避免同一动作两行互相稀释。
     */
    public Optional<StudentVerification> adminLatestFor(ActiveTenant admin, PublicId targetAccountId,
                                                        long targetSchoolId) {
        DomainGuard.requireState(admin.isAdmin(), ErrorCode.ACCESS_DENIED, "仅管理员可读取他人认证记录");
        DomainGuard.requireState(admin.viewScopeAllowed(targetSchoolId), ErrorCode.TENANT_MISMATCH,
                "目标账号不在当前治理范围内");
        return verifications.findLatestForAccount(targetAccountId, targetSchoolId, time.now());
    }

    public record Preview(String url, Instant expiresAt, long applicationVersion, long evidenceVersion, String reviewEvidenceToken) {
        @Override public String toString() { return "Preview{evidenceVersion=" + evidenceVersion + "}"; }
    }

    public Optional<Preview> openEvidence(ActiveTenant reader, RequestContext ctx, EvidenceQueryCommand cmd) {
        Instant now = time.now();
        StudentVerification target = requireVerification(cmd.verificationId());
        var descriptor = new EvidenceDescriptor("private", target.accountId(), target.schoolId(), target.effectiveStatus(now), true);
        if (reader.tenantId() != target.schoolId() || !"ADMIN_REVIEW".equals(cmd.purpose())
                || !EvidenceAccessRule.mayRead(EvidenceReader.of(reader, cmd.purpose()), descriptor)) {
            audit.deny(reader, "verification.evidence.read", "student_verification", target.verificationId().value(),
                    "证据 ACL 拒绝", now, ctx.traceId());
            return Optional.empty();
        }
        requireReady(target, cmd.evidenceVersion());
        Slot slot = currentSlot(target);
        if (!"CONFIRMED".equals(slot.status())) throw ErrorCode.CONFLICT.of("材料已清理或尚未确认");
        var signed = evidence.signForRead(slot.sealedKey(), now, PREVIEW_TTL);
        audit.allow(reader, "verification.evidence.read", "student_verification", target.verificationId().value(),
                "ADMIN_REVIEW v" + slot.version(), now, ctx.traceId());
        long until = signed.expiresAt().getEpochSecond();
        return Optional.of(new Preview(signed.url(), signed.expiresAt(), target.version(), slot.version(),
                until + "." + signature(reader, target, until)));
    }

    private static String canonicalHash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String signature(ActiveTenant reviewer, StudentVerification target, long until) {
        return hmacIndexer.index("verification/ADMIN_REVIEW|" + reviewer.tenantId() + "|" + reviewer.actorId().value()
                + "|" + target.verificationId().value() + "|" + target.version() + "|" + target.material().latestVersion()
                + "|" + until);
    }

    private static void requireReady(StudentVerification target, Long version) {
        if (!target.material().ready() || version == null || version != target.material().latestVersion()) {
            throw ErrorCode.CONFLICT.of("请查看最新已确认的材料版本");
        }
    }

    private void requirePreview(ActiveTenant reviewer, StudentVerification target, ReviewCommand cmd) {
        requireReady(target, cmd.expectedEvidenceVersion());
        String token = cmd.reviewEvidenceToken();
        if (reviewer.tenantId() != target.schoolId() || token == null || token.length() > 256) {
            throw ErrorCode.ACCESS_DENIED.of("请重新查看材料");
        }
        int split = token.indexOf('.');
        if (split < 1) throw ErrorCode.ACCESS_DENIED.of("预览回执无效");
        long until;
        try { until = Long.parseLong(token.substring(0, split)); }
        catch (NumberFormatException malformed) { throw ErrorCode.ACCESS_DENIED.of("预览回执无效"); }
        if (until <= time.now().getEpochSecond() || !java.security.MessageDigest.isEqual(
                signature(reviewer, target, until).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.substring(split + 1).getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw ErrorCode.ACCESS_DENIED.of("预览回执已失效");
        }
    }

    private Slot currentSlot(StudentVerification target) {
        return verifications.slot(target.schoolId(), target.verificationId(), target.material().latestVersion())
                .orElseThrow(() -> ErrorCode.CONFLICT.of("材料版本不存在"));
    }

    private StudentVerification ownedPending(ActiveTenant actor, PublicId id) {
        StudentVerification target = requireVerification(id);
        if (!target.ownedBy(actor.actorId()) || target.schoolId() != actor.tenantId()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("学生认证记录不存在");
        }
        if (target.effectiveStatus(time.now()) != VerificationStatus.PENDING || !target.verificationType().requiresUploadedEvidence()) {
            throw ErrorCode.CONFLICT.of("当前申请不能上传材料");
        }
        return target;
    }

    public ApplicationReceipt reissueEvidenceUpload(ActiveTenant actor, RequestContext ctx, PublicId id,
                                                      long expectedVersion, Long resumeEvidenceVersion) {
        Instant now = time.now();
        StudentVerification target = ownedPending(actor, id);
        String fingerprint = canonicalHash(id.value() + "|" + expectedVersion + "|" + resumeEvidenceVersion);
        String key = ctx.hasIdempotencyKey() ? ctx.scopedIdempotencyKey(actor.actorId(), "verification.upload." + actor.tenantId()) : null;
        if (key != null) {
            var prior = idempotency.find(key);
            if (prior.isPresent()) {
                if (!fingerprint.equals(prior.get().requestFingerprint())) throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("上传意图已变化");
                requireExpectedVersion(target.material().latestVersion(), Long.parseLong(prior.get().resultRef()));
                return resumeSlot(actor, target, currentSlot(target));
            }
        }
        requireExpectedVersion(target.version(), expectedVersion);
        if (resumeEvidenceVersion != null) {
            requireExpectedVersion(target.material().latestVersion(), resumeEvidenceVersion);
            Slot slot = currentSlot(target);
            if (!("PURGED".equals(slot.status()) || "PURGING".equals(slot.status()))) {
                return resumeSlot(actor, target, slot);
            }
            // 已认领清理的旧槽不能续签。与普通换版共用下方申请 CAS，避免覆盖另一设备的新版本。
        }
        var staged = evidence.stage(actor.actorId(), target.schoolId(), target.verificationType(), now, policy.evidenceUploadWindow());
        return unitOfWork.inTransaction(() -> {
            long nextNumber = target.material().latestVersion() + 1;
            var next = verifications.update(target.withMaterial(new Material(Progress.UPLOADING, nextNumber,
                    target.material().currentVersion(), null)), expectedVersion);
            verifications.schedulePurge(target.schoolId(), id, now.plus(policy.accountDataRetention()));
            insertSlot(next, staged);
            if (key != null) idempotency.record(key, fingerprint, String.valueOf(nextNumber), now);
            audit.allow(actor, "verification.evidence.replace", "student_verification", id.value(), "v" + nextNumber, now, ctx.traceId());
            return receipt(next, staged.uploadUrl(), staged.uploadExpiresAt(), false);
        });
    }

    private ApplicationReceipt resumeSlot(ActiveTenant actor, StudentVerification target, Slot slot) {
        if (!"STAGED".equals(slot.status())) throw ErrorCode.CONFLICT.of("请新建上传版本");
        var url = evidence.reissueUpload(slot.stagingKey(), actor.actorId(), time.now(), policy.evidenceUploadWindow());
        verifications.renewSlot(slot, url.expiresAt(), url.expiresAt().plus(IN_FLIGHT_GRACE));
        return receipt(target, url.url(), url.expiresAt(), false);
    }

    public StudentVerification confirmEvidence(ActiveTenant actor, RequestContext ctx, PublicId id, long evidenceVersion, long expectedVersion) {
        StudentVerification before = ownedPending(actor, id);
        requireExpectedVersion(before.material().latestVersion(), evidenceVersion);
        if (before.material().ready()) return before;
        requireExpectedVersion(before.version(), expectedVersion);
        Slot slot = currentSlot(before);
        if (!"STAGED".equals(slot.status())) throw ErrorCode.CONFLICT.of("材料槽已过期");
        var frozen = evidence.freeze(slot.stagingKey(), slot.sealedKey(), time.now());
        return unitOfWork.inTransaction(() -> {
            StudentVerification target = ownedPending(actor, id);
            requireExpectedVersion(target.material().latestVersion(), evidenceVersion);
            if (target.material().ready()) return target;
            requireExpectedVersion(target.version(), expectedVersion);
            var saved = verifications.update(target.withMaterial(new Material(Progress.READY, evidenceVersion, evidenceVersion, null)), expectedVersion);
            verifications.confirmSlot(slot, frozen);
            audit.allow(actor, "verification.evidence.confirm", "student_verification", id.value(), "v" + evidenceVersion, time.now(), ctx.traceId());
            return saved;
        });
    }

    public int reclaimEvidence(int limit) {
        int deleted = 0;
        for (Slot slot : verifications.dueSlots(time.now(), limit)) {
            if (!verifications.claimPurge(slot, time.now())) continue;
            try {
                evidence.purge(slot.stagingKey());
                if (slot.sealedKey() != null) evidence.purge(slot.sealedKey());
                verifications.completePurge(slot);
                deleted++;
            } catch (RuntimeException failed) {
                verifications.retryPurge(slot, time.now().plusSeconds(300));
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "认证材料清除失败，已安排重试");
            }
        }
        return deleted;
    }

    /** 同源代理写入上限：证据照片远小于此；设上限只为挡住把整段请求内存吃满的异常请求。 */
    public static final int MAX_PROXIED_EVIDENCE_BYTES = 20 * 1024 * 1024;

    /** 同源代理写入的流式入口：按上限封顶后再进堆（CT-D2，与媒体代理上传同一防线）。 */
    public void storeProxiedEvidence(ActiveTenant actor, RequestContext ctx, PublicId verificationId,
                                     long evidenceVersion, InputStream payload) {
        Objects.requireNonNull(payload, "payload");
        // 封顶读内联在 identity（JDK 直实现）：identity→platform 是依赖环不可引；
        // 与 platform/media 的 readCapped 同语义（读满上限即抛），后续下沉 kernel 时统一。
        storeProxiedEvidence(actor, ctx, verificationId, evidenceVersion,
                readCappedEvidence(payload, MAX_PROXIED_EVIDENCE_BYTES));
    }

    /** 读满 {@code limit} 字节即抛，防异常请求吃满内存（与 platform/media readCapped 同语义）。 */
    private static byte[] readCappedEvidence(InputStream payload, long limit) {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = payload.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw ErrorCode.VALIDATION_FAILED.of("上传体超过 " + limit + " 字节上限");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (java.io.IOException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("读取上传流失败: " + ex.getMessage());
        }
    }

    /**
     * 同源代理写入（H5）：把客户端字节写进本人 PENDING 认证的既有材料槽。
     *
     * <p>守卫与 {@link #reissueEvidenceUpload} 完全一致（先归属后状态），不放大任何写入口径：
     * 非本人/非本校 → 404（不泄存在性）；非 PENDING → 409；无材料槽 → 409。写入等价于对预签名
     * 地址的直传 PUT（补传覆盖同一 key）。动作落审计。
     */
    public void storeProxiedEvidence(ActiveTenant actor, RequestContext ctx, PublicId verificationId,
                                     long evidenceVersion, byte[] payload) {
        Objects.requireNonNull(actor, "actor");
        if (payload == null || payload.length == 0) {
            throw ErrorCode.VALIDATION_FAILED.of("材料内容为空");
        }
        if (payload.length > MAX_PROXIED_EVIDENCE_BYTES) {
            throw ErrorCode.VALIDATION_FAILED.of("材料超过 " + (MAX_PROXIED_EVIDENCE_BYTES / (1024 * 1024))
                    + "MB 上限");
        }
        Instant now = time.now();
        StudentVerification target = requireVerification(verificationId);
        if (!target.ownedBy(actor.actorId()) || target.schoolId() != actor.tenantId()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("学生认证记录不存在");
        }
        VerificationStatus effective = target.effectiveStatus(now);
        if (effective != VerificationStatus.PENDING) {
            throw ErrorCode.CONFLICT.of("认证记录当前状态为 " + effective + "，只有待审核（PENDING）的认证可以补传材料");
        }
        if (target.evidenceRef() == null) {
            throw ErrorCode.CONFLICT.of("该认证类型不携带上传材料，没有可写入的材料槽");
        }
        requireExpectedVersion(target.material().latestVersion(), evidenceVersion);
        Slot slot = currentSlot(target);
        if (!"STAGED".equals(slot.status()) || !time.now().isBefore(slot.uploadExpiresAt())) {
            throw ErrorCode.CONFLICT.of("请重新获取上传位");
        }
        evidence.putBytes(slot.stagingKey(), payload);
        audit.allow(actor, "verification.evidence.proxy-upload", "student_verification",
                target.verificationId().value(), target.verificationType().name(), now, ctx.traceId());
    }

    /** 咨询对方的当前本校认证，校级阅读规则由同一页的读者快照承接。 */
    public boolean verifiedAtSchool(PublicId accountId, long schoolId) {
        Instant now = time.now();
        return verifications.findLatestForAccount(accountId, schoolId, now)
                .map(latest -> latest.effectiveStatus(now).verified()).orElse(false);
    }

    /** 认证状态快照：内容/搜索上下文按此组装 {@code ViewerAccess}，不读认证记录本身。 */
    public VerificationSnapshot snapshotFor(PublicId accountId, long schoolId) {
        Instant now = time.now();
        SchoolAccessPolicy currentPolicy = requirePolicy(schoolId);
        StudentVerification latest = verifications.findLatestForAccount(accountId, schoolId, now).orElse(null);
        VerificationStatus status = latest == null ? VerificationStatus.UNVERIFIED : latest.effectiveStatus(now);
        Long verificationSchoolId = status.verified() ? schoolId : null;
        return new VerificationSnapshot(accountId, schoolId, status, verificationSchoolId,
                currentPolicy.effectiveMode(), currentPolicy.policyVersion(),
                latest == null ? null : latest.verificationId());
    }

    /**
     * 本人视角的档案读，是契约 {@code GET /api/v2/auth/me} 的唯一实现处。
     *
     * <p>为什么放在本服务：{@code IdentityApplicationService} 要凑齐"学校名 + 认证状态"就得新增
     * StudentVerificationRepository 依赖，而本服务已经握着 accounts/schools/policies/verifications。
     *
     * <p>角色与跨校只读标记一律取自 {@link ActiveTenant}（令牌里已判定的事实），这里绝不回头再查
     * membership——否则同一请求里会出现"令牌说 A、库里说 B"两个真源。
     */
    public CurrentProfile currentProfile(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        Account account = accounts.findById(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
        account.requireActive(time.now());
        School school = schools.findBySchoolId(actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + actor.tenantId() + " 不存在"));
        VerificationSnapshot snapshot = snapshotFor(actor.actorId(), actor.tenantId());
        return new CurrentProfile(actor.actorId().value(), account.displayName(), actor.role().name(),
                snapshot.status().name(), String.valueOf(actor.tenantId()), school.name(),
                actor.tenantVersion(),
                actor.isPlatformAdmin() && actor.viewScope().contains(ActiveTenant.PLATFORM_SCOPE),
                account.createdAt(),
                // 禁言到期时刻（未禁言/已到期为 null 或过去时刻，客户端自行判定）；
                // 封禁账号在 requireActive() 已拒绝，/me 不会返回 BANNED 态。
                account.mutedUntil());
    }

    /**
     * 响应体字段与契约 {@code CurrentUser} 一一对应；不含手机号与头像，
     * 因为账号聚合并不持有它们——与其在出口处编一个字段，不如等真正的资料域落地。
     */
    public record CurrentProfile(String userId,
                                 String nickname,
                                 String role,
                                 String verification,
                                 String tenantId,
                                 String tenantName,
                                 long tenantVersion,
                                 boolean crossTenantReadOnly,
                                 java.time.Instant memberSince,
                                 java.time.Instant mutedUntil) {

        @Override
        public String toString() {
            return "CurrentProfile{" + userId + ", tenant=" + tenantId + ", role=" + role
                    + ", verification=" + verification + '}';
        }
    }

    SchoolAccessPolicy requireWritablePolicy(long schoolId) {
        requireSchool(schoolId).requireAcceptsWrites();
        return requirePolicy(schoolId);
    }

    void workflowPublished(long schoolId, PublicId actor, String traceId) {
        publishPolicyChange(requirePolicy(schoolId), actor, traceId);
        unitOfWork.afterCommit(() -> policyChangeListener.accept(schoolId));
    }

    public SchoolAccessPolicy requirePolicy(long schoolId) {
        Instant now = time.now();
        return policies.findBySchoolId(schoolId).orElseGet(() -> {
            // 缺策略时落一条 OFF：让"没配过"与"配成 OFF"在数据上等价，避免两条不同的默认路径。
            SchoolAccessPolicy initial = SchoolAccessPolicy.initial(schoolId, now);
            try {
                return policies.insert(initial);
            } catch (RuntimeException concurrent) {
                return policies.findBySchoolId(schoolId).orElseThrow(() -> concurrent);
            }
        });
    }

    private StudentVerification finish(StudentVerification before, StudentVerification after, ActiveTenant actor,
                                       SchoolAccessPolicy currentPolicy, RequestContext ctx,
                                       String action, String reason, String auditDetail) {
        StudentVerification saved = verifications.update(after, before.version());
        audit.allow(actor, action, "student_verification", saved.verificationId().value(),
                reason + (auditDetail == null ? "" : "；" + auditDetail)
                        + "（学号 " + saved.maskedStudentNumber() + "）", time.now(), ctx.traceId());
        publishChange(before.effectiveStatus(time.now()), saved, currentPolicy, ctx.traceId());
        return saved;
    }

    /**
     * 管理员指定的认证有效期只能落在 {@code (now, now + 默认有效期 + 1 天]} 内。
     *
     * <p>上限取默认有效期而不是"随便填"：认证有效期是准入闸门，延长必须改学校策略，
     * 不能由单个审核人在一次审核里绕过。{@code +1 天}只吸收"日期选择器按 UTC 日末落库"
     * 带来的不足一天误差，不构成延长。
     */
    private static Instant boundedExpiry(Instant requested, Instant now, IdentityPolicy policy) {
        if (requested == null) {
            return null;
        }
        if (!requested.isAfter(now)) {
            throw ErrorCode.VALIDATION_FAILED.of("认证有效期必须晚于当前时刻（请求值 " + requested + "）");
        }
        Instant upperBound = now.plus(policy.studentVerificationValidFor()).plus(java.time.Duration.ofDays(1));
        if (requested.isAfter(upperBound)) {
            throw ErrorCode.VALIDATION_FAILED.of("认证有效期不得超过学校默认有效期（最晚 " + upperBound + "）");
        }
        return requested;
    }

    private void publishChange(VerificationStatus previous, StudentVerification after, SchoolAccessPolicy currentPolicy,
                               String traceId) {
        StudentVerificationChanged payload = new StudentVerificationChanged(after.verificationId().value(),
                after.accountId().value(),
                after.schoolId(), previous, after.status(), time.now(), currentPolicy.policyVersion());
        events.publish(envelopes.create(EventKind.STUDENT_VERIFICATION_CHANGED, after.verificationId().value(),
                after.schoolId(), traceId, payload));
        // 刻意<b>不</b>重发 ACCESS_POLICY_CHANGED（论坛审查 2026-10-01 P1-N2）：单个读者的认证
        // 变化曾经以"policyVersion 保持原值"复用全校广播，而消费侧按 policyVersion-1 推导旧版本，
        // 会驱动整校搜索重算 + 作废全校分享令牌，缓存失效还打在与现网 key 不同的版本代数上（空转）。
        // 读者可见性由缓存 key 自身的 viewerVerificationClass 维度 + 5 分钟 TTL 收敛；
        // 校级策略真变更（changePolicy）仍按原口径全校广播。
    }

    private void publishPolicyChange(SchoolAccessPolicy currentPolicy, PublicId changedBy, String traceId) {
        AccessPolicyChanged payload = new AccessPolicyChanged(currentPolicy.schoolId(), currentPolicy.mode(),
                currentPolicy.effectiveMode(), currentPolicy.studentVerificationEnabled(),
                currentPolicy.policyVersion(), time.now(), changedBy);
        events.publish(envelopes.create(EventKind.ACCESS_POLICY_CHANGED,
                String.valueOf(currentPolicy.schoolId()), currentPolicy.schoolId(), traceId, payload));
    }

    private void scheduleEvidencePurge(StudentVerification saved, Instant purgeAt, String reason) {
        if (saved.evidenceRef() != null) {
            verifications.schedulePurge(saved.schoolId(), saved.verificationId(), purgeAt);
        }
    }

    private void requireReviewScope(ActiveTenant reviewer, StudentVerification target, String action) {
        requireViewScope(reviewer, target.schoolId(), action);
    }

    private static void requireViewScope(ActiveTenant actor, long schoolId, String action) {
        try {
            AuthorizedViewScope.fromActiveTenant(actor).resolve(java.util.Set.of(schoolId));
        } catch (com.feige.v2.kernel.error.V2Exception denied) {
            if (denied.errorCode() == ErrorCode.VALIDATION_FAILED) {
                throw denied;
            }
            throw ErrorCode.TENANT_MISMATCH.of(action + " outside authorized view scope: school=" + schoolId);
        }
    }

    private static void requireExpectedVersion(long actual, long expected) {
        if (actual != expected) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("认证记录版本 " + expected + " 已过期，当前为 " + actual);
        }
    }

    private void requireStudentStatus(Account account) {
        account.requireActive(time.now());
    }

    private Account requireAccount(PublicId accountId) {
        return accounts.findById(accountId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
    }

    private StudentVerification requireVerification(PublicId verificationId) {
        Objects.requireNonNull(verificationId, "verificationId");
        return verifications.findById(verificationId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学生认证记录不存在"));
    }

    private School requireSchool(long schoolId) {
        return schools.findBySchoolId(schoolId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + schoolId + " 不存在"));
    }

    /** 学号只在这一跳变成摘要 + HMAC 索引；明文不进入任何记录字段。 */
    private StudentNumberFingerprint fingerprint(StudentNumber number) {
        Objects.requireNonNull(number, "number");
        String plaintext = number.plaintext();
        return StudentNumberFingerprint.of(hmacIndexer.digest(plaintext), hmacIndexer.index(plaintext), number);
    }

    public enum ReviewDecision { APPROVE, REJECT }

    public record ApplyCommand(StudentNumber studentNumber,
                               VerificationType verificationType,
                               VerificationSource verificationSource) {

        public ApplyCommand {
            Objects.requireNonNull(studentNumber, "studentNumber");
            Objects.requireNonNull(verificationType, "verificationType");
            Objects.requireNonNull(verificationSource, "verificationSource");
            DomainGuard.requireState(verificationSource.acceptableForNewSubmission(),
                    ErrorCode.VALIDATION_FAILED, "历史导入来源不能作为 V2 新提交");
            DomainGuard.requireState(verificationSource != VerificationSource.MANUAL_REVIEW
                    || verificationType.requiresUploadedEvidence(), ErrorCode.VALIDATION_FAILED,
                    "人工审核必须附上传材料");
        }

        /** 指纹用 HMAC 索引而非学号：幂等日志是另一张表，不该复制明文或可还原的形态。 */
        public String fingerprint() {
            return "type=" + verificationType + ";source=" + verificationSource;
        }
    }

    public record ReviewCommand(PublicId verificationId,
                                 ReviewDecision decision,
                                 String reason,
                                 long expectedVersion,
                                 String otpCode,
                                 Instant expiresAt, Long expectedEvidenceVersion, String reviewEvidenceToken) {

        public ReviewCommand(PublicId verificationId, ReviewDecision decision, String reason,
                             long expectedVersion, String otpCode, Instant expiresAt) {
            this(verificationId, decision, reason, expectedVersion, otpCode, expiresAt, null, null);
        }

        @Override public String toString() { return "ReviewCommand{" + decision + "}"; }

        /** 兼容旧调用：不带有效期时走学校默认有效期。 */
        public ReviewCommand(PublicId verificationId, ReviewDecision decision, String reason,
                             long expectedVersion, String otpCode) {
            this(verificationId, decision, reason, expectedVersion, otpCode, null);
        }

        public ReviewCommand {
            Objects.requireNonNull(verificationId, "verificationId");
            Objects.requireNonNull(decision, "decision");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "审核原因");
        }
    }

    /**
     * 手动认证命令：目标账号 + 线下核验到的学号 + 理由 + 二次因子。
     *
     * <p>学号原文只在本次调用内进入 {@link StudentNumberFingerprint}（HMAC 索引 + 掩码），
     * 不落审计、不回显给前端；{@code reason} 是后台审计行里"为什么给他过"的唯一人话。
     * {@code expiresAt} 可选：不传走学校默认有效期，传了只允许缩短（上限见 {@link #boundedExpiry}）。
     */
    public record GrantCommand(PublicId accountId, StudentNumber studentNumber, String reason, String otpCode,
                               Instant expiresAt) {

        /** 兼容旧调用：不带有效期时走学校默认有效期。 */
        public GrantCommand(PublicId accountId, StudentNumber studentNumber, String reason, String otpCode) {
            this(accountId, studentNumber, reason, otpCode, null);
        }

        public GrantCommand {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(studentNumber, "studentNumber");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "手动认证理由");
        }
    }

    public record RevokeCommand(PublicId verificationId, String reason, long expectedVersion, String otpCode) {

        public RevokeCommand {
            Objects.requireNonNull(verificationId, "verificationId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "撤销原因");
        }
    }

    public record ChangePolicyCommand(long schoolId,
                                      SchoolAccessPolicyMode mode,
                                      Boolean studentVerificationEnabled,
                                      long expectedVersion,
                                      String reason,
                                      String otpCode) {

        public ChangePolicyCommand {
            Objects.requireNonNull(mode, "mode");
        }
    }

    public record ReviewQueueQuery(VerificationStatus status, Long schoolId, PublicId cursor, int limit, Progress progress) {
        public ReviewQueueQuery(VerificationStatus status, Long schoolId, PublicId cursor, int limit) {
            this(status, schoolId, cursor, limit, null);
        }

        public ReviewQueueQuery {
            Objects.requireNonNull(status, "status");
            DomainGuard.requireState(limit > 0 && limit <= 200, ErrorCode.VALIDATION_FAILED, "队列条数");
        }
    }

    public record EvidenceQueryCommand(PublicId verificationId, String purpose, Long evidenceVersion) {
        public EvidenceQueryCommand(PublicId id, String purpose) { this(id, purpose, null); }

        public EvidenceQueryCommand {
            Objects.requireNonNull(verificationId, "verificationId");
            DomainGuard.requireText(purpose, ErrorCode.VALIDATION_FAILED, "读取用途");
        }
    }

    /**
     * @param uploadUrl 上传用签名 URL，只在本次响应出现；日志与幂等记录都不得复制
     * @param replayed  幂等重放：返回首次结果，不重复建记录、不重复发事件
     */
    public record ApplicationReceipt(PublicId verificationId,
                                     VerificationStatus status,
                                     Instant reviewDeadlineAt,
                                     String uploadUrl,
                                     Instant uploadExpiresAt,
                                     boolean replayed, long version, long evidenceVersion, Progress evidenceProgress) {

        public ApplicationReceipt {
            Objects.requireNonNull(verificationId, "verificationId");
            Objects.requireNonNull(status, "status");
        }

        @Override
        public String toString() {
            return "ApplicationReceipt{" + verificationId + ", status=" + status + ", uploadUrl=***}";
        }
    }

    /**
     * @param verificationSchoolId 仅当已认证时给出，供同校判定；未认证为 {@code null}
     */
    public record VerificationSnapshot(PublicId accountId,
                                       long schoolId,
                                       VerificationStatus status,
                                       Long verificationSchoolId,
                                       SchoolAccessPolicyMode effectiveMode,
                                       long policyVersion,
                                       PublicId verificationId) {

        public VerificationSnapshot {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(effectiveMode, "effectiveMode");
        }

        public boolean verified() {
            return status.verified();
        }
    }
}
