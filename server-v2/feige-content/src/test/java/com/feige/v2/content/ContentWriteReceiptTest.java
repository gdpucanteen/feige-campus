package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 写回执不得依赖读缓存。
 *
 * <p>{@code UnconfiguredContentCacheAdapter}（真实装配里 Redis 未开启时的实现）对 get/put 一律抛
 * {@code CAPABILITY_NOT_CONFIGURED}。这是有意的读侧口径，但它曾经顺带管住了写侧：
 * POST/PATCH 成功后控制器用<b>带缓存的</b>详情出口回读整份契约视图，于是
 * "没接 Redis 的环境"里一次已经提交成功的写入会返回 503，客户端只能拿同一个幂等键重试。
 * 缓存对写回执既非必要也非充分——详情路径本来就先按主键读一次行。
 *
 * <p>本用例用一个拒绝式缓存把这条区分钉死：同一个服务实例上，带缓存的读仍然显式失败（口径不变），
 * 而写回执照常给出刚提交的事实。
 */
@DisplayName("内容写回执：拒绝式缓存下写入仍能回读")
class ContentWriteReceiptTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId BOARD = PublicId.parse(ContentFixtures.BOARD_ID);

    /** 只抛 get/put 的缓存：与真实装配里的拒绝式实现同形，evict 允许空操作。 */
    private static final ContentCachePort REFUSING = new ContentCachePort() {

        @Override
        public Optional<CachedProjection> get(String key) {
            throw new V2Exception(ErrorCode.CAPABILITY_NOT_CONFIGURED, "内容读缓存不可用（get）");
        }

        @Override
        public void put(String key, CachedProjection value, Duration ttl) {
            throw new V2Exception(ErrorCode.CAPABILITY_NOT_CONFIGURED, "内容读缓存不可用（put）");
        }

        @Override
        public void evict(Collection<String> keys) {
            // 从未写入过，驱逐是安全空操作。
        }
    };

    @Test
    @DisplayName("缓存拒绝时：详情读显式降级为直查库（论坛 P1-11），写回执给刚提交的正文与标题")
    void writeReceiptIgnoresCacheButCachedReadStillRefuses() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var viewer = ContentFixtures.viewer(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        PublicId contentId = world.service.publish(
                new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "receipt-key-1").context(),
                new ContentCommands.Publish(ContentType.POST, BOARD, "今晚操场有流星雨", List.of(),
                        ContentFixtures.SECRET_BODY, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC,
                        false, null, null)).contentId();
        world.approve(contentId);

        ContentOutletService withoutCache = new ContentOutletService(world.contents, world.accessPolicy, world.keys,
                REFUSING, world.comments, world.media, world.search, world.facts, world.authors,
                () -> world.settings, world.time);

        // 论坛 P1-11：详情是八个读出口里唯一强依赖缓存的——出厂配置（未接 Redis）下，
        // 读到的内容不再因加速器缺席变 503，而是显式降级为直查库（WARN 一次 + 穿透可观测）。
        // 非"能力未配置"的缓存错误（如 Redis 掉线）仍照常上抛，不在本翻译范围。
        var degraded = withoutCache.detail(viewer, contentId);
        assertThat(degraded.body().text()).isEqualTo(ContentFixtures.SECRET_BODY);
        assertThat(degraded.servedFromCache()).isFalse();

        assertThat(withoutCache.detailForReceipt(viewer, contentId).title())
                .isEqualTo("今晚操场有流星雨");
        assertThat(withoutCache.detailForReceipt(viewer, contentId).body().text())
                .isEqualTo(ContentFixtures.SECRET_BODY);
        assertThat(withoutCache.detailForReceipt(viewer, contentId).servedFromCache()).isFalse();
    }

    @Test
    @DisplayName("缓存可用时：写回执同样不回填缓存，避免刚失效的 key 被同一次写请求重新种下")
    void writeReceiptDoesNotSeedTheCache() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var viewer = ContentFixtures.viewer(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        PublicId contentId = world.service.publish(
                new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "receipt-key-2").context(),
                new ContentCommands.Publish(ContentType.POST, BOARD, null, List.of(),
                        ContentFixtures.SECRET_BODY, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC,
                        false, null, null)).contentId();
        world.approve(contentId);
        assertThat(world.cache.entries).as("发布后的失效动作不应留下任何投影").isEmpty();

        world.outlets.detailForReceipt(viewer, contentId);
        assertThat(world.cache.entries).as("写回执只读不种缓存").isEmpty();

        world.outlets.detail(viewer, contentId);
        assertThat(world.cache.entries).as("普通详情读仍会种缓存——证明上一条断言有鉴别力").isNotEmpty();
    }

    @Test
    @DisplayName("浏览量：普通详情读落 VIEW 事实（写回执不计），同读者同秒幂等收敛")
    void detailReadRecordsViewFact() {
        // 回归（论坛 P1-12）：recordView 此前无任何生产调用方，浏览量恒为 0。
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        var viewer = ContentFixtures.viewer(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        PublicId contentId = world.service.publish(
                new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "pv-key-1").context(),
                new ContentCommands.Publish(ContentType.POST, BOARD, null, List.of(),
                        ContentFixtures.SECRET_BODY, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC,
                        false, null, null)).contentId();
        world.approve(contentId);

        world.outlets.detail(viewer, contentId);
        assertThat(world.facts.tally(contentId, ContentFactKind.VIEW))
                .as("普通详情读必须落一条计数 VIEW 事实")
                .isEqualTo(1);

        // 写回执不计浏览量（不是用户浏览行为）
        world.outlets.detailForReceipt(viewer, contentId);
        assertThat(world.facts.tally(contentId, ContentFactKind.VIEW))
                .as("写回执不是用户浏览行为")
                .isEqualTo(1);

        // 缓存命中路径同样过计数（recordView 位于缓存查找之前）；
        // 夹具是固定时钟，同读者同秒被秒级幂等键收敛——这里验证命中路径不重复刷事实也不炸。
        assertThat(world.cache.entries).as("首读已种缓存，第二次读走命中路径").isNotEmpty();
        world.outlets.detail(viewer, contentId);
        assertThat(world.facts.all.stream().filter(fact -> fact.kind() == ContentFactKind.VIEW).count())
            .as("同读者同秒幂等：不产生第二条事实行")
            .isEqualTo(1);
    }
}
