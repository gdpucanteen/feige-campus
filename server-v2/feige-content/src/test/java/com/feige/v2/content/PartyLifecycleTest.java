package com.feige.v2.content;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentApplicationService;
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

/**
 * 组局生命周期回归（P0-4/P0-8/P1，2026-11-06）。
 *
 * <p>钉四件事：
 * <ol>
 *   <li>报名截止不许落在过去（"生而死局"防线）；</li>
 *   <li>帖子被删除/隐藏后成员仍能退出报名（数据卫生权利），读回组局态不 500；</li>
 *   <li>组织者关闭报名：join 恒 409、quit 与名册不受影响、关闭幂等、名册只认组织者与管理员；</li>
 *   <li>报名/退出打组织者通知（重放不打扰）。</li>
 * </ol>
 */
@DisplayName("组局生命周期（P0-4/P0-8）")
class PartyLifecycleTest {

    /** 组局时间取相对真实时钟的未来（服务端校验 partyAt 晚于当前时刻）。 */
    private static final Instant PARTY_AT = Instant.now().plusSeconds(7 * 86_400L);

    private InMemoryPartyRepository parties = new InMemoryPartyRepository();
    private RecordingPartyNotifications notifications = new RecordingPartyNotifications();

    private ContentFixtures.World worldWithParties() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.service.setPartyRepository(parties);
        world.outlets.setPartyRepository(parties);
        world.service.setPartyNotificationPort(notifications);
        return world;
    }

    private static ContentFixtures.CommandFixture writer(ContentFixtures.World world, PublicId authorId) {
        world.authors.registerIfAbsent(authorId, "组局作者 A", ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED);
        return new ContentFixtures.CommandFixture(authorId, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, "party-key-0001");
    }

    private static ContentFixtures.CommandFixture joiner(ContentFixtures.World world, PublicId accountId,
                                                         String keySuffix) {
        world.authors.registerIfAbsent(accountId, "同学-" + accountId.value().substring(28),
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return new ContentFixtures.CommandFixture(accountId, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, keySuffix);
    }

    private PublicId publishParty(ContentFixtures.World world, PublicId authorId, int capacity,
                                  Instant signupDeadline) {
        ContentFixtures.CommandFixture writer = writer(world, authorId);
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                ContentType.PARTY, null, "周末桌游局", List.of(), "来四人桌游",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null, List.of(),
                null, new PartyFacts(PARTY_AT, signupDeadline, "五四广场", capacity))).contentId();
        world.approve(contentId);
        return contentId;
    }

    @Test
    @DisplayName("P0-4 复现旧缺陷：报名截止落在过去必须 400，不得生成生而死局")
    void rejectsPastSignupDeadline() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();

        Instant now = world.time.now();
        assertThatThrownBy(() -> publishParty(world, authorId, 4, now.minusSeconds(60)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("P0-4 复现旧缺陷：组局帖被删除后成员仍能退出报名，读回组局态不 500")
    void quitWorksAfterContentDeleted() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        ContentFixtures.CommandFixture member = joiner(world, PublicId.random(), "join-key-a0001");
        world.service.joinParty(member.context(), contentId);

        world.service.delete(writer(world, authorId).context(), contentId);

        ContentPartyState after = world.service.quitParty(member.context(), contentId);
        assertThat(after.signedUpCount()).isZero();
        assertThat(after.viewerJoined()).isFalse();
    }

    @Test
    @DisplayName("P0-4/8：组织者关闭报名后 join 恒 409；quit 与名册不受影响；关闭幂等")
    void closeBlocksJoinButNotQuitOrRoster() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        ContentFixtures.CommandFixture member = joiner(world, PublicId.random(), "join-key-b0001");
        world.service.joinParty(member.context(), contentId);

        ContentPartyState closed = world.service.closeParty(writer(world, authorId).context(), contentId);
        assertThat(closed.closed()).isTrue();

        assertThatThrownBy(() -> world.service.joinParty(joiner(world, PublicId.random(), "join-key-b0002")
                        .context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        // 已入局成员查询/退出不受影响
        ContentPartyState quit = world.service.quitParty(member.context(), contentId);
        assertThat(quit.closed()).isTrue();
        assertThat(quit.signedUpCount()).isZero();

        // 关闭幂等：再关一次仍成功且事实不变
        ContentPartyState reclose = world.service.closeParty(writer(world, authorId).context(), contentId);
        assertThat(reclose.closed()).isTrue();
        assertThat(reclose.signedUpCount()).isZero();
    }

    @Test
    @DisplayName("名册只认组织者与管理员；成员/陌生人 403")
    void rosterAccessControl() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        PublicId memberId = PublicId.random();
        world.service.joinParty(joiner(world, memberId, "join-key-c0001").context(), contentId);

        var organizerView = world.service.partyMembers(writer(world, authorId).context(), contentId);
        assertThat(organizerView).hasSize(1);
        assertThat(organizerView.get(0).accountId()).isEqualTo(memberId.value());

        assertThatThrownBy(() -> world.service.partyMembers(joiner(world, PublicId.random(), "join-key-c0002")
                        .context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("报名/退出打组织者通知；重复报名（重放/幂等）不打扰")
    void notifiesOrganizerOnJoinAndQuit() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);
        ContentFixtures.CommandFixture member = joiner(world, PublicId.random(), "join-key-d0001");

        world.service.joinParty(member.context(), contentId);
        assertThat(notifications.joined.get()).isEqualTo(1);

        // 同键重放：无第二条通知
        world.service.joinParty(member.context(), contentId);
        assertThat(notifications.joined.get()).as("幂等重放不打扰组织者").isEqualTo(1);

        world.service.quitParty(member.context(), contentId);
        assertThat(notifications.quitted.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("非组织者不能关闭报名")
    void onlyOrganizerCanClose() {
        ContentFixtures.World world = worldWithParties();
        PublicId authorId = PublicId.random();
        PublicId contentId = publishParty(world, authorId, 4, null);

        assertThatThrownBy(() -> world.service.closeParty(joiner(world, PublicId.random(), "join-key-e0001")
                        .context(), contentId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    /** 通知端口记录器：数报名/退出通知条数。 */
    private static final class RecordingPartyNotifications
            implements com.feige.v2.content.port.PartyNotificationPort {

        final AtomicInteger joined = new AtomicInteger();
        final AtomicInteger quitted = new AtomicInteger();

        @Override
        public void onMemberJoined(long tenantId, PublicId contentId, PublicId organizerId, PublicId memberId) {
            joined.incrementAndGet();
        }

        @Override
        public void onMemberQuit(long tenantId, PublicId contentId, PublicId organizerId, PublicId memberId) {
            quitted.incrementAndGet();
        }
    }
}
