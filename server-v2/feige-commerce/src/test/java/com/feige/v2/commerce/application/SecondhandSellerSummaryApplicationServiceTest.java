package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 卖家公开成交概览用例：只返回卖家侧 COMPLETED 数，
 * 租户闸在应用服务裁决——用户不存在 404、归属学校与查看者不等（含缺失）403。
 */
class SecondhandSellerSummaryApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;

    private final CommerceFakes.SecondhandSellerSummaries summaries = new CommerceFakes.SecondhandSellerSummaries();
    private final CommerceFakes.SecondhandSellerDirectory directory = new CommerceFakes.SecondhandSellerDirectory();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final SecondhandSellerSummaryApplicationService service =
            new SecondhandSellerSummaryApplicationService(summaries, directory, settings);

    private final PublicId seller = PublicId.random();
    private ActiveTenant viewer;

    @BeforeEach
    void setUp() {
        viewer = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1L, null);
        directory.put(seller, (long) TENANT);
    }

    @Test
    @DisplayName("公开概览只返回完成卖单数")
    void aggregatesSoldCountAndRoundedAverage() {
        summaries.putSold(TENANT, seller, 7L);
        summaries.putRating(TENANT, seller, 90);
        summaries.putRating(TENANT, seller, 85);

        var summary = service.summaryOf(viewer, seller);

        assertThat(summary.sellerUserId()).isEqualTo(seller);
        assertThat(summary.soldCount()).isEqualTo(7L);
    }

    @Test
    void usesCurrentSchoolSellerCountPolicy() {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var custom = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        settings.put(1L, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(), ops.wantControls(),
                        ops.reviewSla(), ops.publishBounds(), custom)));
        service.summaryOf(viewer, seller);
        assertThat(summaries.lastPolicy()).isEqualTo(custom);
    }

    @Test
    @DisplayName("无成交时公开完成卖单数为零")
    void missingRatingsYieldNullAverageNotFabricatedDefault() {
        var summary = service.summaryOf(viewer, seller);

        assertThat(summary.soldCount()).isZero();
    }

    @Test
    @DisplayName("学校策略拒绝卖家概览时不查询聚合")
    void actionDecisionDeniesSummaryBeforeAggregation() {
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThat(catchThrowable(() -> service.summaryOf(viewer, seller)))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    @Test
    @DisplayName("用户不存在 404；跨校卖家 403；归属学校缺失同样 403")
    void tenantGateSplitsNotFoundFromForbidden() {
        var unknown = catchThrowable(() -> service.summaryOf(viewer, PublicId.random()));
        assertThat(unknown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) unknown).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        // 同一个已登记 seller 改归属他校：查看者租户不等 → 403（存在性不外泄成交数字）
        directory.put(seller, (long) OTHER_TENANT);
        var crossSchool = catchThrowable(() -> service.summaryOf(viewer, seller));
        assertThat(crossSchool).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) crossSchool).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        // 归属学校缺失（历史脏数据）：不能按"同校"放行 → 403
        directory.put(seller, null);
        var noSchool = catchThrowable(() -> service.summaryOf(viewer, seller));
        assertThat(noSchool).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) noSchool).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }
}
