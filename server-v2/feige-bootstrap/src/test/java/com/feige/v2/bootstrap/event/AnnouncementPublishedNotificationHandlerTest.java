package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import com.feige.v2.platform.port.AnnouncementRepository;

/** announcement.published 租户扇出：范围内、幂等键/SYSTEM_ANNOUNCEMENT、audience、失效与租户守卫。 */
class AnnouncementPublishedNotificationHandlerTest {

    private static final long TENANT = 7L;
    private static final Instant NOW = Instant.parse("2026-12-19T08:00:00Z");
    private static final TimeProvider CLOCK = () -> NOW;

    private final AnnouncementRepository announcements = mock(AnnouncementRepository.class);
    private final StudentVerificationApplicationService verifications =
            mock(StudentVerificationApplicationService.class);
    private final NotificationApplicationService notifications = mock(NotificationApplicationService.class);
    private final List<NotificationApplicationService.NotificationCommand> commands = new ArrayList<>();
    private final PublicId announcementId = PublicId.random();
    private final PublicId creator = PublicId.random();
    private final List<AdminPushTargetGateway.Recipient> recipients = List.of(
            new AdminPushTargetGateway.Recipient(PublicId.random(), TENANT),
            new AdminPushTargetGateway.Recipient(PublicId.random(), TENANT),
            new AdminPushTargetGateway.Recipient(PublicId.random(), TENANT));

    private AnnouncementPublishedNotificationHandler handler() {
        AdminPushTargetGateway gateway = new AdminPushTargetGateway() {
            @Override
            public List<Recipient> listBatch(Filter filter, PublicId cursor, int limit) {
                assertThat(filter.restrictTenantId()).isEqualTo(TENANT);
                assertThat(filter.targetType()).isEqualTo("ALL");
                return recipients;
            }

            @Override
            public long estimate(Filter filter) {
                return recipients.size();
            }
        };
        doAnswer(invocation -> {
            NotificationApplicationService.NotificationCommand command = invocation.getArgument(0);
            commands.add(command);
            PublicId recipient = (PublicId) field(command, "recipientId");
            return NotificationApplicationService.NotificationOutcome.inAppOnly(
                    PublicId.random(), recipient, false);
        }).when(notifications).notifyRecipient(any());
        return new AnnouncementPublishedNotificationHandler(
                announcements, gateway, verifications, notifications, CLOCK);
    }

    private Announcement announcement(String audience) {
        Announcement draft = Announcement.draft(announcementId, TENANT, "停水通知",
                "今晚 22:00 停水", audience, creator, NOW).published(NOW, null, 3L);
        when(announcements.findById(announcementId)).thenReturn(Optional.of(draft));
        return draft;
    }

    private static com.feige.v2.contracts.event.DomainEventEnvelope<?> event(PublicId id, long tenant) {
        return EventConsumerTestSupport.envelope(EventKind.ANNOUNCEMENT_PUBLISHED, PublicId.random().value(),
                tenant, id, Map.of("announcementId", id.value(), "title", "停水通知", "policyVersion", 3L));
    }

    @Test
    @DisplayName("audience=ALL：向本校全部有效收件人落 SYSTEM_ANNOUNCEMENT 站内通知，带稳定公告目标键")
    void allAudienceFansOutToEveryActiveRecipient() {
        announcement(Announcement.AUDIENCE_ALL);

        String summary = handler().onAnnouncementPublished(event(announcementId, TENANT));

        assertThat(summary).isEqualTo("announcement-published:delivered=3,skipped=0");
        assertThat(commands).hasSize(3);
        assertThat(commands).extracting(c -> field(c, "recipientId"))
                .containsExactlyElementsOf(recipients.stream().map(AdminPushTargetGateway.Recipient::accountId).toList());
        NotificationApplicationService.NotificationCommand first = commands.get(0);
        assertThat(field(first, "kind")).isEqualTo("SYSTEM_ANNOUNCEMENT");
        assertThat(field(first, "action")).isEqualTo("ANNOUNCEMENT");
        assertThat(field(first, "targetType")).isEqualTo("ANNOUNCEMENT");
        assertThat(field(first, "targetId")).isEqualTo(announcementId);
        assertThat(field(first, "sourceEventId")).isEqualTo("announcement-published:" + announcementId.value());
        assertThat(field(first, "title")).isEqualTo("停水通知");
        assertThat(field(first, "body")).isEqualTo("今晚 22:00 停水");
        assertThat(field(first, "route")).isEqualTo("/v2/pages/campus/index");
        @SuppressWarnings("unchecked")
        Set<NotificationDelivery.Channel> requested = (Set<NotificationDelivery.Channel>) field(first, "requestedChannels");
        assertThat(requested).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                NotificationDelivery.Channel.WECHAT_OFFICIAL);
    }

    @Test
    @DisplayName("audience=VERIFIED_ONLY：只给当前本校有效认证收件人，未认证者计入 skipped")
    void verifiedOnlyAudienceFiltersByCurrentSchoolVerification() {
        announcement(Announcement.AUDIENCE_VERIFIED_ONLY);
        when(verifications.verifiedAtSchool(recipients.get(0).accountId(), TENANT)).thenReturn(true);

        String summary = handler().onAnnouncementPublished(event(announcementId, TENANT));

        assertThat(summary).isEqualTo("announcement-published:delivered=1,skipped=2");
        assertThat(commands).hasSize(1);
        assertThat(field(commands.get(0), "recipientId")).isEqualTo(recipients.get(0).accountId());
    }

    @Test
    @DisplayName("撤回/过期公告不再扩散；租户不一致是确定性死信且不投递")
    void withdrawnAndCrossTenantAreGuarded() {
        Announcement withdrawn = announcement(Announcement.AUDIENCE_ALL).withdrawn();
        when(announcements.findById(announcementId)).thenReturn(Optional.of(withdrawn));
        assertThat(handler().onAnnouncementPublished(event(announcementId, TENANT)))
                .isEqualTo("announcement-published:skipped-not-published:WITHDRAWN");
        verify(notifications, never()).notifyRecipient(any());

        announcement(Announcement.AUDIENCE_ALL);
        assertThatThrownBy(() -> handler().onAnnouncementPublished(event(announcementId, TENANT + 1)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("租户与公告归属不一致");
        verify(notifications, never()).notifyRecipient(any());
    }

    @Test
    @DisplayName("单收件人异常不拖垮整批；其余已投递，结束后抛可重试异常")
    void oneRecipientFailureIsIsolatedAndRetryable() {
        announcement(Announcement.AUDIENCE_ALL);
        when(notifications.notifyRecipient(any())).thenAnswer(invocation -> {
            NotificationApplicationService.NotificationCommand command = invocation.getArgument(0);
            commands.add(command);
            PublicId recipient = (PublicId) field(command, "recipientId");
            if (recipient.equals(recipients.get(1).accountId())) {
                throw new IllegalStateException("模拟通知落库失败");
            }
            return NotificationApplicationService.NotificationOutcome.inAppOnly(
                    PublicId.random(), recipient, false);
        });
        AdminPushTargetGateway gateway = new AdminPushTargetGateway() {
            @Override
            public List<Recipient> listBatch(Filter filter, PublicId cursor, int limit) {
                return recipients;
            }

            @Override
            public long estimate(Filter filter) {
                return recipients.size();
            }
        };
        AnnouncementPublishedNotificationHandler h = new AnnouncementPublishedNotificationHandler(
                announcements, gateway, verifications, notifications, CLOCK);

        assertThatThrownBy(() -> h.onAnnouncementPublished(event(announcementId, TENANT)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("failed=1");
        assertThat(commands).hasSize(3);
    }

    private static Object field(Object target, String name) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("无法读取 NotificationCommand." + name, ex);
        }
    }
}
