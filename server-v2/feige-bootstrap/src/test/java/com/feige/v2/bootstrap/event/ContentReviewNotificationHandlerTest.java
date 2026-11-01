package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.bootstrap.event.EventConsumerTestSupport.NotificationApplicationServiceWiring;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationFact;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("内容审核结论 → 作者通知（content.reviewed）")
class ContentReviewNotificationHandlerTest {

    private static final long TENANT = 9L;

    private NotificationApplicationServiceWiring wiring;
    private ContentRepository contents;
    private ContentReviewNotificationHandler handler;

    @BeforeEach
    void setUp() {
        wiring = EventConsumerTestSupport.notificationService();
        contents = mock(ContentRepository.class);
        handler = new ContentReviewNotificationHandler(contents, wiring.service());
    }

    private static ContentRecord content(PublicId contentId, PublicId authorId, long tenantId, String title) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, tenantId, authorId,
                VerificationStatus.VERIFIED, tenantId, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, 1L);
        return new ContentRecord(contentId, tenantId, authorId, ContentType.POST, null, title,
                Set.of(), List.of(), "", null, null, null, visibility, ContentStatus.DRAFT, null,
                3L, false, false, EventConsumerTestSupport.NOW, EventConsumerTestSupport.NOW,
                null, null, null, null, 1L, null, null, List.of(), null, null, null, null, null, null);
    }

    private static ContentRecord deletedContent(PublicId contentId, PublicId authorId, long tenantId) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, tenantId, authorId,
                VerificationStatus.VERIFIED, tenantId, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, 1L);
        return new ContentRecord(contentId, tenantId, authorId, ContentType.POST, null, "已删除内容",
                Set.of(), List.of(), "", null, null, null, visibility, ContentStatus.DELETED, null,
                4L, false, false, EventConsumerTestSupport.NOW, EventConsumerTestSupport.NOW,
                null, null, EventConsumerTestSupport.NOW, null, 1L, null, null, List.of(), null,
                null, null, null, null, null);
    }

    private static DomainEventEnvelope<?> reviewEvent(PublicId contentId, boolean approved, String reason,
                                                      PublicId reviewerId, long revision) {
        return EventConsumerTestSupport.envelope(EventKind.CONTENT_REVIEWED, PublicId.random().value(),
                TENANT, contentId, Map.of(
                        "contentId", contentId.value(),
                        "reviewerId", reviewerId.value(),
                        "approved", approved,
                        "reason", reason,
                        "revision", revision,
                        "decidedAt", EventConsumerTestSupport.NOW.toString()));
    }

    @Test
    @DisplayName("驳回：作者收到含原因的通知，事实落库并带作者中心路由")
    void rejectedReviewNotifiesAuthorWithReason() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        PublicId reviewerId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                content(contentId, authorId, TENANT, "期末复习资料")));

        String result = handler.onContentReviewed(reviewEvent(contentId, false, "含外部联系方式", reviewerId, 4L));

        assertThat(result).isEqualTo("content-reviewed:SENT");
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(authorId);
        assertThat(fact.tenantId()).isEqualTo(TENANT);
        assertThat(fact.kind()).isEqualTo("CONTENT_REVIEW");
        assertThat(fact.title()).isEqualTo("内容审核未通过");
        assertThat(fact.body()).contains("期末复习资料").contains("含外部联系方式").contains("重新提交");
        assertThat(fact.route()).isEqualTo("/v2/pages/my-posts/index");
        assertThat(fact.dedupeKey()).contains(":4:false");
    }

    @Test
    @DisplayName("通过：通知标题/正文为通过口径；重复投递同一事件只落一条事实")
    void approvedReviewIsIdempotent() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                content(contentId, authorId, TENANT, "社团招新")));
        DomainEventEnvelope<?> event = reviewEvent(contentId, true, "符合规范", PublicId.random(), 2L);

        assertThat(handler.onContentReviewed(event)).isEqualTo("content-reviewed:SENT");
        assertThat(handler.onContentReviewed(event)).isEqualTo("content-reviewed:DUPLICATE");

        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.title()).isEqualTo("内容审核通过");
        assertThat(fact.body()).contains("社团招新").contains("已通过审核");
    }

    @Test
    @DisplayName("内容不存在或租户错位：不投递，显式结单（不静默发错人）")
    void missingOrCrossTenantContentIsSkipped() {
        PublicId missing = PublicId.random();
        when(contents.findRecordById(missing)).thenReturn(Optional.empty());
        assertThat(handler.onContentReviewed(reviewEvent(missing, true, "ok", PublicId.random(), 1L)))
                .isEqualTo("content-reviewed:missing");

        PublicId otherTenant = PublicId.random();
        when(contents.findRecordById(otherTenant)).thenReturn(Optional.of(
                content(otherTenant, PublicId.random(), TENANT + 1, "别校内容")));
        assertThat(handler.onContentReviewed(reviewEvent(otherTenant, true, "ok", PublicId.random(), 1L)))
                .isEqualTo("content-reviewed:tenant-mismatch");

        assertThat(wiring.facts.rows).isEmpty();
    }

    @Test
    @DisplayName("已删除内容：事件排队期间被作者删除，不再发审核结论")
    void deletedContentIsSkipped() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                deletedContent(contentId, authorId, TENANT)));

        assertThat(handler.onContentReviewed(reviewEvent(contentId, true, "ok", PublicId.random(), 5L)))
                .isEqualTo("content-reviewed:deleted");
        assertThat(wiring.facts.rows).isEmpty();
    }
}
