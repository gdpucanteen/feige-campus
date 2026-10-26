package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.growth.GrowthEventPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 成长体系积分接线（2026-10-25）：在社交成功路径上断言"真的调到了 GrowthEventPort"。
 *
 * <p>不验证积分金额本身（那是 GrowthApplicationService 的单测职责），只钉住接线：
 * <ul>
 *   <li>首次点赞事实落库 → 给操作者发 LIKE_GIVEN、给内容作者发 LIKE_RECEIVED；</li>
 *   <li>同键重放（重复点赞）走 inserted.isEmpty() 早退分支 → 不再发积分；</li>
 *   <li>自赞 → 只发 LIKE_GIVEN，不发 LIKE_RECEIVED（不能给自己加"被赞"分）。</li>
 * </ul>
 */
@DisplayName("成长接线：点赞事实触发积分事件，重放不重复加分")
class GrowthEventWiringTest {

    private SocialFixtures.World world;
    private PublicId contentId;
    private RecordingGrowth growth;

    @BeforeEach
    void setUp() {
        world = new SocialFixtures.World();
        contentId = SocialFixtures.id("c0");
        world.gatedContent(contentId, SocialFixtures.CONTENT_OWNER, SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.contentSummaries.seed(contentId, SocialFixtures.SECRET_BODY);
        growth = new RecordingGrowth();
        world.reactionService.setGrowthEventPort(growth);
    }

    @Test
    @DisplayName("他人点赞：操作者得 LIKE_GIVEN，作者得 LIKE_RECEIVED")
    void likeGivenAndReceivedAreAwardedOnce() {
        world.reactionService.react(world.verifiedCommenter("wire-reactor-0001"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null);

        assertThat(growth.points).hasSize(2);
        assertThat(growth.points).anySatisfy(p -> {
            assertThat(p.accountId).isEqualTo(SocialFixtures.VERIFIED_COMMENTER);
            assertThat(p.reason).isEqualTo("LIKE_GIVEN");
            assertThat(p.refType).startsWith("reaction:");
        });
        assertThat(growth.points).anySatisfy(p -> {
            assertThat(p.accountId).isEqualTo(SocialFixtures.CONTENT_OWNER);
            assertThat(p.reason).isEqualTo("LIKE_RECEIVED");
        });
    }

    @Test
    @DisplayName("重复点赞（重放）：不重复加分")
    void replayLikeDoesNotDoubleAward() {
        world.reactionService.react(world.verifiedCommenter("wire-reactor-0002"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        int firstCount = growth.points.size();
        world.reactionService.react(world.verifiedCommenter("wire-reactor-0002"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null);
        assertThat(growth.points).hasSize(firstCount);
    }

    @Test
    @DisplayName("自赞：只发 LIKE_GIVEN，不发 LIKE_RECEIVED")
    void selfLikeDoesNotAwardReceived() {
        world.reactionService.react(world.owner("wire-reactor-0003"), contentId,
                ReactionTargetType.CONTENT, ReactionKind.LIKE, null);

        assertThat(growth.points).hasSize(1);
        assertThat(growth.points.get(0).reason).isEqualTo("LIKE_GIVEN");
        assertThat(growth.points.get(0).accountId).isEqualTo(SocialFixtures.CONTENT_OWNER);
    }

    /** 记录器：把 awardPoints 的入参抓出来断言（信用分随 V115 下线，端口只剩积分）。 */
    static final class RecordingGrowth implements GrowthEventPort {
        final List<PointsCall> points = new ArrayList<>();

        @Override
        public void awardPoints(PublicId accountId, String reason, String refType) {
            points.add(new PointsCall(accountId, reason, refType));
        }

        record PointsCall(PublicId accountId, String reason, String refType) {
        }
    }
}
