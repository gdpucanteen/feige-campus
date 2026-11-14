package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * V160：活动取消后的报名人通知。
 *
 * <p>钉三件事：每条报名各一条、幂等事件键按“活动 + 报名”稳定、单条失败不吞掉其余人。
 */
class ActivityCancellationNotifierTest {

    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;
    private static final Instant T0 = Instant.parse("2026-11-08T00:00:00Z");

    private final ActiveTenant admin = new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL,
            ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
    private final NotificationApplicationService notifications = mock(NotificationApplicationService.class);
    private final ActivityCancellationNotifier notifier = new ActivityCancellationNotifier(notifications);

    @Test
    @DisplayName("每条作废报名各发一条：收件人取报名账号，路由固定校园页，事件键按活动+报名稳定")
    void notifiesEveryCancelledSignup() {
        Activity activity = cancelledActivity();
        ActivitySignup first = cancelledSignup(activity, V2PlatformTestFakes.id());
        ActivitySignup second = cancelledSignup(activity, V2PlatformTestFakes.id());
        when(notifications.notifyRecipient(any()))
                .thenReturn(NotificationApplicationService.NotificationOutcome.inAppOnly(
                        V2PlatformTestFakes.id(), first.accountId(), false));

        int notified = notifier.notifyCancelled(admin, activity, List.of(first, second), "trace-1");

        assertThat(notified).isEqualTo(2);
        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications, times(2)).notifyRecipient(captor.capture());
        List<NotificationApplicationService.NotificationCommand> commands = captor.getAllValues();
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::recipientId)
                .containsExactly(first.accountId(), second.accountId());
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::kind)
                .containsOnly(ActivityCancellationNotifier.KIND);
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::action)
                .containsOnly(ActivityCancellationNotifier.ACTION);
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::route)
                .containsOnly(ActivityCancellationNotifier.ROUTE);
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::sourceEventId)
                .containsExactly("activity-cancelled:" + activity.id().value() + ":" + first.id().value(),
                        "activity-cancelled:" + activity.id().value() + ":" + second.id().value());
        assertThat(commands).extracting(NotificationApplicationService.NotificationCommand::title)
                .containsOnly("活动已取消");
    }

    @Test
    @DisplayName("单个账号通知异常不阻塞其余人，返回值如实只计成功条数")
    void singleFailureDoesNotBlockOthers() {
        Activity activity = cancelledActivity();
        ActivitySignup first = cancelledSignup(activity, V2PlatformTestFakes.id());
        ActivitySignup second = cancelledSignup(activity, V2PlatformTestFakes.id());
        when(notifications.notifyRecipient(any()))
                .thenThrow(new RuntimeException("notification db down"))
                .thenReturn(NotificationApplicationService.NotificationOutcome.inAppOnly(
                        V2PlatformTestFakes.id(), second.accountId(), false));

        int notified = notifier.notifyCancelled(admin, activity, List.of(first, second), "trace-2");

        assertThat(notified).isEqualTo(1);
        verify(notifications, times(2)).notifyRecipient(any());
    }

    private static Activity cancelledActivity() {
        return new Activity(V2PlatformTestFakes.id(), SCHOOL, "校园歌手大赛", null, null,
                Activity.KIND_SIGNUP, 50, 0, 0, Money.ofMinor(0, "CNY"),
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), T0.plusSeconds(3_600),
                Activity.STATE_CANCELLED, 2L, null, null);
    }

    private static ActivitySignup cancelledSignup(Activity activity, PublicId accountId) {
        return new ActivitySignup(V2PlatformTestFakes.id(), activity.tenantId(), activity.id(), accountId,
                ActivitySignup.CANCELLED, null, null, null, null, T0, T0, 2L);
    }
}
