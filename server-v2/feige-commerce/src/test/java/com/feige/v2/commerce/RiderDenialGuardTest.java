package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.DocumentSubmission;
import com.feige.v2.commerce.application.RiderApplicationService.RiderProfileView;
import com.feige.v2.commerce.application.RiderApplicationService.SubmitDocuments;
import com.feige.v2.commerce.domain.errand.RiderDocument;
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
 * 骑手驳回（P0-1 审批链闭环的"驳回/重新审核"半边）。
 *
 * <p>这一组断言钉的是"驳回这件事本身不会说谎，且驳回不是终点"：
 * <ul>
 *   <li>驳回必须真的落 {@code denied_at}/{@code denied_by}/{@code denied_reason}，派生态当场从
 *       {@code PENDING} 变 {@code DENIED} ——这是跑腿供给侧从"永远待审"收口的另一条路
 *       （审批是放行，驳回是明确拒绝，二者都让"待审黑洞"闭合）；</li>
 *   <li>对已审批档案驳回是 <b>409</b>（和停用语义打架）；对已驳回档案再驳回也是 <b>409</b>
 *       ——把"已驳回"报成"驳回成功"会让审计记下一次从未发生的驳回；</li>
 *   <li>驳回对自助读路径立即可见（{@code myProfile} 当场 {@code DENIED}，不可接单）；</li>
 *   <li>驳回不是终点：被驳回骑手重新提交材料即触发 {@code submitDocuments} 里的
 *       {@code clearDenial}，派生态回到 {@code PENDING} 重新审核（审批链闭环）。</li>
 * </ul>
 *
 * <p>仓储谓词（{@code approved_at IS NULL AND denied_at IS NULL} / {@code denied_at IS NOT NULL} + version）
 * 由 {@link CommerceFakes.RiderProfiles} 按同一语义实现；生产侧那一份在
 * {@code JooqRiderProfileRepository}，两者必须同步——这一组断言漂移时先看是不是 fake 与 SQL 不同源。
 */
class RiderDenialGuardTest {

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
    private final String DENY_REASON = "证件照片不清晰，请重新上传身份证";

    @Test
    @DisplayName("驳回：待审 → DENIED，denied_at/denied_by/denied_reason 落库且版本推进")
    void denyFlipsPendingToDenied() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));

        RiderProfileView view = service.deny(admin(), rider, DENY_REASON, null);

        assertThat(view.state()).isEqualTo(RiderProfile.State.DENIED);
        RiderProfile after = stored();
        assertThat(after.qualification().deniedAt()).isEqualTo(T0);
        assertThat(after.qualification().deniedBy()).isNotNull();
        assertThat(after.qualification().deniedReason()).isEqualTo(DENY_REASON);
        // 平台半区写入同样推进整行版本（夹具从 version=1 起，驳回后推进到 2）
        assertThat(after.selfService().version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("驳回：已审批档案 409（否则会和停用语义打架）")
    void denyApprovedProfileIsConflict() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, APPROVED_AT, null, 4L));

        assertDenied(() -> service.deny(admin(), rider, DENY_REASON, null), ErrorCode.CONFLICT);

        RiderProfile after = stored();
        assertThat(after.qualification().deniedAt()).isNull();
        assertThat(after.qualification().approvedAt()).isEqualTo(APPROVED_AT);
        assertThat(after.selfService().version()).isEqualTo(4L);
    }

    @Test
    @DisplayName("驳回：已驳回再驳回是 409，且不会重复落审计/改写 denied_by")
    void doubleDenialIsConflictNotSuccess() {
        PublicId firstDenier = PublicId.random();
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 4L));
        // 第一次驳回：直接用仓储谓词落库（模拟管理员第一次驳回的写结果）
        profiles.setDenial(TENANT, rider, firstDenier, "首次驳回", T0, 4L);

        assertDenied(() -> service.deny(admin(), rider, DENY_REASON, null), ErrorCode.CONFLICT);

        RiderProfile after = stored();
        assertThat(after.qualification().deniedAt()).isEqualTo(T0);
        assertThat(after.qualification().deniedBy()).isEqualTo(firstDenier);
        assertThat(after.qualification().deniedReason()).isEqualTo("首次驳回");
        // setDenial 已把整行版本从 4 推进到 5，第二次 deny 在用例前置即 409、不再落库
        assertThat(after.selfService().version()).isEqualTo(5L);
    }

    @Test
    @DisplayName("驳回对自助读路径立即可见（myProfile 当场 DENIED，不可接单）")
    void deniedVisibleThroughReadPath() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));
        assertThat(service.myProfile(admin()).state()).isEqualTo(RiderProfile.State.PENDING);

        service.deny(admin(), rider, DENY_REASON, null);

        assertThat(service.myProfile(admin()).state()).isEqualTo(RiderProfile.State.DENIED);
    }

    @Test
    @DisplayName("重新审核：被驳回骑手重新提交材料 → clearDenial → 回到 PENDING（审批链闭环）")
    void reAuditClearsDenialBackToPending() {
        profiles.put(platformRow(RiderQualification.Level.BASIC, null, null, 1L));
        service.deny(admin(), rider, DENY_REASON, null);
        assertThat(stored().qualification().deniedAt()).isNotNull();

        PublicId newMedia = PublicId.random();
        media.publish(TENANT, newMedia, rider, "sha-resubmit");
        profiles.markTrainingPassedForTest(rider, T0); // V91：提交材料前必须已通过规则培训考试
        service.submitDocuments(rider(), new SubmitDocuments(
                List.of(new DocumentSubmission(RiderDocument.Type.ID_CARD, newMedia)),
                "terms-2026-v1"));

        RiderProfile after = stored();
        assertThat(after.qualification().deniedAt()).isNull();
        assertThat(after.qualification().deniedReason()).isNull();
        assertThat(service.myProfile(rider()).state()).isEqualTo(RiderProfile.State.PENDING);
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

    /** 管理员身份（与审批测试同源的 SCHOOL_ADMIN；actorId 即被操作的骑手，便于复用档案行）。 */
    private ActiveTenant admin() {
        return new ActiveTenant(rider, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    /** 骑手本人身份（学生）：重新提交材料走这条。 */
    private ActiveTenant rider() {
        return ActiveTenant.of(TENANT, rider);
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
