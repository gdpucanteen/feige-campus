package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 公告编辑：只有草稿/已撤回可改，已发布内容必须先撤回（读者看到的公告不能被悄悄改写）。 */
class AnnouncementTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");

    private static Announcement draft() {
        return Announcement.draft(com.feige.v2.kernel.id.PublicId.random(), 101L, "原标题", "原正文",
                com.feige.v2.kernel.id.PublicId.random(), T0);
    }

    @Test
    @DisplayName("草稿与已撤回可编辑：标题/正文更新、版本+1，发布事实保留")
    void editsDraftAndWithdrawn() {
        Announcement edited = draft().edited("新标题", "新正文");
        assertThat(edited.state()).isEqualTo(Announcement.DRAFT);
        assertThat(edited.title()).isEqualTo("新标题");
        assertThat(edited.body()).isEqualTo("新正文");
        assertThat(edited.version()).isEqualTo(2L);

        Announcement withdrawn = draft().published(T0, null, 3L).withdrawn();
        Announcement reEdited = withdrawn.edited("撤回后改", "正文");
        assertThat(reEdited.state()).isEqualTo(Announcement.WITHDRAWN);
        assertThat(reEdited.publishAt()).isEqualTo(T0);
        assertThat(reEdited.policyVersion()).isEqualTo(3L);
    }

    @Test
    @DisplayName("已发布/已过期不可编辑：必须走撤回，错误是 409 语义而不是 500")
    void rejectsPublishedEdit() {
        Announcement published = draft().published(T0, null, 1L);
        assertThatThrownBy(() -> published.edited("偷改", "正文"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);

        Announcement expired = draft().published(T0, null, 1L).expired();
        assertThatThrownBy(() -> expired.edited("偷改", "正文"))
                .isInstanceOf(V2Exception.class);
    }
}
