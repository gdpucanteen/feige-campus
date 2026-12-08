package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_B;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplicationReceipt;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ApplyCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ChangePolicyCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.EvidenceQueryCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.GrantCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewDecision;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewQueueQuery;
import com.feige.v2.identity.application.StudentVerificationApplicationService.RevokeCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.VerificationSnapshot;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.domain.StudentNumber;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationStatusTransitions;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.domain.event.AccessPolicyChanged;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** 学生认证生命周期：状态迁移矩阵、审核审计、到期与撤销、策略开关与事件广播。 */
@DisplayName("Task4 学生认证生命周期")
class StudentVerificationLifecycleTest {

    private static final String STUDENT_NUMBER = "202610101234";

    private IdentityHarness harness;
    private IdentityHarness.ManagedAdmin dean;
    private LoginResult student;
    private RequestContext studentCtx;

    @BeforeEach
    void seed() {
        harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        harness.seedSchool(SCHOOL_B);
        dean = harness.managedAdmin("dean", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        harness.register("stu", SCHOOL_A);
        student = harness.login("stu");
        studentCtx = harness.context(student).context();
    }

    @Test
    void applyingOnlyReservesAnUploadSlot() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);

        assertThat(receipt.uploadUrl()).isNotBlank();
        assertThat(harness.evidence.sealedRefs()).isEmpty();
    }

    @Test
    @DisplayName("学校开关未打开时不允许提交认证")
    void applyRejectedWhenSwitchIsOff() {
        assertRejected(ErrorCode.STUDENT_VERIFICATION_DISABLED, () -> apply(STUDENT_NUMBER));
        assertThat(harness.verificationStore.size()).isZero();
    }

    @Test
    @DisplayName("提交 -> 通过 -> 撤销：每一步都发两个事件并留下审核事实")
    void fullLifecyclePublishesEventsAndAudit() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        assertThat(receipt.replayed()).isFalse();
        assertThat(receipt.status()).isEqualTo(VerificationStatus.PENDING);
        assertThat(receipt.uploadUrl()).isNotBlank();
        assertThat(harness.evidence.sealedRefs()).isEmpty();

        StudentVerification approved = approveUploaded(receipt.verificationId(), null);
        assertThat(approved.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(approved.reviewerId()).isEqualTo(dean.tenant().actorId());
        assertThat(approved.expiresAt()).isEqualTo(harness.clock.now().plus(Duration.ofDays(365)));
        assertThat(snapshot().status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(snapshot().verificationSchoolId()).isEqualTo(SCHOOL_A);

        StudentVerification revoked = harness.services.verifications().revoke(dean.tenant(), dean.context(),
                new RevokeCommand(receipt.verificationId(), "学号重复发放，撤销结论", approved.version(),
                        IdentityHarness.VALID_OTP));
        assertThat(revoked.status()).isEqualTo(VerificationStatus.REVOKED);
        assertThat(revoked.revokeReason()).isEqualTo("学号重复发放，撤销结论");
        assertThat(revoked.verifiedAt()).isEqualTo(approved.verifiedAt());
        assertThat(harness.verificationStore.slot(SCHOOL_A, receipt.verificationId(), 1L).orElseThrow().purgeAfter()).isNotNull();
        assertThat(harness.events.countOf(EventKind.STUDENT_VERIFICATION_CHANGED)).isEqualTo(3);
        // 认证变化不再重发全校 ACCESS_POLICY_CHANGED（论坛审查 2026-10-01 P1-N2）：
        // 唯一的一条来自 @BeforeEach 里启用策略本身。逐学生全校广播会驱动消费侧重索引
        // 整个学校并作废全校分享令牌，属于把"一个读者类别变了"放大成"全校事件"。
        assertThat(harness.events.countOf(EventKind.ACCESS_POLICY_CHANGED)).isEqualTo(1);
        assertThat(harness.audit.withAction("verification.revoke")).hasSize(1);
    }

    @Test
    @DisplayName("审核超时后不得被补审为 VERIFIED")
    void lapsedApplicationCannotBeApproved() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        harness.advance(Duration.ofDays(14).plusSeconds(1));

        assertRejected(ErrorCode.CONFLICT, () -> review(receipt.verificationId(), ReviewDecision.APPROVE, 1L));
        assertThat(snapshot().status()).isEqualTo(VerificationStatus.EXPIRED);
    }

    @Test
    @DisplayName("已认证记录一过有效期立刻按 EXPIRED 判定，批量任务只负责把事实落库")
    void expiryIsEffectiveBeforeTheSweepRuns() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        StudentVerification approved = approveUploaded(receipt.verificationId(), null);
        harness.advance(Duration.ofDays(365).plusSeconds(1));

        VerificationSnapshot stale = snapshot();
        assertThat(stale.status()).isEqualTo(VerificationStatus.EXPIRED);
        assertThat(stale.verificationSchoolId()).isNull();
        assertThat(harness.verificationStore.findById(receipt.verificationId()).orElseThrow().status())
                .isEqualTo(VerificationStatus.VERIFIED);

        CursorPage<StudentVerification> swept = harness.services.verifications()
                .expireDueVerifications(harness.trace("sweep"), 50);
        assertThat(swept.items()).singleElement()
                .satisfies(v -> assertThat(v.status()).isEqualTo(VerificationStatus.EXPIRED));
        assertThat(swept.hasMore()).isFalse();
        assertThat(approved.version()).isEqualTo(3L);
        assertThat(harness.verificationStore.findById(receipt.verificationId()).orElseThrow().version())
                .isEqualTo(4L);
    }

    @Test
    @DisplayName("已有 PENDING 或有效 VERIFIED 时重复提交被拒")
    void duplicateActiveApplicationIsRejected() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        apply(STUDENT_NUMBER);
        assertRejected(ErrorCode.STUDENT_VERIFICATION_DUPLICATE, () -> apply("202610109999"));

        approveUploaded(snapshotId(), null);
        assertRejected(ErrorCode.STUDENT_VERIFICATION_DUPLICATE, () -> apply("202610107777"));
    }

    @Test
    @DisplayName("同一学校内同一学号被他人占用时拒绝提交，且不回吐占用方标识")
    void sameStudentNumberAcrossAccountsConflicts() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        apply(STUDENT_NUMBER);
        harness.register("other", SCHOOL_A);
        LoginResult other = harness.login("other");
        RequestContext otherCtx = harness.context(other).context();

        V2Exception conflict = caught(() -> harness.services.verifications().apply(
                harness.authenticate(other).tenant(), otherCtx,
                new ApplyCommand(StudentNumber.of(STUDENT_NUMBER), VerificationType.STUDENT_CARD,
                        VerificationSource.MANUAL_REVIEW)));
        assertThat(conflict.errorCode()).isEqualTo(ErrorCode.STUDENT_NUMBER_CONFLICT);
        // 冲突响应只能说明"被占用"，既不能回吐学号也不能回吐占用方的账号标识。
        assertThat(conflict.detail()).doesNotContain(other.accountId().value()).doesNotContain(STUDENT_NUMBER);
        assertThat(harness.events.dump()).doesNotContain(STUDENT_NUMBER);
    }

    @Test
    @DisplayName("被驳回后可以重新提交，生成的是新记录而不是改写历史")
    void rejectedApplicantCanReapplyAsNewRecord() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt first = apply(STUDENT_NUMBER);
        StudentVerification rejected = review(first.verificationId(), ReviewDecision.REJECT, 1L);
        assertThat(rejected.status()).isEqualTo(VerificationStatus.REJECTED);

        ApplicationReceipt second = apply("202610105555");
        assertThat(second.verificationId()).isNotEqualTo(first.verificationId());
        assertThat(second.status()).isEqualTo(VerificationStatus.PENDING);
        assertRejected(ErrorCode.CONFLICT, () -> review(first.verificationId(), ReviewDecision.APPROVE, 2L));
    }

    @Test
    @DisplayName("EXPIRED / REVOKED 都是终态，任何审核入口都被拒")
    void terminalStatesRejectEveryReview() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        StudentVerification approved = approveUploaded(receipt.verificationId(), null);
        harness.services.verifications().revoke(dean.tenant(), dean.context(),
                new RevokeCommand(receipt.verificationId(), "查实造假", approved.version(),
                        IdentityHarness.VALID_OTP));

        assertRejected(ErrorCode.CONFLICT, () -> review(receipt.verificationId(), ReviewDecision.APPROVE, 4L));
        assertRejected(ErrorCode.CONFLICT, () -> review(receipt.verificationId(), ReviewDecision.REJECT, 4L));
        assertThat(VerificationStatusTransitions.terminal(VerificationStatus.REVOKED)).isTrue();
        assertThat(VerificationStatusTransitions.terminal(VerificationStatus.EXPIRED)).isTrue();
    }

    @Test
    @DisplayName("状态迁移矩阵逐格可枚举：合法与非法都有明确答案")
    void transitionMatrixIsClosed() {
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.PENDING))
                .containsExactlyInAnyOrder(VerificationStatus.VERIFIED, VerificationStatus.REJECTED,
                        VerificationStatus.EXPIRED, VerificationStatus.REVOKED);
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.VERIFIED))
                .containsExactlyInAnyOrder(VerificationStatus.EXPIRED, VerificationStatus.REVOKED);
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.REJECTED)).isEmpty();
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.EXPIRED)).isEmpty();
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.REVOKED)).isEmpty();
        assertThat(VerificationStatusTransitions.allowedTargets(VerificationStatus.UNVERIFIED))
                .containsExactly(VerificationStatus.PENDING);
        assertThat(VerificationStatusTransitions.allows(VerificationStatus.REJECTED, VerificationStatus.VERIFIED))
                .isFalse();
        assertThat(VerificationStatusTransitions.allows(VerificationStatus.UNVERIFIED, VerificationStatus.VERIFIED))
                .isFalse();
    }

    @Test
    @DisplayName("审核门禁：非管理员、跨校、无 MFA、错码各挡各的")
    void reviewGatesAreIndividual() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);

        com.feige.v2.contracts.tenant.ActiveTenant studentActor = harness.authenticate(student).tenant();
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.verifications().review(studentActor,
                studentCtx, new ReviewCommand(receipt.verificationId(), ReviewDecision.APPROVE, "我自己过", 1L,
                        IdentityHarness.VALID_OTP)));

        IdentityHarness.ManagedAdmin otherSchoolDean = harness.managedAdmin("dean-b", SCHOOL_B,
                ActorRole.SCHOOL_ADMIN);
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.verifications().review(
                otherSchoolDean.tenant(), otherSchoolDean.context(),
                new ReviewCommand(receipt.verificationId(), ReviewDecision.APPROVE, "隔壁校来审", 1L,
                        IdentityHarness.VALID_OTP)));

        // 未绑定 MFA 的管理员：注册后只提角色，不绑票。
        harness.register("dean-nomfa", SCHOOL_A);
        LoginResult nomfa = harness.login("dean-nomfa");
        harness.promoteRole(nomfa.accountId(), SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        IdentityHarness.SessionContext nomfaCtx = harness.context(nomfa);
        assertRejected(ErrorCode.AUTH_MFA_REQUIRED, () -> harness.services.verifications().review(
                nomfaCtx.tenant(), nomfaCtx.context(),
                new ReviewCommand(receipt.verificationId(), ReviewDecision.APPROVE, "没绑 MFA", 1L, null)));

        assertRejected(ErrorCode.AUTH_MFA_INVALID, () -> harness.services.verifications().review(
                dean.tenant(), dean.context(),
                new ReviewCommand(receipt.verificationId(), ReviewDecision.APPROVE, "码错了", 1L,
                        IdentityHarness.WRONG_OTP)));
        assertThat(harness.verificationStore.findById(receipt.verificationId()).orElseThrow().status())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    @DisplayName("撤销的闸门是 MFA 二次因子：缺码/错码都拒，记录停在 VERIFIED，也不留 revoke 审计")
    void revokeIsGatedBySecondFactor() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        StudentVerification approved = approveUploaded(receipt.verificationId(), null);
        assertThat(approved.status()).isEqualTo(VerificationStatus.VERIFIED);

        assertRejected(ErrorCode.AUTH_MFA_REQUIRED, () -> harness.services.verifications().revoke(
                dean.tenant(), dean.context(),
                new RevokeCommand(receipt.verificationId(), "缺码不得撤销", approved.version(), null)));
        assertRejected(ErrorCode.AUTH_MFA_INVALID, () -> harness.services.verifications().revoke(
                dean.tenant(), dean.context(),
                new RevokeCommand(receipt.verificationId(), "码错了不得撤销", approved.version(),
                        IdentityHarness.WRONG_OTP)));

        assertThat(harness.verificationStore.findById(receipt.verificationId()).orElseThrow().status())
                .as("两次被拒的撤销请求都不能改变认证事实").isEqualTo(VerificationStatus.VERIFIED);
        assertThat(harness.audit.withAction("verification.revoke")).isEmpty();
    }

    @Test
    @DisplayName("审核必须带前置版本，避免两名管理员互相覆盖")
    void reviewRequiresExpectedVersion() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                () -> review(receipt.verificationId(), ReviewDecision.APPROVE, 7L));
    }

    @Test
    @DisplayName("暂停新申请保留有效认证及既有阅读策略")
    void closingIntakePreservesVerifiedReaderAndReadPolicy() {
        SchoolAccessPolicy verbatim = enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(verbatim.effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(snapshot().effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);

        approveUploaded(apply(STUDENT_NUMBER).verificationId(), null);
        SchoolAccessPolicy switchedOff = harness.services.verifications().changePolicy(dean.tenant(), dean.context(),
                new ChangePolicyCommand(SCHOOL_A, SchoolAccessPolicyMode.VERIFIED_ONLY, false, verbatim.policyVersion(), "认证通道维护",
                        IdentityHarness.VALID_OTP));

        assertThat(switchedOff.mode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(switchedOff.effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(switchedOff.policyVersion()).isEqualTo(verbatim.policyVersion() + 1);
        assertThat(snapshot().effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(snapshot().status()).isEqualTo(VerificationStatus.VERIFIED);
        DomainEventEnvelope<AccessPolicyChanged> event = harness.events.lastOf(EventKind.ACCESS_POLICY_CHANGED);
        assertThat(event.payload().effectiveMode()).isEqualTo(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThat(event.payload().policyVersion()).isEqualTo(switchedOff.policyVersion());
        assertThat(event.tenantId()).isEqualTo(SCHOOL_A);
        // 开关关掉时连提交入口都关闭，避免堆出一批无人处理的 PENDING。
        assertRejected(ErrorCode.STUDENT_VERIFICATION_DISABLED, () -> apply("202610108888"));
    }

    @Test
    @DisplayName("策略变更必须递增版本并发事件；缺原因或缺同租户一律拒绝")
    void policyChangeBumpsVersionAndPublishes() {
        SchoolAccessPolicy initial = harness.services.verifications().requirePolicy(SCHOOL_A);
        assertThat(initial.policyVersion()).isEqualTo(1L);
        assertThat(initial.effectiveMode()).isEqualTo(SchoolAccessPolicyMode.OFF);

        SchoolAccessPolicy changed = enablePolicy(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(changed.policyVersion()).isEqualTo(2L);
        assertThat(harness.events.<AccessPolicyChanged>lastOf(EventKind.ACCESS_POLICY_CHANGED).payload().storedMode())
                .isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> harness.services.verifications().changePolicy(
                dean.tenant(), dean.context(),
                new ChangePolicyCommand(SCHOOL_A, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 1L, "  ",
                        IdentityHarness.VALID_OTP)));
        // 非管理员连门禁第一层都过不去（requireSecondFactor 内含管理员判定）。
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.verifications().changePolicy(
                harness.authenticate(student).tenant(), studentCtx,
                new ChangePolicyCommand(SCHOOL_A, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 1L, "学生改策略", null)));
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.verifications().changePolicy(
                dean.tenant(), dean.context(),
                new ChangePolicyCommand(SCHOOL_B, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 1L, "越校改策略",
                        IdentityHarness.VALID_OTP)));
    }

    @Test
    @DisplayName("内容版主改不了学校准入策略：MFA 那道 isAdmin() 是四角色并集，不能当授权用")
    void moderatorCannotChangeAccessPolicy() {
        // 契约 adminUpdateSchoolAccessPolicy 的 x-roles 只有 SCHOOL_ADMIN/PLATFORM_ADMIN，
        // 而原先整条链上唯一的管理员判定是 requireSecondFactor 内的 isAdmin()（=administrative()，
        // 含 MODERATOR 与 FINANCE_OPERATOR）。这里版主**没有**绑定 MFA：缺角色门禁时他拿到的是
        // AUTH_MFA_REQUIRED，有门禁才轮到 ACCESS_DENIED——所以这条断言专门盯着"角色判定在参数与
        // 二次因子之前"。撤销认证走的是同一行门禁（revoke() 第一句）。
        harness.register("mod", SCHOOL_A);
        LoginResult plainMod = harness.login("mod");
        harness.promoteRole(plainMod.accountId(), SCHOOL_A, ActorRole.MODERATOR);
        LoginResult moderator = harness.login("mod"); // 提升后重登，拿带新角色的 JWT
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.verifications().changePolicy(
                harness.authenticate(moderator).tenant(), harness.context(moderator).context(),
                new ChangePolicyCommand(SCHOOL_A, SchoolAccessPolicyMode.VERIFIED_ONLY, true, 1L, "版主改策略",
                        IdentityHarness.VALID_OTP)));
    }

    @Test
    @DisplayName("学号明文只在 HMAC 端口出现一次，不进事件、审计与认证记录")
    void studentNumberPlaintextNeverLeaks() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        StudentVerification stored = harness.verificationStore.findById(receipt.verificationId()).orElseThrow();

        assertThat(harness.hmacIndexer.seenPlaintexts()).contains(STUDENT_NUMBER);
        assertThat(stored.studentNumber().maskedValue()).isEqualTo("********1234");
        assertThat(stored.studentNumber().digest()).doesNotContain(STUDENT_NUMBER);
        assertThat(stored.studentNumber().hmacIndex()).doesNotContain(STUDENT_NUMBER);
        assertThat(stored.toString()).doesNotContain(STUDENT_NUMBER);
        assertThat(harness.audit.dump()).doesNotContain(STUDENT_NUMBER);
        assertThat(harness.events.dump()).doesNotContain(STUDENT_NUMBER);
        assertThat(String.valueOf(receipt)).doesNotContain(STUDENT_NUMBER);
    }

    @Test
    @DisplayName("重复幂等键返回首次结果；同键换学号一律拒绝")
    void idempotentApplyReplaysFirstResult() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        IdempotencyKey key = IdempotencyKey.of("apply-key-0001");
        RequestContext ctx = studentCtx.withIdempotencyKey(key);

        ApplicationReceipt first = harness.services.verifications().apply(harness.authenticate(student).tenant(), ctx,
                command(STUDENT_NUMBER));
        harness.services.verifications().changePolicy(dean.tenant(),dean.context(),
                new ChangePolicyCommand(SCHOOL_A,SchoolAccessPolicyMode.VERIFIED_ONLY,false,2,"暂停新申请",IdentityHarness.VALID_OTP));
        ApplicationReceipt replay = harness.services.verifications().apply(harness.authenticate(student).tenant(), ctx,
                command(STUDENT_NUMBER));

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.verificationId()).isEqualTo(first.verificationId());
        assertThat(harness.verificationStore.size()).isEqualTo(1);
        assertThat(harness.events.countOf(EventKind.STUDENT_VERIFICATION_CHANGED)).isEqualTo(1);
        assertThat(harness.evidence.sealedRefs()).isEmpty();

        assertRejected(ErrorCode.IDEMPOTENT_KEY_REUSED,
                () -> harness.services.verifications().apply(harness.authenticate(student).tenant(), ctx,
                        command("202610102222")));
    }

    @Test
    @DisplayName("审核队列按游标翻页")
    void reviewQueuePaginatesByCursor() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        apply(STUDENT_NUMBER);
        harness.register("stu-2", SCHOOL_A);
        harness.register("stu-3", SCHOOL_A);
        for (String id : new String[] {"stu-2", "stu-3"}) {
            var ctx = harness.context(harness.login(id));
            harness.services.verifications().apply(ctx.tenant(), ctx.context(),
                    new ApplyCommand(StudentNumber.of(id + "1"), VerificationType.STUDENT_CARD,
                            VerificationSource.MANUAL_REVIEW));
        }

        CursorPage<StudentVerification> firstPage = harness.services.verifications().reviewQueue(dean.tenant(),
                dean.context(), new ReviewQueueQuery(VerificationStatus.PENDING, null, null, 2));
        assertThat(firstPage.items()).hasSize(2);
        assertThat(firstPage.hasMore()).isTrue();
        CursorPage<StudentVerification> secondPage = harness.services.verifications().reviewQueue(dean.tenant(),
                dean.context(), new ReviewQueueQuery(VerificationStatus.PENDING, null,
                        PublicId.parse(firstPage.nextCursor()), 2));
        assertThat(secondPage.items()).hasSize(1);
        assertThat(secondPage.hasMore()).isFalse();
    }

    @Test
    @DisplayName("平台角色没有 PLATFORM_SCOPE 时不能跨校读取认证队列")
    void platformRoleWithoutPlatformScopeCannotReadOtherSchoolQueue() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        apply(STUDENT_NUMBER);
        ActiveTenant platformWithoutScope = new ActiveTenant(dean.tenant().actorId(), SCHOOL_A,
                SCHOOL_A, ActorRole.PLATFORM_ADMIN, dean.tenant().tenantVersion(),
                java.util.Set.of(SCHOOL_A));

        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.verifications().reviewQueue(
                platformWithoutScope, harness.trace("platform-no-scope"),
                new ReviewQueueQuery(VerificationStatus.PENDING, SCHOOL_B, null, 20)));
    }

    @Test
    @DisplayName("证据读取同样必须落在显式 viewScope，平台哨兵才允许跨校")
    void evidenceReadRequiresExplicitViewScope() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        ActiveTenant platformWithoutScope = new ActiveTenant(dean.tenant().actorId(), SCHOOL_B,
                SCHOOL_A, ActorRole.PLATFORM_ADMIN, dean.tenant().tenantVersion(),
                java.util.Set.of(SCHOOL_A));
        assertThat(harness.services.verifications().openEvidence(platformWithoutScope,
                harness.trace("evidence-no-scope"),
                new EvidenceQueryCommand(receipt.verificationId(), "跨校审查"))).isEmpty();

        ActiveTenant platformWithScope = new ActiveTenant(dean.tenant().actorId(), SCHOOL_B,
                SCHOOL_A, ActorRole.PLATFORM_ADMIN, dean.tenant().tenantVersion(),
                java.util.Set.of(ActiveTenant.PLATFORM_SCOPE));
        assertThat(harness.services.verifications().openEvidence(platformWithScope,
                harness.trace("evidence-platform-scope"),
                new EvidenceQueryCommand(receipt.verificationId(), "ADMIN_REVIEW", 1L))).isEmpty();
    }

    @Test
    @DisplayName("H5 同源代理补传材料：本人 PENDING 可写、写完留 allow 审计")
    void proxiedEvidenceUploadWritesForSubjectWhilePending() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        byte[] payload = "fake-png-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        harness.services.verifications().storeProxiedEvidence(harness.authenticate(student).tenant(), studentCtx,
                receipt.verificationId(), 1L, payload);

        // 走的是材料槽覆盖写，不是重新 stage：不新增封存引用，只把字节写进同一 evidenceRef。
        assertThat(harness.evidence.writtenRefs()).containsExactly(
                harness.verificationStore.findById(receipt.verificationId()).orElseThrow().evidenceRef());
        assertThat(harness.evidence.sealedRefs()).isEmpty();
        assertThat(harness.audit.withAction("verification.evidence.proxy-upload"))
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.outcome())
                            .isEqualTo(com.feige.v2.identity.port.AuditTrailPort.Outcome.ALLOWED);
                    assertThat(fact).isInstanceOfSatisfying(
                            com.feige.v2.identity.port.AuditTrailPort.AuditFact.class,
                            written -> assertThat(written.targetId()).isEqualTo(receipt.verificationId().value()));
                });
    }

    @Test
    @DisplayName("H5 同源代理补传材料：非本人按不存在处理，且一个字节都不落盘")
    void proxiedEvidenceUploadHidesForeignRecord() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        harness.register("intruder", SCHOOL_A);
        LoginResult intruder = harness.login("intruder");
        RequestContext intruderCtx = harness.context(intruder).context();

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.verifications().storeProxiedEvidence(
                harness.authenticate(intruder).tenant(), intruderCtx, receipt.verificationId(), 1L,
                "stolen".getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        assertThat(harness.evidence.writtenRefs()).isEmpty();
        assertThat(harness.audit.withAction("verification.evidence.proxy-upload")).isEmpty();
    }

    @Test
    @DisplayName("H5 同源代理补传材料：非 PENDING 与空载荷都拒")
    void proxiedEvidenceUploadGatesOnStatusAndPayload() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        byte[] payload = "pdf-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        com.feige.v2.contracts.tenant.ActiveTenant studentActor = harness.authenticate(student).tenant();

        assertRejected(ErrorCode.VALIDATION_FAILED, () -> harness.services.verifications()
                .storeProxiedEvidence(studentActor, studentCtx, receipt.verificationId(), 1L, new byte[0]));

        approveUploaded(receipt.verificationId(), null);
        assertRejected(ErrorCode.CONFLICT, () -> harness.services.verifications()
                .storeProxiedEvidence(studentActor, studentCtx, receipt.verificationId(), 1L, payload));
        assertThat(harness.evidence.writtenRefs()).hasSize(1);
    }

    @Test
    @DisplayName("证明材料：本人可读、无关管理员不可读、被拒读者留审计")
    void evidenceAclAllowsSubjectAndSameSchoolReviewerOnly() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);

        assertThat(harness.services.verifications().openEvidence(harness.authenticate(student).tenant(), studentCtx,
                new EvidenceQueryCommand(receipt.verificationId(), "确认上传是否清晰"))).isEmpty();
        uploadAndConfirm(receipt.verificationId());
        assertThat(harness.services.verifications().openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(receipt.verificationId(), "ADMIN_REVIEW", 1L))).isPresent();

        IdentityHarness.ManagedAdmin finance = harness.managedAdmin("finance-b", SCHOOL_B,
                ActorRole.FINANCE_OPERATOR);
        assertThat(harness.services.verifications().openEvidence(finance.tenant(), finance.context(),
                new EvidenceQueryCommand(receipt.verificationId(), "看看是什么材料"))).isEmpty();
        assertThat(harness.audit.withAction("verification.evidence.read"))
                .anySatisfy(fact -> assertThat(fact.outcome())
                        .isEqualTo(com.feige.v2.identity.port.AuditTrailPort.Outcome.DENIED));
    }

    @Test
    @DisplayName("手动认证：从未提交过的账号线下核验后直接落 VERIFIED（OFFLINE_COUNTER），并留 verification.grant 审计")
    void grantCreatesVerifiedOfflineCounterForNeverAppliedAccount() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        StudentVerification granted = harness.services.verifications().grant(dean.tenant(), dean.context(),
                new GrantCommand(student.accountId(), StudentNumber.of(STUDENT_NUMBER),
                        "本人持学生证到办公室当面核验", IdentityHarness.VALID_OTP));

        assertThat(granted.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(granted.verificationType()).isEqualTo(VerificationType.OFFLINE_COUNTER);
        assertThat(granted.verificationSource()).isEqualTo(VerificationSource.MANUAL_REVIEW);
        assertThat(granted.reviewerId()).isEqualTo(dean.tenant().actorId());
        assertThat(granted.reviewReason()).contains("当面核验");
        // 免材料通道：没有 evidenceRef，也就不排程清理
        assertThat(granted.evidenceRef()).isNull();
        assertThat(harness.evidence.purgeSchedule()).isEmpty();
        assertThat(snapshot().status()).isEqualTo(VerificationStatus.VERIFIED);
        // 一条 STUDENT_VERIFICATION_CHANGED（PENDING→VERIFIED 的落库动作）+ 一条本校策略事件（启用认证本身）
        assertThat(harness.events.countOf(EventKind.STUDENT_VERIFICATION_CHANGED)).isEqualTo(1);
        assertThat(harness.audit.withAction("verification.grant")).hasSize(1);
    }

    @Test
    @DisplayName("手动认证：已有生效记录时按 409 语义拒绝，不覆盖既有结论")
    void grantRejectedWhenAccountAlreadyVerified() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        approveUploaded(receipt.verificationId(), null);

        assertRejected(ErrorCode.STUDENT_VERIFICATION_DUPLICATE, () -> harness.services.verifications().grant(
                dean.tenant(), dean.context(), new GrantCommand(student.accountId(),
                        StudentNumber.of("202610107777"), "重复手动认证", IdentityHarness.VALID_OTP)));
        assertThat(snapshot().verificationId()).isEqualTo(receipt.verificationId());
    }

    @Test
    @DisplayName("手动认证：认证开关未开时拒绝（不替未启用认证的学校造生效记录）")
    void grantRejectedWhenSchoolVerificationDisabled() {
        assertRejected(ErrorCode.STUDENT_VERIFICATION_DISABLED, () -> harness.services.verifications().grant(
                dean.tenant(), dean.context(), new GrantCommand(student.accountId(),
                        StudentNumber.of(STUDENT_NUMBER), "开关未开", IdentityHarness.VALID_OTP)));
        assertThat(harness.verificationStore.size()).isZero();
    }

    @Test
    @DisplayName("手动认证：非校级管理员（版主/财务）无权执行")
    void grantRequiresSchoolAdministrator() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        IdentityHarness.ManagedAdmin moderator = harness.managedAdmin("mod-grant", SCHOOL_A,
                ActorRole.MODERATOR);
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.verifications().grant(
                moderator.tenant(), moderator.context(), new GrantCommand(student.accountId(),
                        StudentNumber.of(STUDENT_NUMBER), "版主越权", IdentityHarness.VALID_OTP)));
    }

    @Test
    @DisplayName("认证有效期可缩短：管理员指定日期真落库，审计行回显同一值")
    void approveHonoursShorterExpiry() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        Instant requested = harness.clock.now().plus(Duration.ofDays(30));

        StudentVerification approved = approveUploaded(receipt.verificationId(), requested);

        assertThat(approved.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(approved.expiresAt()).as("请求值必须真落库，而不是被默认有效期顶掉").isEqualTo(requested);
        assertThat(harness.audit.withAction("verification.approve")).singleElement()
                .satisfies(fact -> assertThat(((com.feige.v2.identity.port.AuditTrailPort.AuditFact) fact).reason())
                        .as("审计行必须写明实际到期日，事后能解释为什么这条认证短于默认")
                        .contains("有效期至 " + requested));
    }

    @Test
    @DisplayName("认证有效期不得超过学校默认上限：超出的请求 400 拒绝，不静默改回默认值")
    void approveRejectsExpiryBeyondDefaultPolicy() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        Instant tooFar = harness.clock.now().plus(Duration.ofDays(365)).plus(Duration.ofDays(2));

        assertRejected(ErrorCode.VALIDATION_FAILED,
                () -> approveUploaded(receipt.verificationId(), tooFar));
        assertThat(snapshot().status()).as("被拒绝的审核不得留下 VERIFIED 事实").isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    @DisplayName("认证有效期不得早于通过时刻：过去日期 400 拒绝")
    void approveRejectsExpiryInThePast() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ApplicationReceipt receipt = apply(STUDENT_NUMBER);
        Instant past = harness.clock.now().minusSeconds(60);

        assertRejected(ErrorCode.VALIDATION_FAILED,
                () -> approveUploaded(receipt.verificationId(), past));
        assertThat(snapshot().status()).isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    @DisplayName("手动认证同样接受缩短后的有效期，默认不传仍走 365 天")
    void grantHonoursShorterExpiry() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        Instant requested = harness.clock.now().plus(Duration.ofDays(90));

        StudentVerification granted = harness.services.verifications().grant(dean.tenant(), dean.context(),
                new GrantCommand(student.accountId(), StudentNumber.of(STUDENT_NUMBER),
                        "本人持学生证到办公室当面核验", IdentityHarness.VALID_OTP, requested));

        assertThat(granted.expiresAt()).isEqualTo(requested);
        assertThat(harness.audit.withAction("verification.grant")).singleElement()
                .satisfies(fact -> assertThat(((com.feige.v2.identity.port.AuditTrailPort.AuditFact) fact).reason())
                        .contains("有效期至 " + requested));
    }

    @Test void missingImageAndMissingPreviewCannotProduceAnApproval() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var receipt = apply(STUDENT_NUMBER);
        assertRejected(ErrorCode.CONFLICT, () -> review(receipt.verificationId(), ReviewDecision.APPROVE, 1));
        var target = uploadAndConfirm(receipt.verificationId());
        var fake = new ReviewCommand(target.verificationId(), ReviewDecision.APPROVE, "待审核", 2, IdentityHarness.VALID_OTP,
                null, 1L, "forged");
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.verifications().review(dean.tenant(), dean.context(), fake));
    }

    @Test void repeatedConfirmationStaysOnVersionAndReplacementInvalidatesTheReceipt() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var service = harness.services.verifications();
        var actor = harness.authenticate(student).tenant();
        var receipt = apply(STUDENT_NUMBER);
        var target = uploadAndConfirm(receipt.verificationId());
        assertThat(service.confirmEvidence(actor, studentCtx, target.verificationId(), 1, 1)).isEqualTo(target);
        var seen = service.openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(target.verificationId(), "ADMIN_REVIEW", 1L)).orElseThrow();
        var approval = new ReviewCommand(target.verificationId(), ReviewDecision.APPROVE, "待审核", target.version(),
                IdentityHarness.VALID_OTP, null, 1L, seen.reviewEvidenceToken());
        var other = harness.managedAdmin("second-dean", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        assertRejected(ErrorCode.ACCESS_DENIED, () -> service.review(other.tenant(), other.context(), approval));
        harness.advance(Duration.ofMinutes(4));
        assertRejected(ErrorCode.ACCESS_DENIED, () -> service.review(dean.tenant(), dean.context(), approval));
        var replacement = service.reissueEvidenceUpload(actor, studentCtx, target.verificationId(), target.version(), null);
        assertThat(replacement.evidenceVersion()).isEqualTo(2L);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, () -> service.review(dean.tenant(), dean.context(), approval));
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, () -> service.confirmEvidence(actor, studentCtx, target.verificationId(),1,1));
    }

    @Test void rejectionBasedOnViewedMaterialRequiresCurrentVersionAndValidReceipt() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var service = harness.services.verifications();
        var target = uploadAndConfirm(apply(STUDENT_NUMBER).verificationId());
        var seen = service.openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(target.verificationId(), "ADMIN_REVIEW", 1L)).orElseThrow();
        var reject = new ReviewCommand(target.verificationId(), ReviewDecision.REJECT, "材料不清晰", target.version(),
                IdentityHarness.VALID_OTP, null, 1L, seen.reviewEvidenceToken());
        var invalid = new ReviewCommand(target.verificationId(), ReviewDecision.REJECT, "材料不清晰", target.version(),
                IdentityHarness.VALID_OTP, null, 1L, "invalid");
        assertRejected(ErrorCode.ACCESS_DENIED, () -> service.review(dean.tenant(), dean.context(), invalid));
        harness.advance(Duration.ofMinutes(4));
        assertRejected(ErrorCode.ACCESS_DENIED, () -> service.review(dean.tenant(), dean.context(), reject));
        service.reissueEvidenceUpload(harness.authenticate(student).tenant(), studentCtx, target.verificationId(), target.version(), null);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, () -> service.review(dean.tenant(), dean.context(), reject));
    }

    @Test void rejectionRetainsTheViewedMaterialVersion() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var service = harness.services.verifications();
        var target = uploadAndConfirm(apply(STUDENT_NUMBER).verificationId());
        var seen = service.openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(target.verificationId(), "ADMIN_REVIEW", 1L)).orElseThrow();
        var decided = service.review(dean.tenant(), dean.context(), new ReviewCommand(target.verificationId(),
                ReviewDecision.REJECT, "材料不清晰", target.version(), IdentityHarness.VALID_OTP, null, 1L, seen.reviewEvidenceToken()));
        assertThat(decided.material().reviewedVersion()).isEqualTo(1L);
    }

    @Test void pendingStudentResumesSameApplicationAfterUploadSlotWasReclaimed() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var service = harness.services.verifications();
        var actor = harness.authenticate(student).tenant();
        var original = apply(STUDENT_NUMBER);
        harness.advance(Duration.ofHours(1));
        assertThat(service.reclaimEvidence(10)).isEqualTo(1);
        var resume = service.reissueEvidenceUpload(actor, studentCtx, original.verificationId(), 1, 1L);
        assertThat(resume.evidenceVersion()).isEqualTo(2);
        assertThat(resume.verificationId()).isEqualTo(original.verificationId());
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, () -> service.reissueEvidenceUpload(actor, studentCtx, original.verificationId(), 1, 1L));
        service.storeProxiedEvidence(actor, studentCtx, original.verificationId(), 2L, new byte[]{1,2,3});
        assertThat(service.confirmEvidence(actor, studentCtx, original.verificationId(), 2, resume.version()).material().ready()).isTrue();
    }

    @Test void repeatReviewAfterRevocationReturnsTheOriginalDecisionAndVersion() {
        enablePolicy(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var service = harness.services.verifications();
        var target = uploadAndConfirm(apply(STUDENT_NUMBER).verificationId());
        var seen = service.openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(target.verificationId(), "ADMIN_REVIEW", 1L)).orElseThrow();
        var ctx = dean.context().withIdempotencyKey(IdempotencyKey.of("review-replay-after-revoke"));
        var command = new ReviewCommand(target.verificationId(), ReviewDecision.APPROVE, "已核验", target.version(),
                IdentityHarness.VALID_OTP, null, 1L, seen.reviewEvidenceToken());
        var operationCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Consumer<StudentVerification> operation = saved -> operationCount.incrementAndGet();
        var approved = service.review(dean.tenant(), ctx, command, operation);
        service.revoke(dean.tenant(), dean.context(), new RevokeCommand(target.verificationId(), "已毕业", approved.version(), IdentityHarness.VALID_OTP));
        assertThat(service.review(dean.tenant(), ctx, command, operation)).isEqualTo(approved);
        assertThat(operationCount.get()).isOne();
        assertThat(harness.audit.withAction("verification.approve")).hasSize(1);
    }

    private SchoolAccessPolicy enablePolicy(SchoolAccessPolicyMode mode) {
        return harness.services.verifications().changePolicy(dean.tenant(), dean.context(),
                new ChangePolicyCommand(SCHOOL_A, mode, true, harness.services.verifications().requirePolicy(SCHOOL_A).policyVersion(), "开学季启用认证", IdentityHarness.VALID_OTP));
    }

    private ApplicationReceipt apply(String studentNumber) {
        return harness.services.verifications().apply(harness.authenticate(student).tenant(), studentCtx,
                command(studentNumber));
    }

    private ApplyCommand command(String studentNumber) {
        return new ApplyCommand(StudentNumber.of(studentNumber), VerificationType.STUDENT_CARD,
                VerificationSource.MANUAL_REVIEW);
    }

    private StudentVerification review(PublicId verificationId, ReviewDecision decision, long expectedVersion) {
        return review(verificationId, decision, expectedVersion, null);
    }

    private StudentVerification review(PublicId verificationId, ReviewDecision decision, long expectedVersion,
                                       Instant expiresAt) {
        return harness.services.verifications().review(dean.tenant(), dean.context(),
                new ReviewCommand(verificationId, decision, "测试台审核结论 " + decision, expectedVersion,
                        IdentityHarness.VALID_OTP, expiresAt));
    }

    private StudentVerification approveUploaded(PublicId verificationId, Instant expiresAt) {
        var target = uploadAndConfirm(verificationId);
        var seen = harness.services.verifications().openEvidence(dean.tenant(), dean.context(),
                new EvidenceQueryCommand(verificationId, "ADMIN_REVIEW", 1L)).orElseThrow();
        return harness.services.verifications().review(dean.tenant(), dean.context(),
                new ReviewCommand(verificationId, ReviewDecision.APPROVE, "核验通过", target.version(),
                        IdentityHarness.VALID_OTP, expiresAt, 1L, seen.reviewEvidenceToken()));
    }

    private StudentVerification uploadAndConfirm(PublicId id) {
        var actor = harness.authenticate(student).tenant();
        harness.services.verifications().storeProxiedEvidence(actor, studentCtx, id, 1L, new byte[]{1, 2, 3});
        return harness.services.verifications().confirmEvidence(actor, studentCtx, id, 1L, 1L);
    }

    private VerificationSnapshot snapshot() {
        return harness.services.verifications().snapshotFor(student.accountId(), SCHOOL_A);
    }

    private PublicId snapshotId() {
        return snapshot().verificationId();
    }

    private static V2Exception caught(Runnable call) {
        try {
            call.run();
        } catch (V2Exception error) {
            return error;
        }
        throw new AssertionError("期望被拒绝，但调用成功了");
    }
}
