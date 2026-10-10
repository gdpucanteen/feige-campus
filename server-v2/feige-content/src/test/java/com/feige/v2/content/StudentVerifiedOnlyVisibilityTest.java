package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.content.application.ContentListItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 帖级 VERIFIED_ONLY 可见性（V69）回归：这一档是作者写入时固化的快照，与校级策略闸相互独立。
 *
 * <p>三条边界：未认证作者不得发布（否则等于造一个谁都看不到的帖子还占人工审核位）；
 * 已认证作者发布后只有认证读者能读、未认证读者拿 STUDENT_VERIFICATION_REQUIRED；
 * 校级策略 OFF 时 PUBLIC 帖照常可读——帖级闸只作用于显式选择 VERIFIED_ONLY 的那一条。
 */
@DisplayName("帖级 VERIFIED_ONLY 可见性（V69）：认证闸写入与读取")
class StudentVerifiedOnlyVisibilityTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId VERIFIED_READER = id("c5");
    private static final PublicId UNVERIFIED_READER = id("c6");
    private static final PublicId ADMIN = PublicId.parse(ContentFixtures.ADMIN_ID);

    @Test
    @DisplayName("未认证作者发布 VERIFIED_ONLY → 400（仅认证用户可见），审核队列不留内容行")
    void unverifiedAuthorCannotPublishVerifiedOnly() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId amateur = id("f2");
        world.authors.registerIfAbsent(amateur, "未认证同学", ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED);

        assertThatThrownBy(() -> world.service.publish(
                new ContentFixtures.CommandFixture(amateur, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.UNVERIFIED, null, "verifiedonly-01").context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), ContentFixtures.SECRET_BODY, List.of(),
                        ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("仅认证用户可见");

        assertThatThrownBy(() -> world.service.publish(
                new ContentFixtures.CommandFixture(amateur, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                        VerificationStatus.UNVERIFIED, null, "verifiedonly-01").context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), ContentFixtures.SECRET_BODY, List.of(),
                        ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY, false, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 校验发生在落库之前：人工审核队列里不得留下这条自我埋葬的帖子
        ViewerAccess admin = ContentFixtures.viewer(ADMIN, ActorRole.SCHOOL_ADMIN, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        assertThat(world.service.reviewQueue(admin, ContentFixtures.SCHOOL_A, null, 20, "回归检查").items())
                .isEmpty();
    }

    @Test
    @DisplayName("已认证作者发布 VERIFIED_ONLY：认证读者可读全文，未认证读者按认证闸拒绝")
    void verifiedOnlyContentSeparatesVerifiedAndUnverifiedReaders() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId contentId = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY, ContentFixtures.SECRET_BODY);

        ViewerAccess verified = ContentFixtures.viewer(VERIFIED_READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        ViewerAccess unverified = ContentFixtures.viewer(UNVERIFIED_READER, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null);

        // 认证读者：详情与列表出口都放行正文
        ContentDetailView verifiedView = world.outlets.detail(verified, contentId);
        assertThat(verifiedView.body().allowed()).isTrue();
        assertThat(verifiedView.body().text()).contains(ContentFixtures.SECRET_BODY);
        assertThat(world.service.profileFeed(verified, ContentFixtures.SCHOOL_A, AUTHOR, null, 20).items())
                .hasSize(1);

        // 未认证读者：详情拒绝、正文只出占位文案、错误码 STUDENT_VERIFICATION_REQUIRED
        ContentDetailView denied = world.outlets.detail(unverified, contentId);
        assertThat(denied.body().allowed()).isFalse();
        assertThat(denied.body().denial()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(denied.body().text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(denied.body().text()).doesNotContain(ContentFixtures.SECRET_BODY);
        assertThat(denied.body().exposedAuthorId()).as("被认证闸拒绝时不泄漏作者").isNull();
        // 列表出口与详情同判：整条被丢弃而不是脱敏出现
        CursorPage<ContentListItem> feed = world.service.profileFeed(unverified, ContentFixtures.SCHOOL_A, AUTHOR,
                null, 20);
        assertThat(feed.items()).isEmpty();
    }

    @Test
    @DisplayName("校级策略 OFF：已认证作者的 PUBLIC 帖未认证读者照常可读，VERIFIED_ONLY 帖仍被帖级闸拦下")
    void policyOffKeepsPublicReadableAndVerifiedOnlyGated() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        // fixtures 的发布幂等键按作者派生：一世界一作者一次发布，第二条帖换一位已认证作者
        PublicId gatedAuthor = id("a9");
        PublicId publicPost = world.publishPublished(AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, ContentVisibilitySnapshot.Visibility.PUBLIC, ContentFixtures.SECRET_BODY);
        PublicId gatedPost = world.publishPublished(gatedAuthor, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.VERIFIED_ONLY,
                ContentFixtures.SECRET_BODY);

        ViewerAccess unverified = ContentFixtures.viewer(UNVERIFIED_READER, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null);

        // PUBLIC：学校策略关着就没有认证闸，帖级快照没有选择 VERIFIED_ONLY
        ContentDetailView publicView = world.outlets.detail(unverified, publicPost);
        assertThat(publicView.body().allowed()).isTrue();
        assertThat(publicView.body().text()).contains(ContentFixtures.SECRET_BODY);

        // VERIFIED_ONLY：帖级闸独立于校级策略，OFF 也拦
        ContentDetailView gatedView = world.outlets.detail(unverified, gatedPost);
        assertThat(gatedView.body().allowed()).isFalse();
        assertThat(gatedView.body().denial()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(gatedView.body().text()).doesNotContain(ContentFixtures.SECRET_BODY);
    }

    private static PublicId id(String tail) {
        return PublicId.parse("01991306-7c39-7000-8000-0000000000" + tail);
    }
}
