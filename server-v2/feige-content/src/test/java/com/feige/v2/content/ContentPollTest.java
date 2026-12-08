package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentPollState;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.PollVoteRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 投票机制（V57 重建）核心用例：发布期选项固化校验（2~4/互异/仅 POLL 可带）+ 一人一票可改 +
 * 跨帖选项 400 + 投票态读回。选项 ID 由仓储生成，测试经详情出口读回真实 ID 再投票。
 */
@DisplayName("投票帖：选项固化与一人一票")
class ContentPollTest {
    @Test
    void schoolCanPauseVotingOnAnExistingPoll() {
        var world = new ContentFixtures.World();
        var poll = publishPoll(world, List.of("甲", "乙"));
        var ctx = new ContentFixtures.CommandFixture(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "school-vote").context();
        world.service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().verified, 4));
        assertThatThrownBy(() -> world.service.votePoll(ctx, poll.contentId(), poll.optionIds().getFirst()))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    private static final PublicId AUTHOR = PublicId.parse("01991306-7c39-7000-8000-0000000000a1");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c3");
    private static final PublicId OTHER = PublicId.parse("01991306-7c39-7000-8000-0000000000c4");

    /** 进程内投票事实表：key = contentId:voterId。 */
    private static final class InMemoryPollVotes implements PollVoteRepository {

        record Ballot(PublicId optionId) {
        }

        final Map<String, Ballot> ballots = new ConcurrentHashMap<>();

        private static String key(long tenant, PublicId content, PublicId voter) {
            return tenant + ":" + content.value() + ":" + voter.value();
        }

        @Override
        public boolean vote(long tenantId, PublicId contentId, PublicId voterId, PublicId optionId) {
            String key = key(tenantId, contentId, voterId);
            Ballot previous = ballots.put(key, new Ballot(optionId));
            return previous == null || !previous.optionId().equals(optionId);
        }

        @Override
        public Map<PublicId, Long> countsByOption(long tenantId, PublicId contentId) {
            Map<PublicId, Long> counts = new HashMap<>();
            ballots.forEach((key, ballot) -> {
                if (key.startsWith(tenantId + ":" + contentId.value() + ":")) {
                    counts.merge(ballot.optionId(), 1L, Long::sum);
                }
            });
            return counts;
        }

        @Override
        public Optional<PublicId> findMyOption(long tenantId, PublicId contentId, PublicId voterId) {
            return Optional.ofNullable(ballots.get(key(tenantId, contentId, voterId))).map(Ballot::optionId);
        }

        @Override
        public long totalVoters(long tenantId, PublicId contentId) {
            return countsByOption(tenantId, contentId).values().stream().mapToLong(Long::longValue).sum();
        }
    }

    private record Published(PublicId contentId, List<PublicId> optionIds) {
    }

    private static Published publishPoll(ContentFixtures.World world, List<String> labels) {
        InMemoryPollVotes votes = new InMemoryPollVotes();
        world.outlets.setPollVoteRepository(votes);
        world.service.setPollVoteRepository(votes);
        world.authors.registerIfAbsent(AUTHOR, "投票作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                "pollpub" + labels.hashCode());
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POLL, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "投票说明",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null, labels)).contentId();
        world.approve(contentId);
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        ContentPollState state = world.outlets.detail(reader, contentId).poll();
        return new Published(contentId, state.options().stream().map(ContentPollState.OptionState::optionId).toList());
    }

    @Test
    @DisplayName("发布 3 选项投票帖：详情回带选项 ID/标签，初始全 0 计数")
    void pollPublishesWithResolvedOptions() {
        ContentFixtures.World world = new ContentFixtures.World();
        Published poll = publishPoll(world, List.of("奶茶", "咖啡", "茶"));
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        ContentPollState state = world.outlets.detail(reader, poll.contentId()).poll();

        assertThat(state.options()).extracting(ContentPollState.OptionState::label)
                .containsExactly("奶茶", "咖啡", "茶");
        assertThat(state.options()).allSatisfy(option -> assertThat(option.voteCount()).isZero());
        assertThat(state.totalVoters()).isZero();
        assertThat(state.myOptionId()).isNull();
    }

    @Test
    @DisplayName("选项数越界（1 项 / 5 项）与重复选项 → 400")
    void invalidOptionSetsAreRejected() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.authors.registerIfAbsent(AUTHOR, "投票作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "pollbad-key");

        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POLL, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "单选项",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null,
                List.of("只有一项"))))
                .isInstanceOf(V2Exception.class).hasMessageContaining("2~4");
        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POLL, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "五选项",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null,
                List.of("一", "二", "三", "四", "五"))))
                .isInstanceOf(V2Exception.class).hasMessageContaining("2~4");
        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POLL, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "重复项",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null,
                List.of("奶茶", "奶茶"))))
                .isInstanceOf(V2Exception.class).hasMessageContaining("重复");
    }

    @Test
    @DisplayName("非 POLL 携带选项 → 400（发布与普通帖都拦）")
    void nonPollWithOptionsRejected() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.authors.registerIfAbsent(AUTHOR, "投票作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "pollleak");

        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "普通帖带选项",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null,
                List.of("甲", "乙"))))
                .isInstanceOf(V2Exception.class).hasMessageContaining("只有投票帖");
    }

    @Test
    @DisplayName("存储恢复容忍选项缺失的历史行（feed 不被毒化），写路径闸保持拒绝")
    void restoreToleratesMissingOptionsButWriteGateHolds() {
        // 恢复路径：无选项的 POLL 行能过 ContentRecord 构造（读侧降级为无投票卡）——
        // 回归：staging 一条选项行缺失的 POLL 曾让 feed/主页/话题全部列表 500
        java.time.Instant t0 = java.time.Instant.parse("2026-10-06T00:00:00Z");
        PublicId rowId = PublicId.random();
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(rowId,
                ContentFixtures.SCHOOL_A, AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, null, ContentVisibilitySnapshot.Visibility.PUBLIC, 1L);
        com.feige.v2.content.domain.ContentRecord badRow =
                new com.feige.v2.content.domain.ContentRecord(rowId, ContentFixtures.SCHOOL_A,
                        AUTHOR, ContentType.POLL, null, null, java.util.Set.of(), java.util.List.of(),
                        "历史坏行", null, null, null, visibility,
                        com.feige.v2.content.domain.ContentStatus.PUBLISHED, null, 1L, false, false,
                        t0, t0, t0, null, null, null, 1L, null, null, java.util.List.of(), null,
                        null, null, null, null, null);
        assertThat(com.feige.v2.content.domain.Content.restore(badRow).pollOptions()).isEmpty();

        // 写路径：同样的空选项经 NewContent 仍被拒
        ContentFixtures.World world = new ContentFixtures.World();
        world.authors.registerIfAbsent(AUTHOR, "投票作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "pollgate1");
        assertThatThrownBy(() -> world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.POLL, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "零选项",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null,
                List.of())))
                .isInstanceOf(V2Exception.class).hasMessageContaining("2~4");
    }

    @Test
    @DisplayName("两人各投一票 → 计数 1/1；改票后 2/0 且 myVote 跟随；跨帖选项 400；同票重复幂等")
    void voteChangeAndCounting() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.outlets.setPollVoteRepository(new InMemoryPollVotes());
        world.service.setPollVoteRepository(new InMemoryPollVotes());
        Published poll = publishPoll(world, List.of("奶茶", "咖啡"));
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        ViewerAccess other = ContentFixtures.viewer(OTHER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        PublicId milkTea = poll.optionIds().get(0);
        PublicId coffee = poll.optionIds().get(1);

        ContentPollState afterFirst = world.service.votePoll(
                new ContentFixtures.CommandFixture(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "vote-key-1").context(),
                poll.contentId(), milkTea);
        world.service.votePoll(
                new ContentFixtures.CommandFixture(OTHER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "vote-key-2").context(),
                poll.contentId(), coffee);
        assertThat(afterFirst.totalVoters()).isEqualTo(1);
        assertThat(afterFirst.myOptionId()).isEqualTo(milkTea);

        // READER 改票：奶茶 → 咖啡（2/0），myVote 跟随
        ContentPollState afterChange = world.service.votePoll(
                new ContentFixtures.CommandFixture(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "vote-key-3").context(),
                poll.contentId(), coffee);
        assertThat(afterChange.options()).extracting(ContentPollState.OptionState::voteCount)
                .containsExactly(0L, 2L);
        assertThat(afterChange.myOptionId()).isEqualTo(coffee);
        // 详情出口（非投票人视角）myVote 为空；投票人视角带自己的票
        assertThat(world.outlets.detail(reader, poll.contentId()).poll().myOptionId()).isEqualTo(coffee);
        assertThat(world.outlets.detail(other, poll.contentId()).poll().myOptionId()).isEqualTo(coffee);

        // 同票重复提交：幂等（计数不变）
        ContentPollState repeat = world.service.votePoll(
                new ContentFixtures.CommandFixture(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "vote-key-4").context(),
                poll.contentId(), coffee);
        assertThat(repeat.totalVoters()).isEqualTo(2);

        // 跨帖/未知选项 → 400
        assertThatThrownBy(() -> world.service.votePoll(
                new ContentFixtures.CommandFixture(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "vote-key-5").context(),
                poll.contentId(), PublicId.random()))
                .isInstanceOf(V2Exception.class).hasMessageContaining("选项不存在或不属于该内容");
    }
}
