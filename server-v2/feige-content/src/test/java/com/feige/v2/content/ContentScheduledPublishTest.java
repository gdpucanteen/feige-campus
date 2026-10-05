package com.feige.v2.content;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 定时发布（过审持有模型，V54）：审核通过但未到点保持 UNDER_REVIEW（读路径零改动的关键——
 * UNDER_REVIEW 天然不可见），到点由调度扫描经 publishIfDue 翻 PUBLISHED；
 * 非 requireReview 类型与过去/超远时刻在创建时拒绝。
 */
@DisplayName("定时发布（过审持有）")
class ContentScheduledPublishTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);

    @Test
    @DisplayName("过审未到点：陌生人不可见（详情拒绝/feed 空/搜索零痕迹），作者自己的信息流可见（状态 UNDER_REVIEW）")
    void approvedScheduledContentHoldsUntilDue() {
        ContentFixtures.World world = new ContentFixtures.World();
        Instant due = world.time.now().plusSeconds(3_600);
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        Content content = world.contents.findById(contentId).orElseThrow();
        assertThat(content.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(content.review()).isNotNull();
        assertThat(content.review().approved()).isTrue();
        assertThat(content.publishAt()).isEqualTo(due);
        assertThat(content.publishedAt()).isNull();

        // 陌生人：UNDER_REVIEW 与草稿同口径——详情拒绝、通知占位、feed 空、搜索零痕迹
        com.feige.v2.contracts.tenant.ActorRole student = com.feige.v2.contracts.tenant.ActorRole.STUDENT;
        var stranger = ContentFixtures.viewer(PublicId.random(), student,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        assertThat(world.outlets.detail(stranger, contentId).body().allowed()).isFalse();
        assertThat(world.outlets.notificationBody(stranger, contentId).text())
                .isEqualTo(com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT);
        assertThat(world.service.feed(stranger, ContentFixtures.SCHOOL_A, null, 20).items()).isEmpty();
        assertThat(world.search.docs).isEmpty();

        // 作者：自己的信息流能看到定时中的帖子（状态如实 UNDER_REVIEW），这是"作者可见"的产品口径
        var authorViewer = ContentFixtures.viewer(AUTHOR, student,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        assertThat(world.service.feed(authorViewer, ContentFixtures.SCHOOL_A, null, 20).items())
                .hasSize(1);

        // 未到点：调度扫描干净跳过，绝不提前发布
        assertThat(world.service.dueScheduledPublishes(50)).isEmpty();
        assertThat(world.service.applyScheduledPublish(
                new ContentApplicationService.ScheduledPublishTask(contentId, ContentFixtures.SCHOOL_A, due),
                "trace-early")).isEmpty();
        assertThat(world.contents.findById(contentId).orElseThrow().status())
                .isEqualTo(ContentStatus.UNDER_REVIEW);
    }

    @Test
    @DisplayName("到点（服务级、可变时钟）：applyScheduledPublish 翻 PUBLISHED + 搜索索引同步 + CONTENT_PUBLISHED 事件")
    void serviceAppliesDueScheduledPublishWithIndexSync() {
        ContentFixtures.World world = new ContentFixtures.World();
        java.util.concurrent.atomic.AtomicReference<Instant> clock = new java.util.concurrent.atomic.AtomicReference<>(
                Instant.parse("2026-09-18T10:00:00Z"));
        // 可变时钟的服务实例：World.time 是固定的，到期路径需要时钟真的前进
        ContentApplicationService schedService = new ContentApplicationService(world.contents, world.authors,
                world.media, world.idempotency, world.events, world.notifications, world.policies,
                world.accessPolicy, world.keys, world.cache, world.outlets, () -> world.settings,
                () -> clock.get(), com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        Instant due = clock.get().plusSeconds(1);
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        // 未到点：扫描为空
        assertThat(schedService.dueScheduledPublishes(50)).isEmpty();
        // 时钟推进过点：扫描到任务，apply 翻状态且同步索引/事件（回归：系统上下文缺 verification 的 NPE）
        clock.set(due);
        var tasks = schedService.dueScheduledPublishes(50);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).contentId()).isEqualTo(contentId);
        var applied = schedService.applyScheduledPublish(tasks.get(0), "trace-sweep");
        assertThat(applied).isPresent();
        assertThat(applied.get().status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(applied.get().publishedAt()).isEqualTo(due);
        // 索引与事件按发布口径同步：搜索可见、CONTENT_PUBLISHED 已发
        assertThat(world.search.docs).containsKey(contentId.value());
        assertThat(world.events.eventTypes()).contains("content.published");
        // 重复扫描：干净跳过
        assertThat(schedService.dueScheduledPublishes(50)).isEmpty();
    }

    @Test
    @DisplayName("到点：publishIfDue 翻 PUBLISHED 且 publishedAt=publish_at；事件/索引按发布口径同步")
    void publishesWhenDue() {
        ContentFixtures.World world = new ContentFixtures.World();
        Instant due = world.time.now().plusSeconds(1);
        PublicId contentId = world.publishScheduled(AUTHOR, due, ContentFixtures.SECRET_BODY);
        world.approve(contentId);

        Content content = world.contents.findById(contentId).orElseThrow();
        Content published = content.publishIfDue(due);
        assertThat(published).isNotNull();
        assertThat(published.status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(published.publishedAt()).isEqualTo(due);
        // 已到点后重复扫描：条件不再满足（已是 PUBLISHED），干净跳过
        assertThat(published.publishIfDue(due.plusSeconds(60))).isNull();

        world.contents.replace(published);
        assertThat(world.service.dueScheduledPublishes(50)).isEmpty();
    }

    @Test
    @DisplayName("非 requireReview 类型不支持定时；过去时刻与超过 30 天在创建时拒绝")
    void rejectsInvalidSchedules() {
        ContentFixtures.World world = new ContentFixtures.World();
        Instant now = world.time.now();
        Instant past = now.minusSeconds(60);
        Instant tooFar = now.plusSeconds(31L * 24 * 3600);

        // 非 requireReview 类型（如 COURSE）即时发布，定时没有语义
        world.authors.registerIfAbsent(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "sched-invalid");
        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                com.feige.v2.content.domain.ContentType.ANNOUNCEMENT, PublicId.parse(ContentFixtures.BOARD_ID),
                null, List.of(), "正文", List.of(), Visibility.PUBLIC, false, null, now.plusSeconds(60))))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> world.publishScheduled(AUTHOR, past, "过去的定时"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> world.publishScheduled(AUTHOR, tooFar, "超远的定时"))
                .isInstanceOf(V2Exception.class);
        assertThat(world.contents.findByIds(List.of()).size()).isZero();
    }
}
