package com.feige.v2.content;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentPartyState;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.content.port.InMemoryPartyRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 组局报名/退出的边界：作者自报名、容量、截止、重复与重报。 */
@DisplayName("组局报名边界（V83）")
class PartySignupTest {
    @Test
    void schoolCanPauseNewSignups() {
        var world = worldWithParties();
        var id = publishParty(world, PublicId.random(), 4, null);
        world.service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().verified, 4));
        assertThatThrownBy(() -> world.service.joinParty(joiner(world, PublicId.random()).context(), id))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    /** 组局时间取相对真实时钟的未来（服务端校验 partyAt 晚于当前时刻）。 */
    private static final Instant PARTY_AT = Instant.now().plusSeconds(7 * 86_400L);

    private InMemoryPartyRepository parties = new InMemoryPartyRepository();

    private ContentFixtures.World worldWithParties() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.service.setPartyRepository(parties);
        world.outlets.setPartyRepository(parties);
        return world;
    }

    private static ContentFixtures.CommandFixture writer(ContentFixtures.World world, PublicId authorId) {
        world.authors.registerIfAbsent(authorId, "组局作者-" + authorId.value().substring(24),
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return new ContentFixtures.CommandFixture(authorId, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "party" + authorId.value().substring(28));
    }

    private PublicId publishParty(ContentFixtures.World world, PublicId authorId, int capacity,
                                  Instant signupDeadline) {
        ContentFixtures.CommandFixture writer = writer(world, authorId);
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.PARTY, null, "周末桌游局", List.of(), "来四人桌游",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null, List.of(),
                null, new PartyFacts(PARTY_AT, signupDeadline, "五四广场", capacity))).contentId();
        // PARTY 需审核：人工通过后才可被报名
        world.approve(contentId);
        return contentId;
    }

    private static ContentFixtures.CommandFixture joiner(ContentFixtures.World world, PublicId accountId) {
        world.authors.registerIfAbsent(accountId, "同学-" + accountId.value().substring(28),
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return new ContentFixtures.CommandFixture(accountId, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "join" + accountId.value().substring(28));
    }

    @Test
    @DisplayName("作者不能报名自己的组局")
    void authorCannotJoinOwnParty() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        ContentFixtures.CommandFixture author = joiner(world, authorId);

        assertThatThrownBy(() -> world.service.joinParty(author.context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("两名同学报名成功；重复报名幂等；退出后可重新报名")
    void joinQuitAndRejoinCycle() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        ContentFixtures.CommandFixture joiner = joiner(world, PublicId.random());

        ContentPartyState joined = world.service.joinParty(joiner.context(), contentId);
        assertThat(joined.signedUpCount()).isEqualTo(1);
        assertThat(joined.viewerJoined()).isTrue();

        // 重复报名幂等：同键 = 同一命令重放，早退返回当前报名态（A5 口径）
        ContentPartyState again = world.service.joinParty(joiner.context(), contentId);
        assertThat(again.signedUpCount()).isEqualTo(1);

        // 退出后计数回落、viewerJoined 翻 false（退出是用户的新动作：生产客户端每动作生成新键，这里同口径换键）
        ContentPartyState quit = world.service.quitParty(
                joiner.withIdempotencyKey("quit-" + joiner.actorId().value().substring(28)).context(), contentId);
        assertThat(quit.signedUpCount()).isEqualTo(0);
        assertThat(quit.viewerJoined()).isFalse();

        // 重新报名（REJOINED）：同样新动作新键——仓储层按 (actor,target) 唯一键判 REJOINED，
        // 与命令幂等（同键重放早退）两层各司其职
        ContentPartyState rejoined = world.service.joinParty(
                joiner.withIdempotencyKey("rejoin-" + joiner.actorId().value().substring(28)).context(), contentId);
        assertThat(rejoined.signedUpCount()).isEqualTo(1);
        assertThat(rejoined.viewerJoined()).isTrue();
    }

    @Test
    @DisplayName("容量满：第三人报名回 409 组局已满员")
    void capacityFullRejectsThirdJoiner() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 2, null);
        ContentFixtures.CommandFixture first = joiner(world, PublicId.random());
        ContentFixtures.CommandFixture second = joiner(world, PublicId.random());
        ContentFixtures.CommandFixture third = joiner(world, PublicId.random());

        world.service.joinParty(first.context(), contentId);
        world.service.joinParty(second.context(), contentId);
        assertThatThrownBy(() -> world.service.joinParty(third.context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("报名截止后：回 400 报名已截止")
    void deadlinePassedRejects() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        // 截止=发布时刻（fixture 时钟）+1h。必须用 world.time.now() 而非墙钟：服务端报名校验读的是
        // fixture 可变时钟（固定起点 2026-09-18），用墙钟 now 作截止会随真实日期漂移导致测试抖红。
        world.time.set(Instant.parse("2026-09-18T10:00:00Z"));
        PublicId contentId = publishParty(world, authorId, 4, world.time.now().plusSeconds(3600));
        world.time.advance(java.time.Duration.ofDays(40));
        ContentFixtures.CommandFixture late = joiner(world, PublicId.random());

        assertThatThrownBy(() -> world.service.joinParty(late.context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
