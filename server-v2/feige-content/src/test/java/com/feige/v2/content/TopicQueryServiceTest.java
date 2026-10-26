package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题系统 v1 读用例：广场分页透传、话题 404 闸、话题流只回流挂在该话题下的已过审内容，
 * 页大小钳制在 100（与契约 maxItems 一致）。
 */
@DisplayName("话题查询服务")
class TopicQueryServiceTest {

    private static final PublicId TOPIC = PublicId.parse("01991306-7c39-7000-8000-0000000001a1");
    private static final PublicId AUTHOR = PublicId.parse("01991306-7c39-7000-8000-0000000000a1");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c3");
    private static final PublicId MISSING_TOPIC = PublicId.parse("01991306-7c39-7000-8000-0000000009a9");

    @Test
    @DisplayName("话题流只含挂在话题下的已过审内容（scope=TOPIC 过滤生效）")
    void topicFeedReturnsOnlyTopicContent() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.outlets.setBlockVisibilityPort(null);
        TopicQueryService service = new TopicQueryService(singleTopicPort(), world.outlets,
                () -> world.settings);

        PublicId inTopic = publish(world, List.of(TOPIC), "话题内帖子");
        PublicId noTopic = publish(world, List.of(), "无话题帖子");
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = service.topicFeed(reader, ContentFixtures.SCHOOL_A,
                TOPIC, null, 20);

        assertThat(page.items()).extracting(ContentListItem::contentId).containsExactly(inTopic);
        assertThat(page.items()).extracting(ContentListItem::contentId).doesNotContain(noTopic);
    }

    @Test
    @DisplayName("话题不存在：feed 与详情统一 404")
    void missingTopicFails404() {
        ContentFixtures.World world = new ContentFixtures.World();
        TopicQueryService service = new TopicQueryService(singleTopicPort(), world.outlets,
                () -> world.settings);
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        assertThatThrownBy(() -> service.topicFeed(reader, ContentFixtures.SCHOOL_A, MISSING_TOPIC, null, 20))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("话题不存在");
        assertThatThrownBy(() -> service.topicDetail(ContentFixtures.SCHOOL_A, MISSING_TOPIC))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("话题不存在");
    }

    @Test
    @DisplayName("广场分页：limit 钳制到 100，游标与 hasMore 原样透传")
    void listTopicsClampsLimitAndDelegates() {
        ContentFixtures.World world = new ContentFixtures.World();
        AtomicInteger askedLimit = new AtomicInteger();
        TopicQueryPort port = new TopicQueryPort() {
            @Override
            public CursorPage<TopicSummary> listActive(long tenantId, String cursor, int limit) {
                askedLimit.set(limit);
                return new CursorPage<>(List.of(summary("二手好物")), "cursor-1", true);
            }

            @Override
            public Optional<TopicSummary> findActive(long tenantId, PublicId topicId) {
                return Optional.empty();
            }

            @Override
            public List<TopicSummary> findActiveByIds(long tenantId, java.util.Collection<PublicId> topicIds) {
                return List.of();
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
        TopicQueryService service = new TopicQueryService(port, world.outlets, () -> world.settings);

        CursorPage<TopicQueryPort.TopicSummary> page = service.listTopics(ContentFixtures.SCHOOL_A,
                "cursor-0", 500);

        assertThat(askedLimit.get()).isEqualTo(100);
        assertThat(page.items()).extracting(TopicQueryPort.TopicSummary::name).containsExactly("二手好物");
        assertThat(page.nextCursor()).isEqualTo("cursor-1");
        assertThat(page.hasMore()).isTrue();
    }

    // ------------------------------------------------------------------ fixtures

    private static TopicQueryPort.TopicSummary summary(String name) {
        return new TopicQueryPort.TopicSummary(TOPIC, name, 1L, Instant.parse("2026-10-06T00:00:00Z"));
    }

    private static TopicQueryPort singleTopicPort() {
        return new TopicQueryPort() {
            @Override
            public CursorPage<TopicSummary> listActive(long tenantId, String cursor, int limit) {
                return new CursorPage<>(List.of(summary("校园树洞")), null, false);
            }

            @Override
            public Optional<TopicSummary> findActive(long tenantId, PublicId topicId) {
                return topicId.equals(TOPIC) ? Optional.of(summary("校园树洞")) : Optional.empty();
            }

            @Override
            public List<TopicSummary> findActiveByIds(long tenantId, java.util.Collection<PublicId> topicIds) {
                return topicIds.contains(TOPIC) ? List.of(summary("校园树洞")) : List.of();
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

    private static PublicId publish(ContentFixtures.World world, List<PublicId> topicIds, String body) {
        world.authors.registerIfAbsent(AUTHOR, "话题作者-" + body.hashCode(), ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR,
                ActorRole.STUDENT, ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, "topicpub" + body.hashCode());
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                com.feige.v2.content.domain.ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID),
                null, topicIds, body, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false,
                null, null)).contentId();
        world.approve(contentId);
        return contentId;
    }
}
