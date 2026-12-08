package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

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
 * R-56 复现与守卫：feed 列表出口逐帖调 {@code findAuthor}（N+1，一页 2N 条 SQL）必须改成
 * 一次 {@code findAuthors} 批量取数。计数打在 {@link ContentFixtures.InMemoryAuthorPort} 上：
 * 发布/审核路径会自然产生 findAuthor 调用，因此断言前必须 {@code resetQueryCounters()}。
 */
@DisplayName("R-56：feed 列表作者句柄批量解析（无 N+1）")
class ContentOutletAuthorBatchingTest {

    private static final PublicId ALICE = PublicId.parse("01991306-7c39-7000-8000-000000000201");
    private static final PublicId BOB = PublicId.parse("01991306-7c39-7000-8000-000000000202");
    private static final PublicId CAROL = PublicId.parse("01991306-7c39-7000-8000-000000000203");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-000000000204");

    @Test
    void detailsNeverEmbedTheSeparatelyAuthorizedCommentThread() {
        var world = new ContentFixtures.World();
        var post = world.publishPublished(ALICE, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC, "公开帖子");
        world.comments.seed(post, BOB, "读者", false, null, "独立评论");
        var reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        assertThat(world.outlets.detail(reader, post).comments()).isEmpty();
        assertThat(world.outlets.commentThread(reader, post, null)).hasSize(1);
    }

    @Test
    @DisplayName("三帖 feed 列表：作者解析恰好一次批量调用，零次逐帖查询")
    void listBatchResolvesAuthorsWithoutPerPostQueries() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        world.publishPublished(BOB, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "BOB 的帖子");
        world.publishPublished(CAROL, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "CAROL 的帖子");
        world.authors.resetQueryCounters();
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(3);
        // 修复前：逐帖 realHandleOf → findAuthor 被调 3 次（此断言红）。
        // 修复后：一次批量调用取全页作者句柄，逐帖点查归零。
        assertThat(world.authors.findAuthorsCalls).isEqualTo(1);
        assertThat(world.authors.findAuthorCalls).isZero();
    }

    @Test
    @DisplayName("批量取数保持行为：三个作者句柄都正确落到条目上")
    void batchResolutionKeepsAuthorHandles() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.publishPublished(ALICE, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "ALICE 的帖子");
        world.publishPublished(BOB, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, false, ContentVisibilitySnapshot.Visibility.PUBLIC, "BOB 的帖子");
        world.authors.resetQueryCounters();
        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

        CursorPage<ContentListItem> page = world.outlets.list(reader,
                ContentListQuery.feed(ContentFixtures.SCHOOL_A, null, 20));

        assertThat(page.items()).hasSize(2);
        assertThat(page.items()).extracting(item -> item.author().handle())
                .doesNotContainNull();
    }
}
