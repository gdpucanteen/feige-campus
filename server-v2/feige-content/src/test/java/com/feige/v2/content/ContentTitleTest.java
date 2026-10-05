package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 内容标题的领域规则。
 *
 * <p>这条链路此前是断的：{@code content.title} 列自 V1 基线就在，契约三个位置（Content /
 * ContentCreateRequest / ContentUpdateRequest）都声明了 {@code title}，而聚合不持有该字段、
 * 仓储写 NULL、REST 层遇到带标题的请求直接 503。以下用例把修好之后的四条口径钉住：
 * 标题照常入库回读、被策略拒绝时与正文同等消失、PATCH 只改标题不得抹掉正文、超长在领域层就拒。
 */
@DisplayName("内容标题：入库、脱敏与部分编辑")
class ContentTitleTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId BOARD = PublicId.parse(ContentFixtures.BOARD_ID);
    private static final String TITLE = "今晚操场有流星雨";
    private static final AtomicInteger PUBLISH_KEYS = new AtomicInteger();
    private static final ViewerAccess SELF = ContentFixtures.viewer(
            AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED,
            ContentFixtures.SCHOOL_A);
    private static final ViewerAccess STRANGER = ContentFixtures.viewer(
            PublicId.parse("01991306-7c39-7000-8000-0000000000c9"), ActorRole.STUDENT,
            ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);

    private static ContentFixtures.CommandFixture writer(String key) {
        return new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, key);
    }

    private static ContentFixtures.World openWorld() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "作者", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        return world;
    }

    private static PublicId publish(ContentFixtures.World world, String title, String body,
                                    ContentVisibilitySnapshot.Visibility visibility, ContentType type) {
        return world.service.publish(writer("titlekey" + PUBLISH_KEYS.incrementAndGet()).context(),
                new ContentCommands.Publish(type, BOARD, title, List.of(), body, List.of(), visibility, false, null, null))
                .contentId();
    }

    @Test
    @DisplayName("发布带标题：详情与列表出口都回读得到，记录里也是同一个值")
    void titleRoundTripsThroughEveryOutlet() {
        ContentFixtures.World world = openWorld();
        PublicId contentId = publish(world, TITLE, ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentType.POST);
        world.approve(contentId);

        Content stored = world.contents.findById(contentId).orElseThrow();
        assertThat(stored.toRecord().title()).isEqualTo(TITLE);

        ContentDetailView detail = world.outlets.detail(STRANGER, contentId);
        assertThat(detail.body().allowed()).isTrue();
        assertThat(detail.title()).isEqualTo(TITLE);

        List<ContentListItem> items = world.service.feed(STRANGER, ContentFixtures.SCHOOL_A, null, 20).items();
        assertThat(items).hasSize(1);
        assertThat(items.get(0).title()).isEqualTo(TITLE);
    }

    @Test
    @DisplayName("无权的读者拿不到标题：标题与正文同等脱敏，不留真实前缀")
    void deniedViewerGetsNoTitle() {
        ContentFixtures.World world = openWorld();
        PublicId contentId = publish(world, TITLE, ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PRIVATE, ContentType.POST);
        world.approve(contentId);

        ContentDetailView detail = world.outlets.detail(STRANGER, contentId);

        assertThat(detail.body().allowed()).isFalse();
        assertThat(detail.title()).isNull();
        // 作者自己仍然看得到，证明上面那条是策略结果而不是映射丢失。
        assertThat(world.outlets.detail(SELF, contentId).title()).isEqualTo(TITLE);
    }

    @Test
    @DisplayName("PATCH 只改标题：正文原样保留，null 是不改写而不是清空")
    void titleOnlyEditKeepsBody() {
        ContentFixtures.World world = openWorld();
        PublicId contentId = publish(world, TITLE, ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentType.POST);
        world.approve(contentId);
        long revisionBefore = world.contents.findById(contentId).orElseThrow().revision();

        world.service.edit(writer("rename-key").context(), contentId,
                new ContentCommands.Edit(null, null, null, "改名后的标题"));

        Content edited = world.contents.findById(contentId).orElseThrow();
        assertThat(edited.toRecord().title()).isEqualTo("改名后的标题");
        // 正文走存储层断言而不是出口：需审核的类型编辑后会回到 UNDER_REVIEW，
        // 此时别的读者拿到的是策略占位——那是另一条既有规则，不是这次要验的东西。
        assertThat(edited.persistedBodyForStorage()).isEqualTo(ContentFixtures.SECRET_BODY);
        assertThat(edited.revision()).isEqualTo(revisionBefore + 1);
    }

    @Test
    @DisplayName("清空标题要显式给空串：不传是保留原标题，传空串才落 NULL")
    void blankTitleClearsAndAbsentTitleKeeps() {
        ContentFixtures.World world = openWorld();
        PublicId contentId = publish(world, TITLE, ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentType.POST);
        world.approve(contentId);

        world.service.edit(writer("keep-title").context(), contentId,
                new ContentCommands.Edit("新正文", null, null, null));
        assertThat(world.contents.findById(contentId).orElseThrow().toRecord().title()).isEqualTo(TITLE);

        world.service.edit(writer("clear-title").context(), contentId,
                new ContentCommands.Edit(null, null, null, "   "));
        assertThat(world.contents.findById(contentId).orElseThrow().toRecord().title()).isNull();
    }

    @Test
    @DisplayName("标题长度按契约 120 码点把住：121 个字符在领域层就拒，不落库也不截断")
    void overlongTitleRejected() {
        ContentFixtures.World world = openWorld();
        String tooLong = "题".repeat(ContentRecord.MAX_TITLE_CODE_POINTS + 1);

        assertThatThrownBy(() -> publish(world, tooLong, ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentType.POST))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 边界值本身必须可用，否则这条校验就成了少写一个字符的隐性上限。
        assertThat(publish(world, "题".repeat(ContentRecord.MAX_TITLE_CODE_POINTS), ContentFixtures.SECRET_BODY,
                ContentVisibilitySnapshot.Visibility.PUBLIC, ContentType.POST)).isNotNull();
    }

    @Test
    @DisplayName("草稿可以只有标题没有正文：Publish 的草稿口径要求 title 真的能独立存在")
    void draftMayCarryTitleOnly() {
        ContentFixtures.World world = openWorld();
        PublicId draftId = publish(world, TITLE, "", ContentVisibilitySnapshot.Visibility.PUBLIC,
                ContentType.DRAFT);

        assertThat(world.contents.findById(draftId).orElseThrow().toRecord())
                .extracting(ContentRecord::title, ContentRecord::body)
                .containsExactly(TITLE, "");
    }
}
