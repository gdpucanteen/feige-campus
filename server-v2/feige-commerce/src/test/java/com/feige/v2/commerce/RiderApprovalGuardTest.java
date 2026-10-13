package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.RiderProfileView;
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
    private final RiderApplicationService service = new RiderApplicationService(profiles, documents, eligibility,
            orders, time, "terms-2026-v1");

    private final PublicId rider = PublicId.random();

    @Test
    @DisplayName("审批：待审 → 可接单（ACTIVE），approved_at/approved_by 落库且版本推进")
    void approveFlipsPendingToActive() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));

        RiderProfileView view = service.approve(admin(), rider);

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

        assertDenied(() -> service.approve(admin(), rider), ErrorCode.CONFLICT);

        RiderProfile after = stored();
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
        assertThat(after.qualification().approvedBy()).isEqualTo(firstApprover);
        assertThat(after.selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("审批：没有档案行是 404，不会顺手给一个假档案审批")
    void approveMissingProfileIsNotFound() {
        assertDenied(() -> service.approve(admin(), rider), ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(profiles.findByRider(TENANT, rider)).isEmpty();
    }

    @Test
    @DisplayName("审批结果对自助读路径立即可见（不依赖缓存，也不依赖回读）")
    void approvalVisibleThroughReadPath() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));
        assertThat(service.myProfile(admin()).state()).isEqualTo(RiderProfile.State.PENDING);

        service.approve(admin(), rider);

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

    private ActiveTenant admin() {
        return new ActiveTenant(rider, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
