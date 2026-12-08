package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.OutletProjection;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 匿名内容脱敏验收：所有出口只允许出现 pseudonymId，真实 authorId 不得进入
 * DTO、事件负载、索引文档、通知镜像或缓存 key。
 */
@DisplayName("匿名内容全域脱敏")
class AnonymousContentMaskingTest {

    private static final PublicId ANON_AUTHOR = PublicId.parse(ContentFixtures.ANON_AUTHOR_ID);
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c3");

    @Test
    @DisplayName("八个出口只返回别名，作者视角也一样")
    void everyOutletExposesOnlyPseudonym() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(ANON_AUTHOR, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        PublicId pseudonym = world.authors.pseudonymFor(ANON_AUTHOR, ContentFixtures.SCHOOL_A);
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        ContentDetailView detail = world.outlets.detail(reader, contentId);
        assertThat(detail.author().masked()).isTrue();
        assertThat(detail.author().exposedAuthorId()).isEqualTo(pseudonym);
        assertThat(detail.body().exposedAuthorId()).isEqualTo(pseudonym);
        assertThat(detail.comments()).isEmpty();
        var comments = world.outlets.commentThread(reader, contentId, null);
        assertThat(comments).hasSize(1);
        assertThat(comments.getFirst().author().exposedAuthorId()).isEqualTo(pseudonym);

        List<OutletProjection> textOutlets = List.of(
                world.outlets.searchSummary(reader, contentId),
                world.outlets.notificationBody(reader, contentId),
                world.outlets.realtimeBody(reader, contentId),
                world.outlets.aiSummaryInput(reader, contentId));
        textOutlets.forEach(projection -> {
            assertThat(projection.allowed()).isTrue();
            assertThat(projection.exposedAuthorId()).isEqualTo(pseudonym);
        });

        CursorPage<ContentListItem> page = world.service.profileFeed(reader, ContentFixtures.SCHOOL_A,
                ANON_AUTHOR, null, 20);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).author().exposedAuthorId()).isEqualTo(pseudonym);

        // 作者本人视角也必须看到别名：否则"我发的匿名帖"列表会把别名与真实身份同时暴露。
        ContentDetailView ownView = world.outlets.detail(ContentFixtures.viewer(ANON_AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A), contentId);
        assertThat(ownView.author().exposedAuthorId()).isEqualTo(pseudonym);
        assertThat(ownView.body().allowed()).isTrue();
    }

    @Test
    @DisplayName("事件、索引文档与通知镜像里都没有真实作者 ID")
    void eventsIndexAndNotificationCarryNoRealAuthorId() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(ANON_AUTHOR, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        PublicId pseudonym = world.authors.pseudonymFor(ANON_AUTHOR, ContentFixtures.SCHOOL_A);
        String realId = ANON_AUTHOR.value();

        assertThat(world.events.published).isNotEmpty();
        assertThat(world.events.published).extracting(DomainEventEnvelope::eventType)
                .contains("content.published", "search.indexUpsert");
        // 事件负载与信封字段都要检查：真实作者 ID 一旦进事件，下游所有读模型都会永久带毒。
        world.events.published.forEach(envelope -> assertThat(envelope.toString()).doesNotContain(realId));

        var document = world.search.docs.get(contentId.value());
        assertThat(document).isNotNull();
        assertThat(document.exposedAuthorId()).isEqualTo(pseudonym.value());
        assertThat(document.anonymousAuthor()).isTrue();
        assertThat(String.valueOf(document)).doesNotContain(realId);

        assertThat(world.notifications.mirrored).hasSize(1);
        assertThat(world.notifications.mirrored.get(0).exposedAuthorId()).isEqualTo(pseudonym);
        assertThat(String.valueOf(world.notifications.mirrored.get(0))).doesNotContain(realId);
    }

    @Test
    @DisplayName("缓存 key 用别名分片：真实 authorId 不出现在任何 key 里")
    void cacheKeysNeverContainRealAuthorId() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(ANON_AUTHOR, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        PublicId pseudonym = world.authors.pseudonymFor(ANON_AUTHOR, ContentFixtures.SCHOOL_A);
        long version = world.accessPolicy.policyOf(ContentFixtures.SCHOOL_A).policyVersion();
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        String listKey = world.keys.list(ContentFixtures.SCHOOL_A, version, reader,
                com.feige.v2.content.domain.ContentListQuery.authorHome(ContentFixtures.SCHOOL_A, ANON_AUTHOR, null,
                        20), pseudonym);
        assertThat(listKey).contains(pseudonym.value()).doesNotContain(ANON_AUTHOR.value());
        assertThat(world.cache.entries.keySet()).noneMatch(key -> key.contains(ANON_AUTHOR.value()));
        assertThat(world.keys.outlet(ContentOutlet.DETAIL, ContentFixtures.SCHOOL_A, version, reader, contentId))
                .doesNotContain(ANON_AUTHOR.value());
    }

    @Test
    @DisplayName("闸门生效时匿名内容同样只返回占位文案，别名也不披露")
    void gatedAnonymousContentDisclosesNothing() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        PublicId contentId = world.publishVerifiedAuthorPost(ANON_AUTHOR, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess unverified = ViewerAccess.anonymous(ContentFixtures.SCHOOL_A, 1L);

        ContentDetailView view = world.outlets.detail(unverified, contentId);
        assertThat(view.body().allowed()).isFalse();
        assertThat(view.body().text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(view.author().exposedAuthorId()).isNull();
        assertThat(view.comments()).isEmpty();
    }

    @Test
    @DisplayName("V138 写路径：端口未注入 → persona 分配零感知跳过（存量链路不破坏）")
    void personaPortAbsentIsZeroPerception() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        ContentFixtures.RecordingPersonaPort probe = new ContentFixtures.RecordingPersonaPort();

        world.publishUnderReview(ANON_AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY);

        // 未注入端口/密钥供给器：发布照常成功，只是没有 persona 可分配（纯内容单测切片口径）。
        assertThat(probe.assignCalls.get()).isZero();
        assertThat(probe.assigned).isEmpty();
    }

    @Test
    @DisplayName("V138 写路径：匿名发布 assign 帖主 persona；同 (帖, 人) 恒定，跨帖重随机；非匿名不触碰")
    void anonymousPublishAssignsStableOwnerPersona() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        ContentFixtures.RecordingPersonaPort personas = new ContentFixtures.RecordingPersonaPort();
        byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        world.service.setAnonymousPersonaPort(personas);
        world.service.setAnonymousPersonaSecretSupplier(() -> secret);

        PublicId first = world.publishUnderReview(ANON_AUTHOR, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, true, ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY);
        // 同作者第二帖：fixtures 的便捷发布对同作者复用同一幂等键（会触发重放早退），
        // 这里手工换幂等键再发一帖——种子掺 contentId，跨帖必须重随机（防跨帖关联，G6/D1）。
        ContentFixtures.CommandFixture secondWriter = new ContentFixtures.CommandFixture(ANON_AUTHOR,
                ActorRole.STUDENT, ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, "publish-second-post");
        PublicId second = world.service.publish(secondWriter.context(),
                new ContentCommands.Publish(com.feige.v2.content.domain.ContentType.POST,
                        PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), ContentFixtures.SECRET_BODY, List.of(),
                        ContentVisibilitySnapshot.Visibility.PUBLIC, true, null, null)).contentId();
        // 非匿名发布完全不触碰 persona 链路。
        world.publishUnderReview(READER, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY);

        assertThat(personas.assignCalls.get()).isEqualTo(2);
        // 帖主 persona 与 kernel 派生口径逐位一致：attempt 0（帖主冲突集恒空）。
        byte[] expectedSeed = com.feige.v2.kernel.anon.AnonymousPersonaGenerator.deriveSeed(
                secret, first.value(), ANON_AUTHOR.value());
        com.feige.v2.kernel.anon.AnonymousPersona expectedFirst =
                com.feige.v2.kernel.anon.AnonymousPersonaGenerator.derive(expectedSeed, 0);
        com.feige.v2.kernel.anon.AnonymousPersona expectedSecond =
                com.feige.v2.kernel.anon.AnonymousPersonaGenerator.derive(
                        com.feige.v2.kernel.anon.AnonymousPersonaGenerator.deriveSeed(
                                secret, second.value(), ANON_AUTHOR.value()), 0);
        assertThat(personas.assigned.get(first.value())).isEqualTo(expectedFirst);
        assertThat(personas.assigned.get(second.value())).isEqualTo(expectedSecond);
        // 同 (帖, 人) 重派生恒同（读侧随时可复现同一身份）。
        assertThat(com.feige.v2.kernel.anon.AnonymousPersonaGenerator.derive(
                com.feige.v2.kernel.anon.AnonymousPersonaGenerator.deriveSeed(
                        secret, first.value(), ANON_AUTHOR.value()), 0)).isEqualTo(expectedFirst);
        // 跨帖重随机：同作者两帖 persona 不同。
        assertThat(personas.assigned.get(first.value()))
                .isNotEqualTo(personas.assigned.get(second.value()));
    }

    @Test
    @DisplayName("V138 fail-closed：端口已装配但派生密钥为空 → 匿名发布显式 503，非匿名照常")
    void emptyPersonaSecretRejectsAnonymousPublishOnly() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        ContentFixtures.RecordingPersonaPort personas = new ContentFixtures.RecordingPersonaPort();
        world.service.setAnonymousPersonaPort(personas);
        world.service.setAnonymousPersonaSecretSupplier(() -> new byte[0]);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.publishUnderReview(ANON_AUTHOR,
                        VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, true,
                        ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("persona 派生密钥缺失");
        assertThat(personas.assignCalls.get()).isZero();

        // 非匿名发布不受 fail-closed 影响。
        world.publishUnderReview(ANON_AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY);
        assertThat(personas.assignCalls.get()).isZero();
    }
}
