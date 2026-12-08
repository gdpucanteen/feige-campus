package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JooqCommerceNotifierPreferenceDispatchTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-12-07T02:00:00Z");

    @Test
    void optionalSecondhandRemindersUsePlatformPreferenceAndQuietPipeline() {
        var database = new RecordingDatabase(SQLDialect.MYSQL);
        var platformNotifications = mock(NotificationApplicationService.class);
        var notifier = new JooqCommerceNotifier(database.dsl(), new AesGcmCipher(KEY_32), null,
                platformNotifications);
        PublicId recipient = PublicId.random();
        PublicId listing = PublicId.random();
        NotificationPort.Notice notice = NotificationPort.Notice.listing(1001L, recipient,
                SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED, listing,
                Map.of("title", "教材", "priceLabel", "¥8.00"), NOW)
                .withDedupeDiscriminator("subscription-1");

        notifier.notify(notice);
        notifier.notify(notice);

        ArgumentCaptor<NotificationApplicationService.NotificationCommand> commands =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(platformNotifications, times(2)).notifyRecipient(commands.capture());
        assertThat(database.statementCount()).isZero();
        var first = commands.getAllValues().getFirst();
        var replay = commands.getAllValues().getLast();
        assertThat(first.kind()).isEqualTo(SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED);
        assertThat(first.targetType()).isEqualTo(NotificationPort.TARGET_LISTING);
        assertThat(first.targetId()).isEqualTo(listing);
        assertThat(first.title()).isEqualTo("你订阅的商品降价了");
        assertThat(first.body()).contains("教材", "¥8.00");
        assertThat(first.route()).isEqualTo("/v2/pages-trade/secondhand-order/index?listingId="
                + listing.value() + "&__lc=native");
        assertThat(first.requestedChannels()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
        assertThat(first.sourceEventId()).isEqualTo(replay.sourceEventId());
        assertThat(first.dedupeToken()).isEqualTo("subscription-1");
    }

    @Test
    void mandatoryCommerceNotificationsUseThePlatformDeliveryPipeline() {
        var database = new RecordingDatabase(SQLDialect.MYSQL);
        var platformNotifications = mock(NotificationApplicationService.class);
        var notifier = new JooqCommerceNotifier(database.dsl(), new AesGcmCipher(KEY_32), null,
                platformNotifications);

        PublicId order = PublicId.random();
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(), "secondhand.order.paid",
                order, Map.of("orderNo", "SH-1"), NOW));

        var commands = ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(platformNotifications).notifyRecipient(commands.capture());
        assertThat(database.statementCount()).isZero();
        assertThat(commands.getValue().route()).isEqualTo("/v2/pages-trade/secondhand-order/index?id=" + order.value() + "&__lc=native");
        assertThat(commands.getValue().body()).contains("SH-1");
        assertThat(commands.getValue().action()).isEqualTo("secondhand.order.paid");
        assertThat(commands.getValue().kind()).isEqualTo("TRADE_ORDER");
        assertThat(commands.getValue().targetType()).isEqualTo("SECONDHAND_ORDER");
        assertThat(commands.getValue().requestedChannels()).containsExactlyInAnyOrder(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL);
    }
}
