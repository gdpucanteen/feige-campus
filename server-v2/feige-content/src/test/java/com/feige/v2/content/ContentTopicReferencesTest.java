package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.TopicRef;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题引用全链（2026-10-06）：写路径存在性闸（未知话题 400）+ 读出口回带解析后的话题名 +
 * 端口缺席时的零感知降级。编辑三态（null=保留/空=清空/非空=替换）由领域 editContent 承担，这里覆盖非空替换。
 */
@DisplayName("内容话题引用：写校验 + 读解析")
class ContentTopicReferencesTest {

    private static final PublicId TOPIC_A = PublicId.parse("01991306-7c39-7000-8000-0000000002a1");
    private static final PublicId TOPIC_DEAD = PublicId.parse("01991306-7c39-7000-8000-0000000002a2");
    private static final PublicId AUTHOR = PublicId.parse("01991306-7c39-7000-8000-0000000000a1");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c3");

    /** 只认 TOPIC_A 的端口：TOPIC_DEAD 视为已停用。 */
    private static TopicQueryPort aliveOnlyPort() {
        return new TopicQueryPort() {
            @Override
            public CursorPage<TopicSummary> listActive(long tenantId, String cursor, int limit) {
                return CursorPage.empty();
            }

            @Override
            public Optional<TopicSummary> findActive(long tenantId, PublicId topicId) {
                return topicId.equals(TOPIC_A) ? Optional.of(summary(TOPIC_A, "校园树洞")) : Optional.empty();
            }

            @Override
            public List<TopicSummary> findActiveByIds(long tenantId, java.util.Collection<PublicId> topicIds) {
                return topicIds.contains(TOPIC_A) ? List.of(summary(TOPIC_A, "校园树洞")) : List.of();
            }

            /** 编译补齐（在途工作树新增的端口方法）：本测试不消费改名语义，恒 empty。 */
            @Override
            public Optional<TopicSummary> renameActive(long tenantId, PublicId topicId, String name) {
                return Optional.empty();
            }

            /** 编译补齐（在途工作树新增的端口方法）：本测试不消费归档语义，恒 false。 */
            @Override
            public boolean archiveActive(long tenantId, PublicId topicId) {
                return false;
            }

            @Override
            public boolean createIfActiveAbsent(long tenantId, String name) {
                return true;
            }

            @Override
            public Optional<TopicSummary> findActiveByName(long tenantId, String name) {
                return Optional.empty();
            }
        };
    }

    private static TopicQueryPort.TopicSummary summary(PublicId id, String name) {
        return new TopicQueryPort.TopicSummary(id, name, 0L, Instant.parse("2026-10-06T00:00:00Z"));
    }

    private static PublicId publish(ContentFixtures.World world, List<PublicId> topicIds, String body) {
        world.authors.registerIfAbsent(AUTHOR, "话题作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                "topref" + body.hashCode());
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null, topicIds, body, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)).contentId();
        world.approve(contentId);
        return contentId;
    }

    @Test
    @DisplayName("发布挂未知/停用话题 → 400，且内容不落库")
    void publishWithDeadTopicFails400() {
        ContentFixtures.World world = new ContentFixtures.World();
        TopicQueryPort port = aliveOnlyPort();
        world.service.setTopicQueryPort(port);
        world.authors.registerIfAbsent(AUTHOR, "话题作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "topref-dead");

        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(TOPIC_A, TOPIC_DEAD),
                "带死话题", List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("话题不存在或已停用");
        assertThat(world.contents.list(ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20)).items())
                .isEmpty();
    }

    @Test
    @DisplayName("发布挂有效话题 → 列表与详情出口回带解析后的话题名")
    void publishedTopicNamesRoundTrip() {
        ContentFixtures.World world = new ContentFixtures.World();
        TopicQueryPort port = aliveOnlyPort();
        world.service.setTopicQueryPort(port);
        world.outlets.setTopicQueryPort(port);
        PublicId contentId = publish(world, List.of(TOPIC_A), "挂话题的帖子");
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).topics())
                .extracting(TopicRef::name)
                .containsExactly("校园树洞");
        assertThat(world.outlets.detail(reader, contentId).topics())
                .extracting(TopicRef::id)
                .containsExactly(TOPIC_A);
    }

    @Test
    @DisplayName("端口缺席（未装配）：发布不校验、出口话题字段为空列表，行为零变化")
    void missingPortKeepsLegacyBehavior() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId contentId = publish(world, List.of(TOPIC_A), "无端口环境");
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).topics()).isEmpty();
        assertThat(world.outlets.detail(reader, contentId).topics()).isEmpty();
    }

    @Test
    @DisplayName("编辑非空 topicIds = 整体替换；详情回带新话题")
    void editReplacesTopics() {
        ContentFixtures.World world = new ContentFixtures.World();
        TopicQueryPort port = aliveOnlyPort();
        world.service.setTopicQueryPort(port);
        world.outlets.setTopicQueryPort(port);
        world.authors.registerIfAbsent(AUTHOR, "话题作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "topref-edit");
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "原帖",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null)).contentId();
        world.approve(contentId);
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        world.service.edit(writer.context(), contentId,
                new ContentCommands.Edit(null, null, List.of(TOPIC_A), null), null);
        // V-19 编辑即回审核队列；P2-14 后未过审内容对陌生读者不下发元数据——
        // 批准后再读，保持用例原意（编辑替换话题、详情回带新话题）
        world.approve(contentId);

        assertThat(world.outlets.detail(reader, contentId).topics())
                .extracting(TopicRef::name)
                .containsExactly("校园树洞");
    }
}
