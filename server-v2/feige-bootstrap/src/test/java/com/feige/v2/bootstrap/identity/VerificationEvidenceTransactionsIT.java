package com.feige.v2.bootstrap.identity;

import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.identity.domain.*;
import com.feige.v2.identity.port.StudentVerificationRepository.Slot;
import com.feige.v2.identity.port.VerificationEvidencePort.FrozenEvidence;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.identity.JooqStudentVerificationRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VerificationEvidenceTransactionsIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    DSLContext dsl;
    JooqUnitOfWork tx;
    JooqStudentVerificationRepository repo;
    static final Instant NOW = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

    @BeforeAll void setup() {
        var ds = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(ds)).isGreaterThanOrEqualTo(194);
        dsl = V2TestSchemas.transactionalDsl(ds);
        tx = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(ds, dsl, tx, "verify_evidence_probe");
        repo = new JooqStudentVerificationRepository(dsl, new AesGcmCipher(new byte[32]));
    }

    StudentVerification submit(long school, PublicId account, String number) {
        var id = PublicId.random();
        return StudentVerification.submit(id, account, school, VerificationType.STUDENT_CARD, VerificationSource.MANUAL_REVIEW,
                new StudentNumberFingerprint("digest", number, "123***456"), "stage/" + id.value(), 1L, NOW, IdentityPolicy.standard());
    }

    Slot slot(StudentVerification target) {
        return new Slot(PublicId.random(), target.schoolId(), target.verificationId(), 1L, target.evidenceRef(),
                "verification-sealed/" + target.verificationId().value(), "STAGED", NOW.plusSeconds(60), NOW.plusSeconds(600));
    }

    @Test void failedConfirmationRollsBackPointerAndVersionThenRetrySucceeds() {
        var pending = repo.insert(submit(501, PublicId.random(), "a".repeat(64)));
        Slot staged = slot(pending);
        repo.insertSlot(staged);
        var ready = pending.withMaterial(new StudentVerification.Material(StudentVerification.Progress.READY, 1, 1L, null));
        var frozen = new FrozenEvidence(12, "image/png", "b".repeat(64), NOW);
        assertThatThrownBy(() -> tx.inTransaction(() -> {
            repo.update(ready, 1);
            repo.confirmSlot(staged, frozen);
            throw new IllegalStateException("injected after evidence writes");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(repo.findById(pending.verificationId()).orElseThrow().version()).isOne();
        assertThat(repo.slot(501,pending.verificationId(),1).orElseThrow().status()).isEqualTo("STAGED");
        tx.inTransaction(() -> { repo.update(ready,1); repo.confirmSlot(staged,frozen); return null; });
        assertThat(repo.findById(pending.verificationId()).orElseThrow().material().ready()).isTrue();
        assertThat(repo.slot(501,pending.verificationId(),1).orElseThrow().status()).isEqualTo("CONFIRMED");
    }

    @Test void twoDecisionsRaceExactlyOneCommits() throws Exception {
        var created = repo.insert(submit(502, PublicId.random(), "c".repeat(64)));
        var ready = repo.update(created.withMaterial(new StudentVerification.Material(StudentVerification.Progress.READY,1,1L,null)),1);
        var start = new CyclicBarrier(2);
        Callable<Boolean> approve = () -> {
            start.await();
            try {
                tx.inTransaction(() -> repo.update(ready.approve(PublicId.random(), "已核验", NOW, IdentityPolicy.standard()), 2));
                return true;
            } catch (com.feige.v2.kernel.error.V2Exception raced) {
                assertThat(raced.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
                return false;
            }
        };
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(approve);
            var second = threads.submit(approve);
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
        }
    }

    @Test void unsweptExpiryReleasesOnlyTheMatchingSchoolAndKeepsHistory() {
        var account = PublicId.random();
        String number = "d".repeat(64);
        var old = repo.insert(submit(503, account, number));
        assertThatThrownBy(() -> repo.insert(submit(503, PublicId.random(), number))).isInstanceOfSatisfying(
            com.feige.v2.kernel.error.V2Exception.class, e -> assertThat(e.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.STUDENT_NUMBER_CONFLICT));
        repo.insert(submit(504, PublicId.random(), number));
        Instant after = NOW.plusSeconds(15L * 86400);
        tx.inTransaction(() -> {
            var expired = repo.expiredOccupants(503,account,number,after);
            assertThat(expired).singleElement().satisfies(v -> assertThat(v.verificationId()).isEqualTo(old.verificationId()));
            repo.update(expired.getFirst().expire(after),1);
            return repo.insert(submit(503,account,number));
        });
        assertThat(repo.findByAccountAndSchool(account,503)).hasSize(2);
    }

    @Test void scheduledWorkerDeletesMinioObjectsIndexedByMysqlAndReclaimsLateWrites() {
        try (var minio = new org.testcontainers.containers.GenericContainer<>(
                org.testcontainers.utility.DockerImageName.parse("minio/minio:RELEASE.2025-09-07T16-13-09Z"))
                .withCommand("server /data").withExposedPorts(9000)
                .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forHttp("/minio/health/live"))) {
            minio.start();
            var timeout = java.time.Duration.ofSeconds(5);
            var storage = new com.feige.v2.infrastructure.storage.S3BlobStorageAdapter(
                    new com.feige.v2.infrastructure.http.JdkHttpTransport(timeout,false),
                    "http://" + minio.getHost() + ":" + minio.getMappedPort(9000), "us-east-1", "cleanup-it",
                    "minioadmin", "minioadmin", timeout, timeout, com.feige.v2.kernel.time.TimeProvider.system(), null);
            storage.ensureBucket();
            var evidence = new com.feige.v2.infrastructure.storage.S3VerificationEvidenceAdapter(storage);
            var application = repo.insert(submit(506,PublicId.random(),"f".repeat(64)));
            var resumable = repo.insert(submit(509,PublicId.random(),"9".repeat(64)));
            repo.insertSlot(slot(resumable));
            var first = slot(application);
            repo.insertSlot(first);
            var second = new Slot(PublicId.random(),506, application.verificationId(),2,
                    "stage/second-" + application.verificationId(), "verification-sealed/second-" + application.verificationId(),
                    "STAGED", NOW.plusSeconds(620), NOW.plusSeconds(630));
            repo.insertSlot(second);
            var approved = repo.insert(submit(507,PublicId.random(),"7".repeat(64)));
            var approvedSlot = slot(approved);
            repo.insertSlot(approvedSlot);
            repo.confirmSlot(approvedSlot, new FrozenEvidence(1,"image/png","7".repeat(64),NOW));
            var ready = repo.update(approved.withMaterial(new StudentVerification.Material(
                    StudentVerification.Progress.READY,1,1L,null)),1);
            repo.update(ready.approve(PublicId.random(),"已核验",NOW,IdentityPolicy.standard(), NOW.plusSeconds(590)),2);
            var policies = org.mockito.Mockito.mock(com.feige.v2.identity.port.SchoolAccessPolicyRepository.class);
            org.mockito.Mockito.when(policies.findBySchoolId(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(
                    call -> java.util.Optional.of(SchoolAccessPolicy.initial(call.getArgument(0),NOW)));
            var clock = com.feige.v2.kernel.time.TimeProvider.mutable(NOW);
            var service = new com.feige.v2.identity.application.StudentVerificationApplicationService(repo,
                    org.mockito.Mockito.mock(),org.mockito.Mockito.mock(),policies,org.mockito.Mockito.mock(),
                    evidence,org.mockito.Mockito.mock(),org.mockito.Mockito.mock(),org.mockito.Mockito.mock(),
                    new com.feige.v2.identity.application.DomainEventFactory(clock),org.mockito.Mockito.mock(),IdentityPolicy.standard(),clock,tx);
            var worker = new com.feige.v2.bootstrap.event.VerificationEvidenceReclaimWorker(service);
            for (var item : java.util.List.of(first,second,approvedSlot)) {
                storage.put(item.stagingKey(),new byte[]{1});
                storage.put(item.sealedKey(),new byte[]{2});
            }
            clock.advance(java.time.Duration.ofSeconds(605));
            worker.reclaim();
            assertThat(storage.exists(first.stagingKey())).isFalse();
            assertThat(storage.exists(first.sealedKey())).isFalse();
            assertThat(storage.exists(second.stagingKey())).isTrue();
            assertThat(repo.findById(approved.verificationId()).orElseThrow().status().name()).isEqualTo("EXPIRED");
            assertThat(storage.exists(approvedSlot.sealedKey())).isTrue();
            var actor = com.feige.v2.contracts.tenant.ActiveTenant.of(509,resumable.accountId());
            var ctx = com.feige.v2.identity.application.RequestContext.of("resume-after-purge");
            var replacement = service.reissueEvidenceUpload(actor,ctx,resumable.verificationId(),resumable.version(),1L);
            assertThat(replacement.evidenceVersion()).isEqualTo(2);
            assertThatThrownBy(() -> service.reissueEvidenceUpload(actor,ctx,resumable.verificationId(),resumable.version(),1L))
                    .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
            var png = new java.io.ByteArrayOutputStream();
            try {
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
            } catch (java.io.IOException unexpected) { throw new java.io.UncheckedIOException(unexpected); }
            service.storeProxiedEvidence(actor,ctx,resumable.verificationId(),2L,png.toByteArray());
            assertThat(service.confirmEvidence(actor,ctx,resumable.verificationId(),2,replacement.version()).material().ready()).isTrue();
            // An already-in-flight external write can finish after deletion. Persistent tombstones are rechecked.
            storage.put(first.sealedKey(),new byte[]{3});
            clock.advance(java.time.Duration.ofDays(2));
            worker.reclaim();
            assertThat(storage.exists(first.sealedKey())).isFalse();
            assertThat(storage.exists(second.stagingKey())).isFalse();
            assertThat(storage.exists(second.sealedKey())).isFalse();
            clock.advance(IdentityPolicy.standard().accountDataRetention());
            worker.reclaim();
            assertThat(storage.exists(approvedSlot.stagingKey())).isFalse();
            assertThat(storage.exists(approvedSlot.sealedKey())).isFalse();
            var cleared = repo.findById(approved.verificationId()).orElseThrow();
            assertThat(cleared.status().name()).isEqualTo("EXPIRED");
            assertThat(cleared.material().progress().name()).isEqualTo("PURGED");
            assertThat(cleared.material().ready()).isFalse();
            assertThat(cleared.material().reviewedVersion()).isEqualTo(1L);
        }
    }

    @Test void mfaOutcomeSurvivesReviewDenialAndReplayUsesTheCommittedDecision() {
        long school = 510;
        var applicant = repo.insert(submit(school, PublicId.random(), "a9".repeat(32)));
        var actor = new com.feige.v2.contracts.tenant.ActiveTenant(PublicId.random(),school,school,
                com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN,1L,java.util.Set.of());
        var ctx = com.feige.v2.identity.application.RequestContext.of("review-accounting-" + actor.actorId().value())
                .withIdempotencyKey(com.feige.v2.contracts.idempotency.IdempotencyKey.of("review-accounting-0123"));
        var clock = com.feige.v2.kernel.time.TimeProvider.mutable(NOW);
        var cipher = new AesGcmCipher(new byte[32]);
        var audit = new com.feige.v2.infrastructure.db.JooqAuditTrail(dsl,cipher);
        var keys = new com.feige.v2.infrastructure.db.JooqIdempotentRequestLog(dsl,cipher,java.time.Duration.ofDays(1));
        var states = new com.feige.v2.infrastructure.db.identity.JooqLoginStateRepository(dsl);
        var accounts = org.mockito.Mockito.mock(com.feige.v2.identity.port.AccountRepository.class);
        var account = org.mockito.Mockito.mock(Account.class);
        org.mockito.Mockito.when(accounts.findById(actor.actorId())).thenReturn(java.util.Optional.of(account));
        org.mockito.Mockito.when(account.mfaEnrolled()).thenReturn(true);
        org.mockito.Mockito.when(account.accountId()).thenReturn(actor.actorId());
        org.mockito.Mockito.when(account.tenantId()).thenReturn(school);
        org.mockito.Mockito.when(account.mfaSecretRef()).thenReturn("test-factor");
        var otp = org.mockito.Mockito.mock(com.feige.v2.identity.port.OtpPort.class);
        org.mockito.Mockito.when(otp.verify(org.mockito.ArgumentMatchers.eq("test-factor"),
                org.mockito.ArgumentMatchers.eq("accepted-fixture"), org.mockito.ArgumentMatchers.any())).thenReturn(true);
        var policy = new LoginLockPolicy(3,java.time.Duration.ofMinutes(1));
        var mfa = new com.feige.v2.identity.application.AdminMfaService(accounts,org.mockito.Mockito.mock(),org.mockito.Mockito.mock(),
                otp,audit,clock,java.time.Duration.ofMinutes(1),states,policy);
        var policies = org.mockito.Mockito.mock(com.feige.v2.identity.port.SchoolAccessPolicyRepository.class);
        org.mockito.Mockito.when(policies.findBySchoolId(school)).thenReturn(java.util.Optional.of(SchoolAccessPolicy.initial(school,NOW)));
        var codec = new com.feige.v2.infrastructure.event.JacksonEventCodec(cipher);
        var outbox = new com.feige.v2.infrastructure.db.OutboxRepositoryJooq(dsl,codec,5);
        var events = new com.feige.v2.infrastructure.event.OutboxAppenders.ForIdentity(
                new com.feige.v2.infrastructure.event.OutboxAppenders.Appender(outbox,codec,clock));
        var service = new com.feige.v2.identity.application.StudentVerificationApplicationService(repo,accounts,org.mockito.Mockito.mock(),
                policies,org.mockito.Mockito.mock(),org.mockito.Mockito.mock(),audit,keys,events,
                new com.feige.v2.identity.application.DomainEventFactory(clock),mfa,IdentityPolicy.standard(),clock,tx);
        var decision = com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewDecision.REJECT;
        var deny = new com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand(
                applicant.verificationId(),decision,"需补材料",1,"denied-fixture");
        var accept = new com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand(
                applicant.verificationId(),decision,"需补材料",1,"accepted-fixture");
        String key = ctx.scopedIdempotencyKey(actor.actorId(),"verification.review." + school);
        // 用固定初值覆盖锁定边界；所有 OTP 结果均来自测试验证器。
        states.recordFailure(actor.actorId(),school,policy,NOW);
        assertThatThrownBy(() -> service.review(actor,ctx,deny)).isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                e -> assertThat(e.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.AUTH_MFA_INVALID));
        var counted = states.findByAccount(actor.actorId()).orElseThrow();
        assertThat(counted.failedAttempts()).isEqualTo(2);
        assertThat(counted.isLockedAt(NOW)).isFalse();
        assertThat(auditCount(ctx.traceId(),"mfa.STUDENT_VERIFICATION_REVIEW","DENIED")).isOne();
        assertThatThrownBy(() -> service.review(actor,ctx,deny)).isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                e -> assertThat(e.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.AUTH_MFA_INVALID));
        var locked = states.findByAccount(actor.actorId()).orElseThrow();
        assertThat(locked.failedAttempts()).isZero();
        assertThat(locked.lockedUntil()).isEqualTo(NOW.plus(policy.lockDuration()));
        assertThat(locked.isLockedAt(NOW)).isTrue();
        assertThat(keys.find(key)).isEmpty();
        assertThat(repo.findById(applicant.verificationId()).orElseThrow()).isEqualTo(applicant);
        assertThat(auditCount(ctx.traceId(),"mfa.STUDENT_VERIFICATION_REVIEW","DENIED")).isEqualTo(2);
        assertThatThrownBy(() -> service.review(actor,ctx,accept)).isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                e -> assertThat(e.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.AUTH_MFA_INVALID));
        assertThat(auditCount(ctx.traceId(),"mfa.STUDENT_VERIFICATION_REVIEW","DENIED")).isEqualTo(3);
        assertThat(keys.find(key)).isEmpty();
        clock.advance(policy.lockDuration().plusSeconds(1));
        java.util.function.Consumer<StudentVerification> operation = saved -> audit.allow(actor,"VERIFICATION_REJECT","student_verification",
                saved.verificationId().value(),"需补材料",clock.now(),ctx.traceId());
        var saved = service.review(actor,ctx,accept,operation);
        assertThat(service.review(actor,ctx,accept,operation)).isEqualTo(saved);
        var changed = new com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand(
                applicant.verificationId(),decision,"其他原因",1,"accepted-fixture");
        assertThatThrownBy(() -> service.review(actor,ctx,changed,operation)).isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                e -> assertThat(e.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED));
        assertThat(saved.status().name()).isEqualTo("REJECTED");
        assertThat(auditCount(ctx.traceId(),"VERIFICATION_REJECT","ALLOWED")).isOne();
        assertThat(auditCount(ctx.traceId(),"mfa.STUDENT_VERIFICATION_REVIEW","ALLOWED")).isOne();
        org.mockito.Mockito.verify(otp).verify(org.mockito.ArgumentMatchers.eq("test-factor"),
                org.mockito.ArgumentMatchers.eq("accepted-fixture"),org.mockito.ArgumentMatchers.any());
        assertThat(dsl.fetchOne("SELECT COUNT(*) FROM outbox_event WHERE trace_id=?",ctx.traceId()).get(0,Integer.class)).isOne();
    }

    private int auditCount(String trace, String action, String outcome) {
        return dsl.fetchOne("SELECT COUNT(*) FROM operation_audit WHERE trace_id=? AND action=? AND outcome=?",
                trace,action,outcome).get(0,Integer.class);
    }

    @Test void retentionScheduleDoesNotPostponeUnconfirmedSlots() {
        var pending = repo.insert(submit(508,PublicId.random(),"8".repeat(64)));
        var staged = slot(pending);
        repo.insertSlot(staged);
        repo.schedulePurge(508, pending.verificationId(), NOW.plus(IdentityPolicy.standard().accountDataRetention()));
        assertThat(repo.dueSlots(NOW.plusSeconds(605),100)).anyMatch(s -> s.id().equals(staged.id()));
    }

    @Test void cleanupClaimsSurviveFailureAndCheckLateObjectWrites() {
        var pending = repo.insert(submit(505,PublicId.random(),"e".repeat(64)));
        var staged = slot(pending);
        repo.insertSlot(staged);
        assertThat(repo.claimPurge(staged, NOW)).isFalse();
        Instant when = NOW.plusSeconds(605);
        assertThat(repo.claimPurge(staged, when)).isTrue();
        assertThat(repo.claimPurge(staged, when)).isFalse();
        repo.retryPurge(staged, when.plusSeconds(30));
        assertThat(repo.claimPurge(staged, when.plusSeconds(30))).isTrue();
        repo.completePurge(staged);
        assertThatThrownBy(() -> repo.confirmSlot(staged,new FrozenEvidence(12,"image/png","f".repeat(64),when)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(repo.dueSlots(when.plusSeconds(2*86400),100)).anyMatch(s -> s.id().equals(staged.id()));
    }
}
