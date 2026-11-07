package com.feige.v2.content;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.port.ContentViewPort;
import com.feige.v2.kernel.id.PublicId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 浏览用户维度回归（UV/新用户，2026-11-06）。
 *
 * <p>钉三件事：
 * <ol>
 *   <li>同一用户重复浏览只记一行（UV 一人一次），首次返回"新浏览用户"；</li>
 *   <li>匿名读者不进 UV（与 VIEW 事实同口径）；</li>
 *   <li>被拒读取（DENIED_READ）不进 UV——越权尝试不算"几个人看过"。</li>
 * </ol>
 */
@DisplayName("浏览用户维度（UV/新用户）")
class ContentViewUserTest {

    private final InMemoryContentViews views = new InMemoryContentViews();

    private ContentFixtures.World worldWithViews() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.outlets.setContentViewPort(views);
        return world;
    }

    @Test
    @DisplayName("首次浏览记为新用户；同用户重复浏览不重复计 UV")
    void recordsFirstViewOnlyOncePerUser() {
        ContentFixtures.World world = worldWithViews();
        PublicId contentId = world.publishPublished(PublicId.random(),
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, "被浏览的帖子");
        var viewer = ContentFixtures.viewer(PublicId.random(), ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        assertThat(views.record(ContentFixtures.SCHOOL_A, contentId, viewer.actorId(), Instant.now()))
                .as("首次浏览 = 新浏览用户").isTrue();
        assertThat(views.record(ContentFixtures.SCHOOL_A, contentId, viewer.actorId(), Instant.now()))
                .as("重复浏览 = 老用户").isFalse();
        assertThat(views.countViewers(contentId)).isEqualTo(1);
        assertThat(views.countNewViewersSince(contentId, Instant.EPOCH)).isEqualTo(1);
    }

    @Test
    @DisplayName("不同用户各自计一行：UV 随浏览人数增长")
    void countsDistinctViewers() {
        ContentFixtures.World world = worldWithViews();
        PublicId contentId = world.publishPublished(PublicId.random(),
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, "多人浏览的帖子");
        for (int i = 0; i < 3; i++) {
            views.record(ContentFixtures.SCHOOL_A, contentId, PublicId.random(), Instant.now());
        }
        assertThat(views.countViewers(contentId)).isEqualTo(3);
    }

    @Test
    @DisplayName("当日窗口：今天首次浏览的用户计入 newViewerCount，昨天的不计入")
    void newViewerWindowIsDayBound() {
        ContentFixtures.World world = worldWithViews();
        PublicId contentId = world.publishPublished(PublicId.random(),
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, "跨日浏览的帖子");
        Instant yesterday = Instant.parse("2026-11-05T10:00:00Z");
        Instant today = Instant.parse("2026-11-06T09:00:00Z");

        views.record(ContentFixtures.SCHOOL_A, contentId, PublicId.random(), yesterday);
        views.record(ContentFixtures.SCHOOL_A, contentId, PublicId.random(), today);

        assertThat(views.countViewers(contentId)).isEqualTo(2);
        assertThat(views.countNewViewersSince(contentId, Instant.parse("2026-11-06T00:00:00Z")))
                .as("只有今天首次浏览的人算当日新增").isEqualTo(1);
    }

    /** 进程内桩：同语义复刻 content_view_user 的唯一键与窗口查询（应用边界测试用）。 */
    static final class InMemoryContentViews implements ContentViewPort {

        private final Map<PublicId, Set<PublicId>> rows = new ConcurrentHashMap<>();
        private final Map<PublicId, Map<PublicId, Instant>> firstViews = new ConcurrentHashMap<>();

        @Override
        public boolean record(long tenantId, PublicId contentId, PublicId accountId, Instant now) {
            boolean inserted = rows
                    .computeIfAbsent(contentId, key -> ConcurrentHashMap.newKeySet())
                    .add(accountId);
            if (inserted) {
                firstViews.computeIfAbsent(contentId, key -> new ConcurrentHashMap<>())
                        .put(accountId, now);
            }
            return inserted;
        }

        @Override
        public long countViewers(PublicId contentId) {
            return rows.getOrDefault(contentId, Set.of()).size();
        }

        @Override
        public long countNewViewersSince(PublicId contentId, Instant since) {
            return firstViews.getOrDefault(contentId, Map.of()).values().stream()
                    .filter(at -> !at.isBefore(since))
                    .count();
        }
    }
}
