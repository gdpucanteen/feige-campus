package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 发帖人工审核 SLA 可配（forum_setting {@code content.reviewSlaHours}，2026-11-08）：
 * review_due_at 在创建/送审时按当时生效的 SLA 固化——调键只影响之后送审的内容，
 * 不回改在途件（与审批双人复核门槛同语义）。缺省档仍为 {@link Content#REVIEW_SLA}（4 小时）。
 */
@DisplayName("content.reviewSlaHours：SLA 可配且创建时定格")
class ContentReviewSlaTest {

    private static final PublicId AUTHOR = PublicId.random();
    private static final PublicId BOARD = PublicId.random();

    private static TimeProvider fixed(Instant now) {
        return () -> now;
    }

    private static Content post(PublicId id, Instant now, Duration reviewSla) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(id, ContentFixtures.SCHOOL_A,
                AUTHOR, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                false, null, ContentVisibilitySnapshot.Visibility.PUBLIC, 1L);
        Content.NewContent spec = new Content.NewContent(id, ContentFixtures.SCHOOL_A, AUTHOR,
                ContentType.POST, BOARD, "SLA 测试帖", Set.of(), List.of(), "正文", null, null, null,
                null, List.of(), null);
        if (reviewSla == null) {
            return Content.create(spec, visibility, fixed(now));
        }
        return Content.create(spec, visibility, fixed(now), reviewSla);
    }

    @Test
    @DisplayName("创建带自定义 SLA：review_due_at 按该时长固化（而非常量 4h）")
    void createHonorsConfiguredSla() {
        Instant t0 = Instant.parse("2026-11-08T02:00:00Z");
        Content content = post(PublicId.random(), t0, Duration.ofHours(1));
        assertThat(content.reviewDueAt()).isEqualTo(t0.plus(Duration.ofHours(1)));
    }

    @Test
    @DisplayName("缺省档（三参重载）保持出厂 4 小时，既有送审口径不变")
    void defaultOverloadKeepsFactorySla() {
        Instant t0 = Instant.parse("2026-11-08T02:00:00Z");
        Content content = post(PublicId.random(), t0, null);
        assertThat(content.reviewDueAt()).isEqualTo(t0.plus(Content.REVIEW_SLA));
    }
}
