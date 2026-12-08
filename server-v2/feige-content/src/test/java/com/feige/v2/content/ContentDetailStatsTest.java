package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.content.port.ContentStatsQuery;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V-14 详情出口五格计数（契约 {@code ContentStats}）的出口验收：
 * <ul>
 *   <li>插事实 → 读数正确（VIEW 事实经真实 recordView 落库，其余四格由测试播种对应四源）；</li>
 *   <li>无事实 → 五格齐全且全 0（缺席的是对象，不是格子——不给前端"假 0/假缺"的模糊空间）；</li>
 *   <li>端口缺席 / 查询故障 / 被拒详情 → stats 为 null（详情不因展示性计数失败或泄露）。</li>
 * </ul>
 * SQL 层的口径与绑定断言在 feige-infrastructure 的 {@code JooqContentStatsQueryTest}；
 * 真 MySQL 聚合值由 Docker 集成测试负责（本包 fake 无库）。
 */
@DisplayName("V-14 详情出口 ContentStats 五格")
class ContentDetailStatsTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c1");

    /**
     * 测试用计数端口：viewCount 从 World 的真实事实仓聚合（含 recordView 落库的浏览），
     * 其余四格由测试按内容 ID 播种——对应生产实现里 content_comment / content_reaction /
     * content / content_reaction(FAVORITE) 四个源。
     */
    static final class SeededStatsQuery implements ContentStatsQuery {

        private final ContentFixtures.InMemoryFacts facts;
        final Map<String, Long> comments = new HashMap<>();
        final Map<String, Long> reactions = new HashMap<>();
        final Map<String, Long> reposts = new HashMap<>();
        final Map<String, Long> favorites = new HashMap<>();
        RuntimeException failure;

        SeededStatsQuery(ContentFixtures.InMemoryFacts facts) {
            this.facts = facts;
        }

        @Override
        public Stats statsOf(long tenantId, PublicId contentId) {
            if (failure != null) {
                throw failure;
            }
            String key = contentId.value();
            long views = facts.all.stream()
                    .filter(fact -> fact.kind() == ContentFactKind.VIEW && fact.counted()
                            && fact.contentId().equals(contentId))
                    .count();
            return new Stats(views,
                    comments.getOrDefault(key, 0L),
                    reactions.getOrDefault(key, 0L),
                    reposts.getOrDefault(key, 0L),
                    favorites.getOrDefault(key, 0L));
        }
    }

    @Test
    @DisplayName("插事实→读数正确：浏览走真实 recordView，五格各归各位")
    void factsAggregatedIntoFiveCells() {
        ContentFixtures.World world = new ContentFixtures.World();
        SeededStatsQuery stats = new SeededStatsQuery(world.facts);
        world.outlets.setStatsQuery(stats);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        stats.comments.put(contentId.value(), 5L);
        stats.reactions.put(contentId.value(), 7L);
        stats.reposts.put(contentId.value(), 1L);
        stats.favorites.put(contentId.value(), 2L);

        // 两次真实用户读 → 两条 counted VIEW 事实（详情出口 recordView），另插一条不计数的被拒留痕。
        // 每次读之间推进时钟：VIEW 幂等键含秒级桶（VIEW:content:actor:epochSecond），冻结时钟
        // 会把同一读者的再读判成幂等重放而不落新事实——真实世界里每次读都是新秒。
        var firstViewer = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        var secondViewer = ContentFixtures.viewer(PublicId.parse("01991306-7c39-7000-8000-0000000000c2"),
                ActorRole.STUDENT, ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        world.outlets.detail(firstViewer, contentId);
        world.time.advance(java.time.Duration.ofSeconds(1));
        world.outlets.detail(secondViewer, contentId);
        world.facts.all.add(ContentFact.notCounted(PublicId.random(), contentId, ContentFixtures.SCHOOL_A,
                READER, ContentFactKind.DENIED_READ, "denied:test", world.time.now()));
        world.time.advance(java.time.Duration.ofSeconds(1));

        ContentDetailView detail = world.outlets.detail(firstViewer, contentId);
        ContentStatsQuery.Stats fiveCells = detail.stats();
        assertThat(fiveCells).isNotNull();
        // 断言这次读自身也先 recordView（先计后算）→ 2 次铺垫读 + 本次 = 3；DENIED_READ 恒不计数。
        assertThat(fiveCells.viewCount()).isEqualTo(3);
        assertThat(fiveCells.commentCount()).isEqualTo(5);
        assertThat(fiveCells.reactionCount()).isEqualTo(7);
        assertThat(fiveCells.repostCount()).isEqualTo(1);
        assertThat(fiveCells.favoriteCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("无事实→0：五格齐全且全 0，不是 stats 对象缺席")
    void noFactsMeansAllZeroCellsPresent() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.outlets.setStatsQuery(new SeededStatsQuery(world.facts));
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);

        // 匿名读者读详情：recordView 对匿名跳过（无稳定标识），因此不会把"这次读"自己变成第 1 条
        // VIEW 事实——断言的是真实的零事实状态，而不是"本次读计 1"。
        var anonymous = com.feige.v2.contracts.access.ViewerAccess.anonymous(ContentFixtures.SCHOOL_A, 1L);
        ContentStatsQuery.Stats fiveCells = world.outlets.detail(anonymous, contentId).stats();
        assertThat(fiveCells).isNotNull();
        assertThat(fiveCells.viewCount()).isZero();
        assertThat(fiveCells.commentCount()).isZero();
        assertThat(fiveCells.reactionCount()).isZero();
        assertThat(fiveCells.repostCount()).isZero();
        assertThat(fiveCells.favoriteCount()).isZero();
    }

    @Test
    @DisplayName("端口缺席→stats 为 null：纯内容单测切片零感知，响应逐字段缺席而不是假 0")
    void missingPortLeavesStatsNull() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        var viewer = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        assertThat(world.outlets.detail(viewer, contentId).stats()).isNull();
    }

    @Test
    @DisplayName("查询故障→详情照常返回，stats 降级为 null 并不阻断出口")
    void queryFailureDegradesWithoutFailingDetail() {
        ContentFixtures.World world = new ContentFixtures.World();
        SeededStatsQuery stats = new SeededStatsQuery(world.facts);
        stats.failure = new IllegalStateException("stats source down");
        world.outlets.setStatsQuery(stats);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        var viewer = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        ContentDetailView detail = world.outlets.detail(viewer, contentId);
        assertThat(detail.body().allowed()).isTrue();
        assertThat(detail.stats()).isNull();
    }

    @Test
    @DisplayName("被拒详情不带计数：占位视图不给'计数探针'，即使端口已装配")
    void deniedDetailCarriesNoStats() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(com.feige.v2.contracts.access.SchoolAccessPolicyMode.VERIFIED_ONLY);
        SeededStatsQuery stats = new SeededStatsQuery(world.facts);
        world.outlets.setStatsQuery(stats);
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentFixtures.SECRET_BODY);
        var unverified = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.UNVERIFIED, ContentFixtures.SCHOOL_A);
        ContentDetailView denied = world.outlets.detail(unverified, contentId);
        assertThat(denied.body().allowed()).isFalse();
        assertThat(denied.stats()).isNull();
    }
}
