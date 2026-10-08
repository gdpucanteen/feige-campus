package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 串文 v1（V60）：同作者对自己已发布 POST 的线性追帖。
 * 归属闸（跨作者 403/非 POST 根 400）+ 根归一（对串中帖追加挂到根）+ 链读叙事正序。
 */
@DisplayName("串文 v1：归属闸 + 根归一 + 链读")
class ContentThreadTest {

    private static final PublicId AUTHOR = PublicId.parse("01991306-7c39-7000-8000-0000000000a1");
    private static final PublicId STRANGER = PublicId.parse("01991306-7c39-7000-8000-0000000000c3");
    private static final PublicId READER = PublicId.parse("01991306-7c39-7000-8000-0000000000c4");

    private PublicId publish(ContentFixtures.World world, PublicId author, String idem,
                             ContentType type, PublicId threadRootId, String body) {
        return publish(world, author, idem, type, threadRootId, body, List.of());
    }

    private PublicId publish(ContentFixtures.World world, PublicId author, String idem,
                             ContentType type, PublicId threadRootId, String body, List<String> pollOptions) {
        world.authors.registerIfAbsent(author, "串主", ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(author, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, idem);
        PublicId contentId = world.service.publish(writer.context(), new ContentCommands.Publish(
                type, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), body, List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false, null, null, pollOptions, threadRootId)).contentId();
        if (type == ContentType.POST) {
            world.approve(contentId);
        }
        return contentId;
    }

    private ContentFixtures.CommandFixture writer(PublicId author, String idem) {
        return new ContentFixtures.CommandFixture(author, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, idem);
    }

    @Test
    @DisplayName("追帖两跳（第二跳对串中帖追加）→ 根归一；链读按叙事正序返回追加帖")
    void threadChainReadsInNarrativeOrder() {
        ContentFixtures.World world = new ContentFixtures.World();
        // 串文叙事序按 created_at 排（D-FA-094）：同一毫秒内连发三帖时 UUIDv7 的 rand 位
        // 不保创建序，用例推进时钟让 created_at 严格递增，叙事序才可断言。
        PublicId root = publish(world, AUTHOR, "thread-root", ContentType.POST, null, "串根：开个长帖");
        world.time.advance(Duration.ofMillis(2));
        PublicId mid = publish(world, AUTHOR, "thread-mid", ContentType.POST, root, "第二段：对根追加");
        world.time.advance(Duration.ofMillis(2));
        // 对"串中帖"追加 → 归一到根
        PublicId tail = publish(world, AUTHOR, "thread-tail", ContentType.POST, mid, "第三段：对串中帖追加");

        ViewerAccess reader = ContentFixtures.viewer(READER, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        CursorPage<ContentListItem> page = world.service.contentThread(reader, ContentFixtures.SCHOOL_A,
                mid, null, 20);

        assertThat(page.items()).extracting(ContentListItem::contentId)
                .containsExactly(mid, tail)
                .doesNotContain(root);
        // 三条内容都标注同一串根
        assertThat(world.outlets.detail(reader, root).threadRootId()).isNull();
        assertThat(world.outlets.detail(reader, mid).threadRootId()).isEqualTo(root);
        assertThat(world.outlets.detail(reader, tail).threadRootId()).isEqualTo(root);
    }

    @Test
    @DisplayName("跨作者追加 → ACCESS_DENIED；非 POST 根 → 400")
    void ownershipAndKindGates() {
        ContentFixtures.World world = new ContentFixtures.World();
        PublicId root = publish(world, AUTHOR, "thread-gate-root", ContentType.POST, null, "别人的串根");

        assertThatThrownBy(() -> publish(world, STRANGER, "thread-gate-x", ContentType.POST, root, "蹭串"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("只能续写自己的串");

        // 投票帖不能当串根（非 POST）
        PublicId poll = publish(world, AUTHOR, "thread-gate-poll", ContentType.POLL, null, "投票说明",
                List.of("甲", "乙"));
        assertThatThrownBy(() -> publish(world, AUTHOR, "thread-gate-p2", ContentType.POST, poll, "接投票"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("已发布的普通帖子");

        // POLL 类型自身带串根 → 400
        assertThatThrownBy(() -> publish(world, AUTHOR, "thread-gate-p3", ContentType.POLL, root, "投票入串"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("只有普通帖子可以加入串文");
    }
}
