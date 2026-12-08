package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.RiderProfileView;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 骑手审批 / 停用的平台半区写路径（P0-1）。
 *
 * <p>这一组断言钉的是"审批这件事本身不会说谎"：
 * <ul>
 *   <li>审批必须真的落 {@code approved_at}，且派生态当场从 {@code PENDING} 变 {@code ACTIVE}
 *       ——这是跑腿供给侧从"永远待审"变成"可接单"的唯一通道；</li>
 *   <li>重复审批是 <b>409</b> 而不是"又成功一次"：把已审批报成审批成功，会让审计记下一次
 *       从未发生的审批，也会让 {@code approved_by} 被悄悄改写成后一个操作者；</li>
 *   <li>停用只能作用于已审批档案——待审档案的停用事实是"谁也看不见、解除时也无从下手"的隐形行；</li>
 *   <li>解除停用走 {@code suspendedUntil = null}，不另设"解除"端点（两个端点会各自演化出一半的语义）。</li>
 * </ul>
 *
 * <p>仓储谓词（{@code approved_at IS NULL} / {@code approved_at IS NOT NULL} + version）由
 * {@link CommerceFakes.RiderProfiles} 按同一语义实现；生产侧的那一份在
 * {@code JooqRiderProfileRepository}，两者必须同步——这一组断言漂移时先看是不是 fake 与 SQL 不同源。
 */
class RiderApprovalGuardTest {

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
    /** P3-29：本租户的校园区域（setAllowedZone 的区域名校验按它判"存在吗"）。 */
    private final CommerceFakes.ErrandCampusZones zones = new CommerceFakes.ErrandCampusZones();
    private final RiderApplicationService service = new RiderApplicationService(profiles, documents, eligibility,
            orders, media, events, identifiers, time, "terms-2026-v1");

    {
        // 装配根同一模式：compose 之后注入一次。测试里显式注入，否则 setAllowedZone 走
        // "校验缺失必须吵"的 500 分支（见 allowedZoneNoOpAndMissingService）。
        service.setCampusZoneService(zoneService());
    }

    private final PublicId rider = PublicId.random();

    @Test
    void schoolDenialOnPendingRiderPreventsAdminApproval() {
        var observedProfiles = spy(profiles);
        observedProfiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));
        var guardedService = new RiderApplicationService(observedProfiles, documents, eligibility, orders, media,
                events, identifiers, time, "terms-2026-v1");
        guardedService.setCampusZoneService(zoneService());
        guardedService.setActionDecisions(request -> {
            assertThat(request.actor().actorId()).isEqualTo(rider);
            assertThat(request.actor().tenantId()).isEqualTo(TENANT);
            assertThat(request.actor().role()).isEqualTo(ActorRole.STUDENT);
            assertThat(request.action()).isEqualTo(com.feige.v2.contracts.access.BusinessAction.ERRAND_RIDER_APPLY);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().verified, 2);
        });
        assertDenied(() -> guardedService.approve(admin(), rider, null), ErrorCode.SCHOOL_ACTION_DENIED);
        assertThat(observedProfiles.findByRider(TENANT, rider).orElseThrow().qualification().approvedAt()).isNull();
        verify(observedProfiles, never()).setApproval(anyLong(), any(), any(), any(), anyLong());
        assertThat(events.all()).isEmpty();
    }

    @Test
    @DisplayName("审批：待审 → 可接单（ACTIVE），approved_at/approved_by 落库且版本推进")
    void approveFlipsPendingToActive() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));

        RiderProfileView view = service.approve(admin(), rider, null);

        assertThat(view.state()).isEqualTo(RiderProfile.State.ACTIVE);
        RiderProfile after = stored();
        assertThat(after.qualification().approvedAt()).isEqualTo(T0);
        assertThat(after.qualification().approvedBy()).isNotNull();
        // 平台半区写入同样推进整行版本：两侧共用一个 version 列，不能被漏掉
        // （夹具从 version=1 起——RiderSelfService 不变量要求 ≥1；审批后整行推进到 2）
        assertThat(after.selfService().version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("审批：已审批再审批是 409，approved_by 不被悄悄改写、版本不动")
    void doubleApprovalIsConflictNotSuccess() {
        PublicId firstApprover = PublicId.random();
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L, firstApprover));

        assertDenied(() -> service.approve(admin(), rider, null), ErrorCode.CONFLICT);

        RiderProfile after = stored();
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
        assertThat(after.qualification().approvedBy()).isEqualTo(firstApprover);
        assertThat(after.selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("审批：没有档案行是 404，不会顺手给一个假档案审批")
    void approveMissingProfileIsNotFound() {
        assertDenied(() -> service.approve(admin(), rider, null), ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(profiles.findByRider(TENANT, rider)).isEmpty();
    }

    @Test
    @DisplayName("审批结果对自助读路径立即可见（不依赖缓存，也不依赖回读）")
    void approvalVisibleThroughReadPath() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));
        assertThat(service.myProfile(admin()).state()).isEqualTo(RiderProfile.State.PENDING);

        service.approve(admin(), rider, null);

        assertThat(service.myProfile(admin()).state()).isEqualTo(RiderProfile.State.ACTIVE);
    }

    @Test
    @DisplayName("停用：待审档案 409（否则会写下一条谁也看不见的停用事实）")
    void suspendRejectsPendingProfile() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));

        assertDenied(() -> service.suspend(admin(), rider, T0.plusSeconds(3_600)), ErrorCode.CONFLICT);

        assertThat(stored().qualification().suspendedUntil()).isNull();
    }

    @Test
    @DisplayName("停用：已审批档案可停用，派生态当场变 SUSPENDED")
    void suspendApprovedProfile() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 1L));
        Instant until = T0.plusSeconds(3_600);

        RiderProfileView view = service.suspend(admin(), rider, until);

        assertThat(view.state()).isEqualTo(RiderProfile.State.SUSPENDED);
        assertThat(stored().qualification().suspendedUntil()).isEqualTo(until);
    }

    @Test
    @DisplayName("停用：截止必须晚于当前时刻，拒绝'立刻过期'的静默解释")
    void suspendUntilMustBeInTheFuture() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 1L));

        assertDenied(() -> service.suspend(admin(), rider, T0.minusSeconds(1)), ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.suspend(admin(), rider, T0), ErrorCode.VALIDATION_FAILED);
        assertThat(stored().qualification().suspendedUntil()).isNull();
    }

    @Test
    @DisplayName("解除停用：suspendedUntil=null → 回到 ACTIVE（不另设解除端点）")
    void liftingSuspensionReturnsToActive() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, T0.plusSeconds(3_600), 1L));

        RiderProfileView view = service.suspend(admin(), rider, null);

        assertThat(view.state()).isEqualTo(RiderProfile.State.ACTIVE);
        assertThat(stored().qualification().suspendedUntil()).isNull();
    }

    // ------------------------------------------------------------------ P1-13 资质等级

    @Test
    @DisplayName("P1-13 资质：已审批档案 BASIC → VERIFIED 落库，版本推进且状态不变")
    void qualificationUpgradePersists() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        service.setQualification(admin(), rider, RiderQualification.Level.VERIFIED);

        RiderProfile after = stored();
        assertThat(after.qualification().level()).isEqualTo(RiderQualification.Level.VERIFIED);
        // 整行只有一个 version 列：平台半区写入同样推进它（否则下一次 CAS 全部失配）
        assertThat(after.selfService().version()).isEqualTo(5L);
        assertThat(after.stateAt(T0)).isEqualTo(RiderProfile.State.ACTIVE);
        // 审批事实不被顺手改写：改等级不是重新审批
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
    }

    @Test
    @DisplayName("P1-13 资质：降级同径（VERIFIED → BASIC），没有单独的降级端点")
    void qualificationDowngradePersists() {
        profiles.put(platformRow(RiderQualification.Level.PRO, APPROVED_AT, null, 7L));

        service.setQualification(admin(), rider, RiderQualification.Level.BASIC);

        assertThat(stored().qualification().level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(stored().selfService().version()).isEqualTo(8L);
    }

    @Test
    @DisplayName("P1-13 资质：待审档案 409——先审批再调等级，否则写下一条谁也看不见的等级")
    void qualificationRejectsPendingProfile() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 3L));

        assertDenied(() -> service.setQualification(admin(), rider, RiderQualification.Level.PRO),
                ErrorCode.CONFLICT);

        assertThat(stored().qualification().level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(stored().selfService().version()).isEqualTo(3L);
    }

    @Test
    @DisplayName("P1-13 资质：同级调整是空操作（版本不动、不报错），重复点击不该弹错误")
    void qualificationSameLevelIsNoOp() {
        profiles.put(platformRow(RiderQualification.Level.VERIFIED, APPROVED_AT, null, 6L));

        RiderProfileView view = service.setQualification(admin(), rider, RiderQualification.Level.VERIFIED);

        assertThat(stored().selfService().version()).isEqualTo(6L);
        assertThat(stored().qualification().level()).isEqualTo(RiderQualification.Level.VERIFIED);
        assertThat(view.state()).isEqualTo(RiderProfile.State.ACTIVE);
    }

    @Test
    @DisplayName("P1-13 资质：读到旧版本后库里已被并发改动 → 409（而不是把别人的改动覆盖掉）")
    void qualificationStaleVersionIsConflict() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        // 竞态替身：读路径落后一格（服务读到 version=4，库里已是 5——另一位管理员刚改过档案）。
        // 这比"直接把 expectVersion 写错"更真实：服务层唯一的失配来源就是读-写之间的那段时间。
        RiderApplicationService racing = new RiderApplicationService(new LaggingReadProfiles(profiles), documents,
                eligibility, orders, media, events, identifiers, time, "terms-2026-v1");

        assertDenied(() -> racing.setQualification(admin(), rider, RiderQualification.Level.PRO),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        // 并发方的事实原样保留：等级没被这次失败的请求顺手改写
        assertThat(stored().qualification().level()).isEqualTo(RiderQualification.Level.BASIC);
        assertThat(stored().selfService().version()).isEqualTo(4L);
    }

    /**
     * 读路径落后一格的档案替身：{@code findByRider} 交出库里那一行的"上一版"，
     * 其余方法原样委托。用来在单线程里复现"读-写之间有人改过"的竞态。
     */
    private static final class LaggingReadProfiles implements RiderProfileRepository {

        private final RiderProfileRepository delegate;

        private LaggingReadProfiles(RiderProfileRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public Optional<RiderProfile> findByRider(long tenantId, PublicId riderId) {
            return delegate.findByRider(tenantId, riderId).map(profile -> {
                RiderSelfService stale = new RiderSelfService(profile.selfService().riderId(),
                        profile.selfService().tenantId(), profile.selfService().serviceAreas(),
                        profile.selfService().vehicleType(), profile.selfService().online(),
                        profile.selfService().acceptedTermsVersion(), profile.selfService().updatedAt(),
                        profile.selfService().version() - 1);
                return new RiderProfile(stale, profile.qualification());
            });
        }

        @Override
        public boolean insert(RiderSelfService selfService) {
            return delegate.insert(selfService);
        }

        @Override
        public boolean compareAndSet(RiderSelfService next, RiderProfile.State expectedState, long expectVersion,
                                     Instant stateEvaluatedAt) {
            return delegate.compareAndSet(next, expectedState, expectVersion, stateEvaluatedAt);
        }

        @Override
        public CursorPage<RiderProfile> findAdminPage(long tenantId, RiderProfile.State state,
                                                      Instant stateEvaluatedAt, String cursor, int limit) {
            return delegate.findAdminPage(tenantId, state, stateEvaluatedAt, cursor, limit);
        }

        @Override
        public boolean setApproval(long tenantId, PublicId riderId, PublicId approvedBy, Instant approvedAt,
                                   long expectVersion) {
            return delegate.setApproval(tenantId, riderId, approvedBy, approvedAt, expectVersion);
        }

        @Override
        public boolean setSuspension(long tenantId, PublicId riderId, Instant suspendedUntil, long expectVersion) {
            return delegate.setSuspension(tenantId, riderId, suspendedUntil, expectVersion);
        }

        @Override
        public boolean setQualification(long tenantId, PublicId riderId, RiderQualification.Level level,
                                        long expectVersion) {
            return delegate.setQualification(tenantId, riderId, level, expectVersion);
        }

        @Override
        public boolean setServiceWindow(long tenantId, PublicId riderId, LocalTime activeFrom, LocalTime activeTo,
                                        long expectVersion) {
            return delegate.setServiceWindow(tenantId, riderId, activeFrom, activeTo, expectVersion);
        }

        @Override
        public boolean setAllowedZone(long tenantId, PublicId riderId, String allowedZone, long expectVersion) {
            return delegate.setAllowedZone(tenantId, riderId, allowedZone, expectVersion);
        }

        @Override
        public boolean setDenial(long tenantId, PublicId riderId, PublicId deniedBy, String deniedReason,
                                 Instant deniedAt, long expectVersion) {
            return delegate.setDenial(tenantId, riderId, deniedBy, deniedReason, deniedAt, expectVersion);
        }

        @Override
        public boolean clearDenial(long tenantId, PublicId riderId, Instant clearedAt, long expectVersion) {
            return delegate.clearDenial(tenantId, riderId, clearedAt, expectVersion);
        }

        @Override
        public java.util.Optional<Instant> findTrainingPassedAt(long tenantId, PublicId riderId) {
            return delegate.findTrainingPassedAt(tenantId, riderId);
        }

        @Override
        public java.util.Optional<Instant> recordTrainingAttempt(long tenantId, PublicId riderId, String examVersion,
                                                                 int score, String answerFactsJson,
                                                                 Instant attemptedAt, boolean passed) {
            return delegate.recordTrainingAttempt(tenantId, riderId, examVersion, score, answerFactsJson,
                    attemptedAt, passed);
        }
    }

    @Test
    @DisplayName("P1-13 资质：没有档案行是 404，不会顺手给一个假档案设等级")
    void qualificationMissingProfileIsNotFound() {
        assertDenied(() -> service.setQualification(admin(), rider, RiderQualification.Level.PRO),
                ErrorCode.RESOURCE_NOT_FOUND);
    }

    // ------------------------------------------------------------------ P3-29 可服务时段 / 可服务区域

    @Test
    @DisplayName("P3-29 时段：22:00–06:00 跨零点夜班窗口落库，版本推进且审批事实不动")
    void serviceWindowPersists() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        service.setServiceWindow(admin(), rider, LocalTime.of(22, 0), LocalTime.of(6, 0));

        RiderProfile after = stored();
        assertThat(after.qualification().activeFrom()).isEqualTo(LocalTime.of(22, 0));
        assertThat(after.qualification().activeTo()).isEqualTo(LocalTime.of(6, 0));
        assertThat(after.selfService().version()).isEqualTo(5L);
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
    }

    @Test
    @DisplayName("P3-29 时段：两端皆空 = 不限制（取消限制与配置时段同一条路）")
    void serviceWindowClearsToUnrestricted() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        service.setServiceWindow(admin(), rider, LocalTime.of(8, 0), LocalTime.of(22, 0));

        service.setServiceWindow(admin(), rider, null, null);

        RiderProfile after = stored();
        assertThat(after.qualification().activeFrom()).isNull();
        assertThat(after.qualification().activeTo()).isNull();
        assertThat(after.selfService().version()).isEqualTo(6L);
    }

    @Test
    @DisplayName("P3-29 时段：零宽窗口（from == to）400——它等于永关，而骑手侧无从归因")
    void serviceWindowRejectsZeroWidth() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        assertDenied(() -> service.setServiceWindow(admin(), rider, LocalTime.of(9, 0), LocalTime.of(9, 0)),
                ErrorCode.VALIDATION_FAILED);
        assertThat(stored().qualification().activeFrom()).isNull();
        assertThat(stored().selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("P3-29 时段：秒/纳秒非零 400——库里存得下、判定却只看到分钟")
    void serviceWindowRejectsSubMinute() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        assertDenied(() -> service.setServiceWindow(admin(), rider, LocalTime.of(22, 0, 30), LocalTime.of(6, 0)),
                ErrorCode.VALIDATION_FAILED);
        assertThat(stored().qualification().activeFrom()).isNull();
    }

    @Test
    @DisplayName("P3-29 时段：待审档案 409——先审批再配时段")
    void serviceWindowRejectsPendingProfile() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 3L));

        assertDenied(() -> service.setServiceWindow(admin(), rider, LocalTime.of(8, 0), LocalTime.of(22, 0)),
                ErrorCode.CONFLICT);
        assertThat(stored().selfService().version()).isEqualTo(3L);
    }

    @Test
    @DisplayName("P3-29 时段：读到旧版本后库里已被并发改动 → 409（不覆盖别人的时段）")
    void serviceWindowStaleVersionIsConflict() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        RiderApplicationService racing = new RiderApplicationService(new LaggingReadProfiles(profiles), documents,
                eligibility, orders, media, events, identifiers, time, "terms-2026-v1");

        assertDenied(() -> racing.setServiceWindow(admin(), rider, LocalTime.of(8, 0), LocalTime.of(22, 0)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(stored().qualification().activeFrom()).isNull();
        assertThat(stored().selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("P3-29 区域：已存在的区域名落库，版本推进；同级重复是空操作")
    void allowedZonePersists() {
        zones.put(zone("东区"));
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        service.setAllowedZone(admin(), rider, "东区");
        assertThat(stored().qualification().allowedZone()).isEqualTo("东区");
        assertThat(stored().selfService().version()).isEqualTo(5L);

        service.setAllowedZone(admin(), rider, "东区");
        assertThat(stored().selfService().version()).isEqualTo(5L);
    }

    @Test
    @DisplayName("P3-29 区域：写错区域名 400（本租户没有该名字）——否则骑手永远接不了单且无法自证")
    void allowedZoneRejectsUnknownName() {
        zones.put(zone("西区"));
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        assertDenied(() -> service.setAllowedZone(admin(), rider, "东区"), ErrorCode.VALIDATION_FAILED);
        assertThat(stored().qualification().allowedZone()).isNull();
        assertThat(stored().selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("P3-29 区域：空串/缺席 = 取消限制，与'从未配置'在库里是同一种事实")
    void allowedZoneClearsToUnrestricted() {
        zones.put(zone("东区"));
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        service.setAllowedZone(admin(), rider, "东区");

        service.setAllowedZone(admin(), rider, "   ");

        assertThat(stored().qualification().allowedZone()).isNull();
        assertThat(stored().selfService().version()).isEqualTo(6L);
    }

    @Test
    @DisplayName("P3-29 区域：本来就没有限制时空操作不报错；校园区域服务未注入则显式 500")
    void allowedZoneNoOpAndMissingService() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        // 本来无限制 + 传空 = 空操作，不需要区域服务在场
        service.setAllowedZone(admin(), rider, null);
        assertThat(stored().selfService().version()).isEqualTo(4L);

        // 真要写一个名字却没有注入校验服务：必须吵，不能静默跳过
        RiderApplicationService unwired = new RiderApplicationService(profiles, documents, eligibility,
                orders, media, events, identifiers, time, "terms-2026-v1");
        assertDenied(() -> unwired.setAllowedZone(admin(), rider, "东区"), ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("P3-29 区域：待审档案 409；没有档案行 404")
    void allowedZoneRejectsPendingAndMissing() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 3L));
        assertDenied(() -> service.setAllowedZone(admin(), rider, "东区"), ErrorCode.CONFLICT);

        profiles.clearAll();
        assertDenied(() -> service.setAllowedZone(admin(), rider, "东区"), ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("P3-29 区域：读到旧版本后库里已被并发改动 → 409（不覆盖别人的区域）")
    void allowedZoneStaleVersionIsConflict() {
        zones.put(zone("东区"));
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));
        RiderApplicationService racing = new RiderApplicationService(new LaggingReadProfiles(profiles), documents,
                eligibility, orders, media, events, identifiers, time, "terms-2026-v1");
        racing.setCampusZoneService(zoneService());

        assertDenied(() -> racing.setAllowedZone(admin(), rider, "东区"),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(stored().qualification().allowedZone()).isNull();
        assertThat(stored().selfService().version()).isEqualTo(4L);
    }

    // ------------------------------------------------------------------ 夹具

    /** 平台侧建好的档案行：资质/审批/停用三项都是平台事实，只有测试能这样造出来。 */
    private RiderProfile platformRow(RiderQualification.Level level, Instant approvedAt, Instant suspendedUntil,
                                     long version) {
        return platformRow(level, approvedAt, suspendedUntil, version,
                approvedAt == null ? null : PublicId.random());
    }

    private RiderProfile platformRow(RiderQualification.Level level, Instant approvedAt, Instant suspendedUntil,
                                     long version, PublicId approvedBy) {
        RiderSelfService selfService = new RiderSelfService(rider, TENANT, List.of("东苑"),
                RiderSelfService.VehicleType.BICYCLE, false, null, T0.minusSeconds(60), version);
        return new RiderProfile(selfService, new RiderQualification(level, null, null, null, approvedAt,
                approvedBy, suspendedUntil));
    }

    private RiderProfile stored() {
        return profiles.findByRider(TENANT, rider).orElseThrow(() -> new AssertionError("档案行不存在"));
    }

    /** 校园区域服务（与生产装配同一构造：端口 + 时间 + 直通事务）。 */
    private ErrandCampusZoneService zoneService() {
        return new ErrandCampusZoneService(zones, time, UnitOfWork.passthrough());
    }

    /** 一行"全租户任一校园"的区域：existsByName 只看租户与名字，不看校园。 */
    private static ErrandCampusZoneRepository.ZoneRow zone(String name) {
        return new ErrandCampusZoneRepository.ZoneRow(PublicId.random(), TENANT, PublicId.random(), name,
                0, 1439, true, PublicId.random(), T0, T0, 1L);
    }

    private ActiveTenant admin() {
        return new ActiveTenant(rider, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
