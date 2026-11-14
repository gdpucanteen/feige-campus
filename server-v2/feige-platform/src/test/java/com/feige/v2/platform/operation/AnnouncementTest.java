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

    @Test
    @DisplayName("受众真设置：空白归一 ALL，非法值 400；VERIFIED_ONLY 只有已认证读者可见")
    void audienceIsRealAndFiltersReaders() {
        assertThat(draft().audience()).isEqualTo(Announcement.AUDIENCE_ALL);

        var id = com.feige.v2.kernel.id.PublicId.random();
        Announcement verifiedOnly = Announcement.draft(id, 101L, "仅认证可见", "正文",
                Announcement.AUDIENCE_VERIFIED_ONLY, com.feige.v2.kernel.id.PublicId.random(), T0);
        assertThat(verifiedOnly.visibleTo(false)).isFalse();
        assertThat(verifiedOnly.visibleTo(true)).isTrue();
        assertThat(verifiedOnly.published(T0, null, 1L).visibleTo(false)).isFalse();
        assertThat(draft().published(T0, null, 1L).visibleTo(false)).isTrue();
    }

    @Test
    @DisplayName("受众是封闭枚举：BOARD_ONLY 没有成员事实源，直接拒")
    void rejectsUnknownAudience() {
        assertThatThrownBy(() -> Announcement.draft(com.feige.v2.kernel.id.PublicId.random(), 101L,
                "标题", "正文", "BOARD_ONLY", com.feige.v2.kernel.id.PublicId.random(), T0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ALL 或 VERIFIED_ONLY");
    }
}
