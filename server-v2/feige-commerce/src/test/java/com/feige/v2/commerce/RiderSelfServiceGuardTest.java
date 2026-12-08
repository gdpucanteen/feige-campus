package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.EligibilityView;
import com.feige.v2.commerce.application.RiderApplicationService.RiderProfileView;
import com.feige.v2.commerce.application.RiderApplicationService.SubmitDocuments;
import com.feige.v2.commerce.application.RiderApplicationService.UpdateRiderProfile;
import com.feige.v2.commerce.application.RiderApplicationService.WithdrawDocuments;
import com.feige.v2.commerce.application.RiderApplicationService.DocumentSubmission;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 骑手自助档案的越权面回归（V1 privilege escalation 的结构性修复）。
 *
 * <p>这份测试要证明的不是"某个 if 写对了"，而是<b>没有可写的通道</b>：
 * 自助建档出来的行资质恒为 BASIC 且永不自带审批时刻；对已审批 PRO 骑手的自助改写不会动那半区；
 * 连"提交材料"这条最容易顺手带上 qualification_level 的路径也一样。
 * 只要有人日后给 {@code RiderSelfService} 加一个资质字段，本文件的断言就会立刻变红。
 *
 * <p>{@link RiderApplicationService} 的写路径全部落在带条件的更新上，因此还顺带验证了
 * "平台侧刚改过档案行时，拿着旧快照的自助写入必须失败"。
 */
class RiderSelfServiceGuardTest {

    @Test
    void schoolDenialLeavesRiderApplicationAndTrainingFactsEmpty() {
        var seen = new java.util.ArrayList<com.feige.v2.contracts.access.BusinessAction>();
        service.setActionDecisions(request -> {
            assertThat(request.actor()).isEqualTo(actor());
            seen.add(request.action());
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().unverified, 1);
        });
        assertDenied(() -> service.trainingExamCatalog(actor()), ErrorCode.SCHOOL_ACTION_DENIED);
        assertDenied(() -> service.submitTrainingExam(actor(), "current", List.of()), ErrorCode.SCHOOL_ACTION_DENIED);
        assertDenied(() -> service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, true)), ErrorCode.SCHOOL_ACTION_DENIED);
        assertThat(profiles.findByRider(TENANT, rider)).isEmpty();
        assertThat(profiles.findTrainingPassedAt(TENANT, rider)).isEmpty();
        assertThat(seen).containsExactly(com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_TRAINING_READ,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_TRAINING_SUBMIT,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_APPLY);
    }


    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-19T09:00:00Z");
    private static final Instant APPROVED_AT = T0.minusSeconds(86_400);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.RiderProfiles profiles = new CommerceFakes.RiderProfiles();
    private final CommerceFakes.RiderDocuments documents = new CommerceFakes.RiderDocuments();
    private final CommerceFakes.Riders eligibility = new CommerceFakes.Riders(2, 5_000);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.EvidenceMedia media = new CommerceFakes.EvidenceMedia();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final RiderApplicationService service = new RiderApplicationService(profiles, documents, eligibility,
            orders, media, events, identifiers, time, "terms-2026-v1");

    private final PublicId rider = PublicId.random();

    @Test
    @DisplayName("自助建档只能得到 BASIC + 未审批 + 停用期为空，且状态是派生的 PENDING")
    void enrollCannotBringItsOwnApproval() {
        RiderProfileView view = service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑", "西苑"),
                RiderSelfService.VehicleType.ELECTRIC, true));

        assertThat(view.state()).isEqualTo(RiderProfile.State.PENDING);
        assertThat(view.online()).isTrue();
        assertThat(view.serviceAreas()).containsExactly("东苑", "西苑");

        RiderQualification platformHalf = stored().qualification();
        assertThat(platformHalf.level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(platformHalf.approved()).as("自助建档不得自带审批时刻").isFalse();
        assertThat(platformHalf.approvedBy()).isNull();
        assertThat(platformHalf.suspendedUntil()).isNull();
    }

    @Test
    @DisplayName("对已审批 PRO 骑手的自助改写只动自助五列")
    void selfServiceUpdateLeavesQualificationAlone() {
        profiles.put(platformRow(RiderQualification.Level.PRO, APPROVED_AT, null, 4L));

        RiderProfileView view = service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("南门"),
                RiderSelfService.VehicleType.ON_FOOT, false));

        RiderProfile after = stored();
        assertThat(view.state()).isEqualTo(RiderProfile.State.ACTIVE);
        assertThat(after.qualification().level()).isEqualTo(RiderQualification.Level.PRO);
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
        assertThat(after.selfService().serviceAreas()).containsExactly("南门");
        assertThat(after.selfService().version()).isEqualTo(5L);
    }

    @Test
    @DisplayName("停用期内状态是 SUSPENDED；停用期已过又回到 ACTIVE")
    void stateIsDerivedFromTimeFacts() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, T0.plusSeconds(60), 2L));
        assertThat(service.myProfile(actor()).state()).isEqualTo(RiderProfile.State.SUSPENDED);

        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, T0.minusSeconds(1), 2L));
        assertThat(service.myProfile(actor()).state()).isEqualTo(RiderProfile.State.ACTIVE);
    }

    @Test
    @DisplayName("没有档案行时 myProfile 是 404，不当成空档案返回一个假视图")
    void missingProfileIsNotFound() {
        assertDenied(() -> service.myProfile(actor()), ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("并发改写不丢写：最终版本恰好等于成功次数 + 建行那一版")
    void concurrentUpdatesAreArbitratedByCas() throws Exception {
        service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, false));

        AtomicInteger conflicts = new AtomicInteger();
        AtomicInteger succeeded = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int ignored = 0; ignored < 2; ignored++) {
                pool.execute(() -> {
                    ready.countDown();
                    await(start);
                    try {
                        service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("竞争区域"),
                                RiderSelfService.VehicleType.CAR, true));
                        succeeded.incrementAndGet();
                    } catch (V2Exception failure) {
                        if (failure.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                            conflicts.incrementAndGet();
                        }
                    }
                });
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }

        // 真正的性质是"没有丢写"：无论两个线程怎么交错，每一次成功的写入都留下一个版本，
        // 而失败的一方必须收到乐观锁冲突而不是静默覆盖。
        assertThat(succeeded.get() + conflicts.get()).isEqualTo(2);
        assertThat(succeeded.get()).as("至少一次写得进").isPositive();
        assertThat(stored().selfService().version()).isEqualTo(1L + succeeded.get());
        assertThat(stored().selfService().serviceAreas()).containsExactly("竞争区域");
    }

    @Test
    @DisplayName("提交材料顺带接受条款；再提交同类型是整行替换而不是多出一行")
    void documentsAreReplacedNotDuplicated() {
        profiles.put(platformRow(RiderQualification.Level.VERIFIED, APPROVED_AT, null, 3L));
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        media.publish(TENANT, first, rider, "sha-first");
        media.publish(TENANT, second, rider, "sha-second");
        profiles.markTrainingPassedForTest(rider, T0); // V91：提交材料前必须已通过规则培训考试

        EligibilityView afterFirst = service.submitDocuments(actor(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, first)), "terms-2026-v1"));
        assertThat(afterFirst.submittedDocuments()).containsExactly(RiderDocument.Type.ID_CARD);
        assertThat(afterFirst.acceptedTermsVersion()).isEqualTo("terms-2026-v1");
        assertThat(afterFirst.evaluatedAt()).isEqualTo(T0);

        service.submitDocuments(actor(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, second)), "terms-2026-v1"));
        assertThat(documents.size()).isEqualTo(1);
        assertThat(documents.findByRider(TENANT, rider).getFirst().mediaId()).isEqualTo(second);
        assertThat(documents.findByRider(TENANT, rider).getFirst().version()).isEqualTo(2L);
    }

    @Test
    void riderDocumentMediaValidationAndReferenceWriteShareTransaction() {
        profiles.put(platformRow(RiderQualification.Level.VERIFIED, APPROVED_AT, null, 3L));
        profiles.markTrainingPassedForTest(rider, T0);
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, rider, "sha-transaction");
        java.util.concurrent.atomic.AtomicBoolean inTransaction = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean mediaCheckWasTransactional = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger transactions = new java.util.concurrent.atomic.AtomicInteger();
        var unitOfWork = new com.feige.v2.kernel.tx.UnitOfWork() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> action) {
                transactions.incrementAndGet();
                inTransaction.set(true);
                try {
                    return action.get();
                } finally {
                    inTransaction.set(false);
                }
            }
        };
        var lockingMedia = new com.feige.v2.commerce.port.ErrandEvidenceMediaPort() {
            @Override
            public MediaFacts requireUsableEvidence(long tenantId, PublicId id, PublicId uploaderId) {
                mediaCheckWasTransactional.set(inTransaction.get());
                return media.requireUsableEvidence(tenantId, id, uploaderId);
            }

            @Override
            public java.util.Optional<MediaFacts> findFacts(long tenantId, PublicId id) {
                return media.findFacts(tenantId, id);
            }
        };
        var transactionalService = new RiderApplicationService(profiles, documents, eligibility, orders,
                lockingMedia, events, identifiers, time, "terms-2026-v1");
        transactionalService.setUnitOfWork(unitOfWork);

        transactionalService.submitDocuments(actor(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, mediaId)), "terms-2026-v1"));

        assertThat(transactions.get()).isEqualTo(1);
        assertThat(mediaCheckWasTransactional.get()).isTrue();
        assertThat(documents.findByRider(TENANT, rider)).hasSize(1);
    }

    @Test
    @DisplayName("材料提交不会顺手清空已设置的服务区域（只写条款列）")
    void submitDocumentsKeepsSelfServiceFields() {
        service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑", "图书馆"),
                RiderSelfService.VehicleType.BICYCLE, true));

        PublicId studentCard = PublicId.random();
        media.publish(TENANT, studentCard, rider, "sha-sc");
        profiles.markTrainingPassedForTest(rider, T0); // V91：提交材料前必须已通过规则培训考试
        service.submitDocuments(actor(), new SubmitDocuments(List.of(new DocumentSubmission(
                RiderDocument.Type.STUDENT_CARD, studentCard)), "terms-2026-v1"));

        RiderSelfService after = stored().selfService();
        assertThat(after.serviceAreas()).containsExactly("东苑", "图书馆");
        assertThat(after.vehicleType()).isEqualTo(RiderSelfService.VehicleType.BICYCLE);
        assertThat(after.online()).isTrue();
        assertThat(after.acceptedTermsVersion()).isEqualTo("terms-2026-v1");
    }

    @Test
    @DisplayName("撤回后材料从清单里消失；再撤回一次是 404 而不是静默成功")
    void withdrawnDocumentsLeaveTheSubmittedList() {
        PublicId sc = PublicId.random();
        PublicId vl = PublicId.random();
        media.publish(TENANT, sc, rider, "sha-sc2");
        media.publish(TENANT, vl, rider, "sha-vl");
        profiles.markTrainingPassedForTest(rider, T0); // V91：提交材料前必须已通过规则培训考试
        service.submitDocuments(actor(), new SubmitDocuments(List.of(
                new DocumentSubmission(RiderDocument.Type.STUDENT_CARD, sc),
                new DocumentSubmission(RiderDocument.Type.VEHICLE_LICENSE, vl)), "terms-2026-v1"));

        EligibilityView before = service.myEligibility(actor());
        assertThat(before.submittedDocuments()).containsExactly(RiderDocument.Type.STUDENT_CARD,
                RiderDocument.Type.VEHICLE_LICENSE);

        assertThat(service.withdrawDocuments(actor(), new WithdrawDocuments(
                List.of(RiderDocument.Type.STUDENT_CARD)))).isEqualTo(1);
        assertThat(service.myEligibility(actor()).submittedDocuments())
                .containsExactly(RiderDocument.Type.VEHICLE_LICENSE);

        assertDenied(() -> service.withdrawDocuments(actor(), new WithdrawDocuments(
                List.of(RiderDocument.Type.STUDENT_CARD))), ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("完全没有档案时 eligibility 不 404：无档案本身就是一个正常答案（RIDER_INACTIVE）")
    void eligibilityAnswersWithoutProfile() {
        eligibility.decide(rider, RiderEligibility.Decision.RIDER_INACTIVE);

        EligibilityView view = service.myEligibility(actor());

        assertThat(view.eligible()).isFalse();
        assertThat(view.decision()).isEqualTo(RiderEligibility.Decision.RIDER_INACTIVE);
        assertThat(view.reasons()).singleElement().asString().contains("RIDER_INACTIVE");
        assertThat(view.submittedDocuments()).isEmpty();
        assertThat(view.acceptedTermsVersion()).isNull();
    }

    @Test
    @DisplayName("命令入参在构造期收紧：空区域、缺出行方式、同类型重复提交都进不了用例")
    void commandRecordsRejectUnusableInput() {
        assertDenied(() -> service.updateMyProfile(actor(), new UpdateRiderProfile(List.of(),
                RiderSelfService.VehicleType.BICYCLE, false)), ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑"), null, false)),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.submitDocuments(actor(), new SubmitDocuments(List.of(
                new DocumentSubmission(RiderDocument.Type.ID_CARD, PublicId.random()),
                new DocumentSubmission(RiderDocument.Type.ID_CARD, PublicId.random())), "terms-2026-v1")),
                ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.submitDocuments(actor(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, PublicId.random())), "   ")),
                ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("服务区域含逗号会被拒：CSV 落库时分隔符必须唯一")
    void serviceAreasMustNotContainSeparator() {
        assertDenied(() -> service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东门,西门"),
                RiderSelfService.VehicleType.BICYCLE, false)), ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("V91 培训考试门禁：未通过培训提交材料被拒；<80 分不落库；>=80 分通过后可提交")
    void trainingExamGateGuardsDocumentSubmission() {
        // 先建档（markTrainingPassed 要求行存在，与生产同口径）
        service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, true));

        // 未通过培训：提交材料直接被后端闸拦下
        assertDenied(() -> service.submitDocuments(actor(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, PublicId.random())), "terms-2026-v1")),
                ErrorCode.VALIDATION_FAILED);

        var exam = service.trainingExamCatalog(actor());
        int[] correctOptions = {1, 1, 1, 1, 2, 1, 2, 1, 2, 2, 1, 1, 1, 2, 2, 1, 1, 2, 1, 1};
        List<RiderApplicationService.TrainingExamAnswer> failingAnswers = exam.questionIds().stream()
                .map(id -> new RiderApplicationService.TrainingExamAnswer(id, 0)).toList();

        assertDenied(() -> service.submitTrainingExam(actor(), exam.examVersion() + "-old", failingAnswers),
                ErrorCode.CONFLICT);
        List<RiderApplicationService.TrainingExamAnswer> duplicateAnswers =
                new java.util.ArrayList<>(failingAnswers);
        duplicateAnswers.set(19, new RiderApplicationService.TrainingExamAnswer(exam.questionIds().get(0), 0));
        assertDenied(() -> service.submitTrainingExam(actor(), exam.examVersion(), duplicateAnswers),
                ErrorCode.VALIDATION_FAILED);
        List<RiderApplicationService.TrainingExamAnswer> outOfRangeAnswers =
                new java.util.ArrayList<>(failingAnswers);
        outOfRangeAnswers.set(0, new RiderApplicationService.TrainingExamAnswer(exam.questionIds().get(0), 4));
        assertDenied(() -> service.submitTrainingExam(actor(), exam.examVersion(), outOfRangeAnswers),
                ErrorCode.VALIDATION_FAILED);

        // 未达及格线：服务端返回判分并留作答事实，但不落通过闸。
        RiderApplicationService.TrainingExamResult failed = service.submitTrainingExam(actor(), exam.examVersion(),
                failingAnswers);
        assertThat(failed.passed()).isFalse();
        assertThat(failed.score()).isZero();
        assertThat(profiles.findTrainingPassedAt(TENANT, rider)).isEmpty();
        assertThat(profiles.trainingAttempt(rider)).isPresent();

        // 16/20 正确：服务端计算 80 分并落版本、答案和通过事实。
        List<RiderApplicationService.TrainingExamAnswer> passingAnswers = java.util.stream.IntStream.range(0, 20)
                .mapToObj(index -> new RiderApplicationService.TrainingExamAnswer(exam.questionIds().get(index),
                        index < 16 ? correctOptions[index] : 0))
                .toList();
        RiderApplicationService.TrainingExamResult passed = service.submitTrainingExam(actor(), exam.examVersion(),
                passingAnswers);
        assertThat(passed.passed()).isTrue();
        assertThat(passed.score()).isEqualTo(80);
        assertThat(passed.passedAt()).isEqualTo(T0);
        assertThat(profiles.findTrainingPassedAt(TENANT, rider)).contains(T0);
        assertThat(profiles.trainingAttempt(rider)).get()
                .extracting(CommerceFakes.RiderProfiles.TrainingAttemptFact::examVersion)
                .isEqualTo(exam.examVersion());

        // 重考是幂等空操作，不抛冲突
        RiderApplicationService.TrainingExamResult again = service.submitTrainingExam(actor(), exam.examVersion(),
                passingAnswers);
        assertThat(again.passedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("首次骑手可先参加考试：仅创建待审未上线档案，不替用户同意条款")
    void firstTimeApplicantCanTakeTrainingExamBeforeEnrollment() {
        var exam = service.trainingExamCatalog(actor());
        assertThat(profiles.findByRider(TENANT, rider)).isEmpty();

        assertDenied(() -> service.submitTrainingExam(actor(), exam.examVersion() + "-stale", List.of()),
                ErrorCode.CONFLICT);
        assertThat(profiles.findByRider(TENANT, rider)).as("过期题版不得创建骑手档案").isEmpty();

        int[] correctOptions = {1, 1, 1, 1, 2, 1, 2, 1, 2, 2, 1, 1, 1, 2, 2, 1, 1, 2, 1, 1};
        List<RiderApplicationService.TrainingExamAnswer> answers = java.util.stream.IntStream.range(0, 20)
                .mapToObj(index -> new RiderApplicationService.TrainingExamAnswer(exam.questionIds().get(index),
                        correctOptions[index]))
                .toList();

        RiderApplicationService.TrainingExamResult result = service.submitTrainingExam(actor(), exam.examVersion(),
                answers);

        assertThat(result.passed()).isTrue();
        assertThat(result.score()).isEqualTo(100);
        assertThat(profiles.findTrainingPassedAt(TENANT, rider)).contains(T0);
        RiderProfile created = stored();
        assertThat(created.stateAt(T0)).isEqualTo(RiderProfile.State.PENDING);
        assertThat(created.selfService().online()).isFalse();
        assertThat(created.selfService().acceptedTermsVersion()).isNull();
        assertThat(created.selfService().serviceAreas()).isEmpty();
        assertThat(created.qualification().level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(created.qualification().approved()).isFalse();
    }

    @Test
    @DisplayName("新设备读取考试目录时仍识别没有题版快照的历史通过记录")
    void trainingCatalogReportsLegacyPassFact() {
        service.updateMyProfile(actor(), new UpdateRiderProfile(List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, true));
        profiles.markTrainingPassedForTest(rider, APPROVED_AT);

        var catalog = service.trainingExamCatalog(actor());

        assertThat(catalog.passed()).isTrue();
        assertThat(profiles.trainingAttempt(rider)).isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    /** 平台侧建好的档案行：资质/审批/停用三项都是平台事实，只有测试能这样造出来。 */
    private RiderProfile platformRow(RiderQualification.Level level, Instant approvedAt, Instant suspendedUntil,
                                     long version) {
        RiderSelfService selfService = new RiderSelfService(rider, TENANT, List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, false, null, T0.minusSeconds(60), version);
        return new RiderProfile(selfService, new RiderQualification(level, null, null, null, approvedAt,
                approvedAt == null ? null : PublicId.random(), suspendedUntil));
    }

    private RiderProfile stored() {
        return profiles.findByRider(TENANT, rider).orElseThrow(() -> new AssertionError("档案行不存在"));
    }

    private ActiveTenant actor() {
        return new ActiveTenant(rider, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
