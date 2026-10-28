package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Feed 推荐模式开关（forum_setting {@code feed.recommendMode}）的真实生效核验：
 * 改配置 → 经装配 Supplier 每次请求读取 → RECOMMEND 流路由分支真实变化。
 *
 * <p>这不是"只存不读"的假开关：COLD_START 必须走到 hotList（HOT 作用域），
 * ON/OFF 必须走 list（FEED 时间线作用域）。
 */
@DisplayName("feed.recommendMode 开关真实控制 RECOMMEND 流路由")
class FeedRecommendModeTest {

    private static final PublicId ALICE = PublicId.parse("01991306-7c39-7000-8000-000000000101");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-000000000103");

    private static ContentPolicyConfiguration withMode(String mode) {
        return new ContentPolicyConfiguration(20, 50, Duration.ofMinutes(5), Duration.ofMinutes(2),
                120, Duration.ofDays(7), 20, 1, mode);
    }

    @Test
    @DisplayName("ON=时间线(FEED)、OFF=时间线(FEED)、COLD_START=热门流(HOT)")
    void recommendModeRoutesRecommendFeed() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        AtomicReference<ContentPolicyConfiguration> settings =
                new AtomicReference<>(ContentPolicyConfiguration.productionDefaults());
        // 与 World 同一套端口/outlets，仅把 settings 换成可热切换的 Supplier。
        ContentApplicationService service = new ContentApplicationService(world.contents, world.authors,
                world.media, world.idempotency, world.events, world.notifications, world.policies,
                world.accessPolicy, world.keys, world.cache, world.outlets, settings::get, world.time,
                UnitOfWork.passthrough());

        // ON（出厂默认）→ 时间线
        settings.set(withMode("ON"));
        service.recommendFeed(reader, ContentFixtures.SCHOOL_A, null, 20);
        assertThat(world.contents.lastListScope).isEqualTo(ContentListQuery.Scope.FEED);
        assertThat(world.contents.lastHotListScope).isNull();

        // OFF → 仍时间线（关闭个性化叠加位，数据面当前无个性化故同形）
        world.contents.lastListScope = null;
        settings.set(withMode("OFF"));
        service.recommendFeed(reader, ContentFixtures.SCHOOL_A, null, 20);
        assertThat(world.contents.lastListScope).isEqualTo(ContentListQuery.Scope.FEED);
        assertThat(world.contents.lastHotListScope).isNull();

        // COLD_START → 回退热门流（真实差异：走 hotList 的 HOT 作用域）
        world.contents.lastListScope = null;
        world.contents.lastHotListScope = null;
        settings.set(withMode("COLD_START"));
        service.recommendFeed(reader, ContentFixtures.SCHOOL_A, null, 20);
        assertThat(world.contents.lastHotListScope).isEqualTo(ContentListQuery.Scope.HOT);
        assertThat(world.contents.lastListScope).isNull();
    }
}
