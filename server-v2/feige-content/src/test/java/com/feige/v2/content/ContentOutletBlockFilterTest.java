package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V55 拉黑列表出口后置过滤：用户偏好过滤发生在 AccessPolicy 判定<b>之后</b>的出口层，
 * 安全语义（匿名/审核/可见性）不因拉黑改变——直链详情仍走正常 canRead。
 */
@DisplayName("拉黑作者的帖子被列表出口滤除")
class ContentOutletBlockFilterTest {

    private static final PublicId ALICE = PublicId.parse("01991306-7c39-7000-8000-000000000101");
    private static final PublicId BOB = PublicId.parse("01991306-7c39-7000-8000-000000000102");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-000000000103");

    @Test
    @DisplayName("reader 拉黑 ALICE：列表只剩 BOB 的帖子")
    void blockedAuthorFilteredFromList() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId alicePost = world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        PublicId bobPost = world.publishPublished(BOB, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "BOB 的帖子");
        AtomicInteger calls = new AtomicInteger();
        world.outlets.setBlockVisibilityPort((tenantId, viewerId, authorIds) -> {
            calls.incrementAndGet();
            assertThat(viewerId).isEqualTo(READER);
            assertThat(authorIds).containsExactlyInAnyOrder(ALICE, BOB);
            return Set.of(ALICE);
        });
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).extracting(ContentListItem::contentId).containsExactly(bobPost);
        assertThat(page.items()).extracting(ContentListItem::contentId).doesNotContain(alicePost);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("匿名读者不做拉黑过滤（无身份可拉黑）")
    void anonymousViewerSkipsBlockQuery() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        world.outlets.setBlockVisibilityPort((tenantId, viewerId, authorIds) -> {
            throw new AssertionError("匿名访问不应触发拉黑查询");
        });

        CursorPage<ContentListItem> page = world.outlets.list(
                ViewerAccess.anonymous(ContentFixtures.SCHOOL_A, 0L),
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(1);
    }

    @Test
    @DisplayName("端口故障降级放行：偏好查询异常不打挂 feed")
    void portFailureDegradesToPassThrough() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        world.outlets.setBlockVisibilityPort((tenantId, viewerId, authorIds) -> {
            throw new IllegalStateException("user_block 查询超时");
        });
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(1);
    }

    @Test
    @DisplayName("未装配端口（null）：列表照常返回")
    void missingPortKeepsListIntact() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(1);
    }
}
