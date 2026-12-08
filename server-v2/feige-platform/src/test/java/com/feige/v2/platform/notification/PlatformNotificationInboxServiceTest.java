package com.feige.v2.platform.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.NotificationFactGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("平台通知收件箱：分类派生与读/置读编排")
class PlatformNotificationInboxServiceTest {

    private static final PublicId RECIPIENT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");

    private NotificationFactGateway facts;
    private TimeProvider.MutableTimeProvider time;
    private PlatformNotificationInboxService service;

    @BeforeEach
    void setUp() {
        facts = mock(NotificationFactGateway.class);
        time = TimeProvider.mutable(T0);
        service = new PlatformNotificationInboxService(facts, time);
    }

    @Test
    @DisplayName("分类派生：交易/跑腿→TRADE，认证→VERIFICATION，提醒→REMINDER，其余→SYSTEM")
    void derivesCategoryFromKind() {
        assertThat(PlatformNotificationInboxService.categoryOf("TRADE_ORDER")).isEqualTo("TRADE");
        assertThat(PlatformNotificationInboxService.categoryOf("ERRAND_ACCEPTED")).isEqualTo("TRADE");
        assertThat(PlatformNotificationInboxService.categoryOf("errand.handoff.offered")).isEqualTo("TRADE");
        assertThat(PlatformNotificationInboxService.categoryOf("RIDER_CERT")).isEqualTo("VERIFICATION");
        assertThat(PlatformNotificationInboxService.categoryOf("STUDENT_VERIFICATION_APPROVED"))
                .isEqualTo("VERIFICATION");
        assertThat(PlatformNotificationInboxService.categoryOf("REMINDER_BACK_TO_SCHOOL"))
                .isEqualTo("REMINDER");
        assertThat(PlatformNotificationInboxService.categoryOf("secondhand.sale.reminder")).isEqualTo("REMINDER");
        assertThat(PlatformNotificationInboxService.categoryOf("SYSTEM_ANNOUNCEMENT"))
                .isEqualTo("SYSTEM");
        assertThat(PlatformNotificationInboxService.categoryOf("SECURITY_ALERT")).isEqualTo("SYSTEM");
        assertThat(PlatformNotificationInboxService.isPlatformCategory("TRADE")).isTrue();
        assertThat(PlatformNotificationInboxService.isPlatformCategory("COMMENT")).isFalse();
    }

    @Test
    @DisplayName("page：按类目过滤，保留原始游标推进；未读计数走端口")
    void filtersByCategoryAndKeepsCursor() {
        List<NotificationFact> rows = List.of(
                fact("TRADE_ORDER", "订单已发货"),
                fact("ERRAND_ACCEPTED", "骑手已接单"),
                fact("SYSTEM_ANNOUNCEMENT", "停水通知"));
        when(facts.pageInbox(eq(RECIPIENT), eq(TENANT), anyBoolean(), any(), anyInt()))
                .thenReturn(new CursorPage<>(rows, "CURSOR_NEXT", true));
        when(facts.unreadInboxCount(RECIPIENT, TENANT)).thenReturn(4L);

        CursorPage<NotificationFact> page = service.page(RECIPIENT, TENANT, "TRADE", false, null, 20);

        assertThat(page.items()).extracting(NotificationFact::kind)
                .containsExactly("TRADE_ORDER", "ERRAND_ACCEPTED");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(page.items().get(1).id().value());
        assertThat(service.unreadCount(RECIPIENT, TENANT)).isEqualTo(4L);
    }

    @Test
    @DisplayName("markRead/markAllRead：时间取 TimeProvider，永远按收件人收窄")
    void markReadAndAllUseClockAndRecipient() {
        NotificationFact row = fact("TRADE_ORDER", "订单已发货");
        when(facts.markInboxRead(row.id(), RECIPIENT, TENANT, T0)).thenReturn(Optional.of(row));
        when(facts.markAllInboxRead(RECIPIENT, TENANT, T0)).thenReturn(2);

        assertThat(service.markRead(row.id(), RECIPIENT, TENANT)).contains(row);
        assertThat(service.markAllRead(RECIPIENT, TENANT)).isEqualTo(2);

        verify(facts).markInboxRead(row.id(), RECIPIENT, TENANT, T0);
        verify(facts).markAllInboxRead(RECIPIENT, TENANT, T0);
    }

    @Test
    @DisplayName("unreadCounts：按 kind 派生类目聚合，四类恒在且同类别名相加（P2-10）")
    void aggregatesUnreadCountsByCategory() {
        when(facts.unreadInboxCountsByKind(RECIPIENT, TENANT)).thenReturn(java.util.Map.of(
                "TRADE_ORDER", 2L, "ERRAND_ACCEPTED", 3L, "errand.handoff.offered", 4L,
                "RIDER_CERT", 1L));

        java.util.Map<String, Long> counts = service.unreadCounts(RECIPIENT, TENANT);

        assertThat(counts).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                "TRADE", 9L, "SYSTEM", 0L, "VERIFICATION", 1L, "REMINDER", 0L));
    }

    private static NotificationFact fact(String kind, String title) {
        return new NotificationFact(PublicId.random(), TENANT, RECIPIENT,
                "actor:" + kind + ":" + PublicId.random().value(), kind, title, "正文",
                "/v2/pages-trade/secondhand-order/index?tab=BUYER", false, "SECONDHAND_ORDER",
                PublicId.random(), "evt-" + kind, null, T0);
    }
}
