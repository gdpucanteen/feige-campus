package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品举报（{@code POST /api/v2/secondhand/listings/{id}/reports}）的可见性闸。
 *
 * <p>举报领域早就枚举了 {@link ReactionTargetType#LISTING}，但 {@code requireCanSeeTarget}
 * 的 switch 没有 LISTING 分支——等于零校验：任意 UUID 都能开出工单，且 201/404 的有无差异
 * 构成商品存在性预言机（已下架商品 vs 不存在商品对管理员裁决队列的影响不同）。
 *
 * <p>收口：LISTING 分支复用收藏夹同款 {@code SecondhandListingVisibilityPort}
 * （同租户 + ON_SALE + 未软删），不可见一律 {@code RESOURCE_NOT_FOUND}，与"看不见"同答；
 * 闸在写库之前，被拒路径不触任何仓储。
 */
@DisplayName("商品举报：看得见才开单，看不见一律 404 且零落库")
class ReportListingVisibilityTest {

    private SocialFixtures.World world;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
    }

    @Test
    @DisplayName("商品不可见（已下架/跨校/不存在）：404，举报仓储一行不落")
    void invisibleListingIsNotFoundAndPersistsNothing() {
        PublicId listingId = SocialFixtures.id("d0");
        world.hiddenListings.add(listingId);

        assertThatThrownBy(() -> world.reportService.file(world.owner("lstvis01key01"), listingId,
                ReactionTargetType.LISTING, Report.Reason.OTHER, "货不对板"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        assertThat(world.reports.rowsCount())
                .as("可见性闸在写库之前：不可见目标不得落任何举报行（防存在性枚举）")
                .isZero();
    }

    @Test
    @DisplayName("商品可见：正常受理开单（targetType=LISTING，duplicate=false）")
    void visibleListingIsAccepted() {
        PublicId listingId = SocialFixtures.id("d1");

        ReportApplicationService.Filing filed = world.reportService.file(world.owner("lstvis02key01"),
                listingId, ReactionTargetType.LISTING, Report.Reason.FRAUD, "疑似假货");

        assertThat(filed.duplicate()).as("首次举报该商品应受理而不是判重").isFalse();
        assertThat(filed.report().targetType()).isEqualTo(ReactionTargetType.LISTING);
        assertThat(filed.report().targetId()).isEqualTo(listingId);
        assertThat(world.reports.findById(filed.report().reportId())).isPresent();
    }

    @Test
    @DisplayName("同一举报人对同一商品重复举报：insertIfNew 去重合并（duplicate=true，不重复计数）")
    void repeatReportFromSameReporterIsDeduplicated() {
        PublicId listingId = SocialFixtures.id("d2");
        world.reportService.file(world.owner("lstvis03key01"), listingId,
                ReactionTargetType.LISTING, Report.Reason.SPAM, "广告");

        ReportApplicationService.Filing again = world.reportService.file(world.owner("lstvis03key01"),
                listingId, ReactionTargetType.LISTING, Report.Reason.SPAM, "再补一句");

        assertThat(again.duplicate()).as("同一举报人同一商品重复举报按去重合并返回").isTrue();
        // 仓内 fake 的 insertIfNew 会先落候选历史行再判槽位（rowsCount 含候选），
        // 真正的去重不变量是"同一举报人不重复计入阈值口径"——distinctReporters 仍为 1。
        assertThat(world.reports.distinctReporters(listingId, ReactionTargetType.LISTING))
                .as("重复举报不得让同一举报人被二次计入阈值口径")
                .isOne();
    }

    @Test
    @DisplayName("私信举报必须引用举报人可访问的具体入站消息，且不接受会话或用户 ID")
    void directMessageReportRequiresReportableMessageReference() {
        PublicId messageId = SocialFixtures.id("d3");
        var reporter = SocialFixtures.World.ctx(SocialFixtures.DM_RECEIVER,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, SocialFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null, "dmrpt0001");

        assertThatThrownBy(() -> world.reportService.file(reporter, messageId,
                ReactionTargetType.DIRECT_MESSAGE, Report.Reason.HARASSMENT, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(world.reports.rowsCount()).isZero();

        world.reportableMessages.add(messageId);
        var filed = world.reportService.file(reporter, messageId,
                ReactionTargetType.DIRECT_MESSAGE, Report.Reason.HARASSMENT, "不当私信");
        assertThat(filed.report().targetType()).isEqualTo(ReactionTargetType.DIRECT_MESSAGE);
        assertThat(filed.report().targetId()).isEqualTo(messageId);
        assertThat(world.reports.rowsCount()).isEqualTo(1);
    }
}
