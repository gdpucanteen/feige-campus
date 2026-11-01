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

@DisplayName("内容管理动作 → 作者通知（content.moderated）")
class ContentModerationNotificationHandlerTest {

    private static final long TENANT = 9L;

    private NotificationApplicationServiceWiring wiring;
    private ContentRepository contents;
    private ContentModerationNotificationHandler handler;

    @BeforeEach
    void setUp() {
        wiring = EventConsumerTestSupport.notificationService();
        contents = mock(ContentRepository.class);
        handler = new ContentModerationNotificationHandler(contents, wiring.service());
    }

    private static ContentRecord content(PublicId contentId, PublicId authorId, long tenantId, String title) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, tenantId, authorId,
                VerificationStatus.VERIFIED, tenantId, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, 1L);
        return new ContentRecord(contentId, tenantId, authorId, ContentType.POST, null, title,
                Set.of(), List.of(), "", null, null, null, visibility, ContentStatus.PUBLISHED, null,
                3L, false, false, EventConsumerTestSupport.NOW, EventConsumerTestSupport.NOW,
                EventConsumerTestSupport.NOW, null, null, null, 1L, null, null, List.of(), null, null, null, null, null, null);
    }

    private static DomainEventEnvelope<?> moderatedEvent(PublicId contentId, String moderation, String reason,
                                                         long revision) {
        return EventConsumerTestSupport.envelope(EventKind.CONTENT_MODERATED, PublicId.random().value(),
                TENANT, contentId, Map.of(
                        "contentId", contentId.value(),
                        "moderation", moderation,
                        "reason", reason,
                        "revision", revision,
                        "moderatorId", PublicId.random().value(),
                        "occurredAt", EventConsumerTestSupport.NOW.toString()));
    }

    @Test
    @DisplayName("隐藏（管理删帖）：作者收到带理由的处理通知并路由作者中心")
    void hideNotifiesAuthorWithReason() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                content(contentId, authorId, TENANT, "期末复习资料")));

        String result = handler.onContentModerated(moderatedEvent(contentId, "HIDE", "含违规内容", 4L));

        assertThat(result).isEqualTo("content-moderated:SENT");
        assertThat(wiring.facts.rows).hasSize(1);
        NotificationFact fact = wiring.facts.rows.values().iterator().next();
        assertThat(fact.recipientId()).isEqualTo(authorId);
        assertThat(fact.tenantId()).isEqualTo(TENANT);
        assertThat(fact.kind()).isEqualTo("CONTENT_MODERATION");
        assertThat(fact.title()).isEqualTo("内容被管理员处理");
        assertThat(fact.body()).contains("期末复习资料").contains("含违规内容");
        assertThat(fact.route()).isEqualTo("/v2/pages/my-posts/index");
    }

    @Test
    @DisplayName("置顶/加精：恭喜口径通知；折叠带理由；恢复=已恢复展示")
    void pinFeatureCollapseUnhideCopies() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                content(contentId, authorId, TENANT, "羽毛球约稿")));

        handler.onContentModerated(moderatedEvent(contentId, "PIN", "优质内容", 4L));
        handler.onContentModerated(moderatedEvent(contentId, "FEATURED", "", 5L));
        handler.onContentModerated(moderatedEvent(contentId, "COLLAPSE", "疑似重复", 6L));
        handler.onContentModerated(moderatedEvent(contentId, "UNHIDE", "", 7L));

        assertThat(wiring.facts.rows).hasSize(4);
        var titles = wiring.facts.rows.values().stream().map(NotificationFact::title).toList();
        assertThat(titles).containsExactly("内容被置顶", "内容被加精", "内容被折叠", "内容已恢复展示");
        // 幂等令牌 = 修订号+动作：同修订同动作重放只落一条（服务层幂等键拦截，这里验证令牌构造）
        var tokens = wiring.facts.rows.values().stream().map(NotificationFact::dedupeKey).toList();
        assertThat(tokens).anySatisfy(t -> assertThat(t).endsWith("4:PIN"));
        assertThat(tokens).anySatisfy(t -> assertThat(t).endsWith("5:FEATURED"));
        assertThat(tokens).anySatisfy(t -> assertThat(t).endsWith("6:COLLAPSE"));
        assertThat(tokens).anySatisfy(t -> assertThat(t).endsWith("7:UNHIDE"));
    }

    @Test
    @DisplayName("租户错位/内容缺失：宁可结单也不投递")
    void tenantMismatchAndMissing() {
        PublicId contentId = PublicId.random();
        when(contents.findRecordById(contentId)).thenReturn(Optional.of(
                content(contentId, PublicId.random(), TENANT + 1, "他校内容")));
        assertThat(handler.onContentModerated(moderatedEvent(contentId, "HIDE", "x", 1L)))
                .isEqualTo("content-moderated:tenant-mismatch");

        PublicId missing = PublicId.random();
        when(contents.findRecordById(missing)).thenReturn(Optional.empty());
        assertThat(handler.onContentModerated(moderatedEvent(missing, "HIDE", "x", 1L)))
                .isEqualTo("content-moderated:missing");
    }
}
