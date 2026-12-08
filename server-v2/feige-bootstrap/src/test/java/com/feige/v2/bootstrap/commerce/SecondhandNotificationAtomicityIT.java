package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class SecondhandNotificationAtomicityIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Autowired
    private NotificationPort notifications;

    @Autowired
    private UnitOfWork unitOfWork;

    @Test
    void transactionFactAndChannelJobsShareBusinessCommitAndReplayIsIdempotent() {
        seedSchool(SCHOOL_A, "二手通知原子性学校");
        Session recipient = registerAndLogin(SCHOOL_A);
        PublicId recipientId = PublicId.parse(recipient.accountId);
        PublicId rolledBackOrder = PublicId.random();
        NotificationPort.Notice rolledBack = notice(recipientId, rolledBackOrder);
        int retryJobsBefore = retryJobCount();

        assertThatThrownBy(() -> unitOfWork.inTransaction(() -> {
            notifications.notify(rolledBack);
            throw new IllegalStateException("rollback transaction");
        })).isInstanceOf(IllegalStateException.class).hasMessage("rollback transaction");

        assertNotificationRows(recipientId, rolledBackOrder, 0);
        assertThat(retryJobCount()).isEqualTo(retryJobsBefore);

        PublicId committedOrder = PublicId.random();
        NotificationPort.Notice committed = notice(recipientId, committedOrder);
        unitOfWork.inTransaction(() -> {
            notifications.notify(committed);
            return null;
        });

        assertNotificationRows(recipientId, committedOrder, 1);
        String notificationId = jdbc.queryForObject("""
                SELECT BIN_TO_UUID(id) FROM notification
                WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?)
                  AND kind='TRADE_ORDER'
                """, String.class, SCHOOL_A, recipientId.value(), committedOrder.value());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM durable_job
                WHERE job_type='notification.channelRetry' AND business_key LIKE ?
                """, Integer.class, notificationId + ":%")).isEqualTo(2);
        assertThat(retryJobCount()).isEqualTo(retryJobsBefore + 2);

        unitOfWork.inTransaction(() -> {
            notifications.notify(committed);
            return null;
        });

        assertNotificationRows(recipientId, committedOrder, 1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM durable_job
                WHERE job_type='notification.channelRetry' AND business_key LIKE ?
                """, Integer.class, notificationId + ":%")).isEqualTo(2);
        assertThat(retryJobCount()).isEqualTo(retryJobsBefore + 2);
    }

    private NotificationPort.Notice notice(PublicId recipientId, PublicId orderId) {
        return new NotificationPort.Notice(SCHOOL_A, recipientId, "secondhand.order.paid", orderId,
                Map.of("orderNo", "atomicity-test"), Instant.now());
    }

    private void assertNotificationRows(PublicId recipientId, PublicId orderId, int expected) {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification
                WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?)
                  AND kind='TRADE_ORDER'
                """, Integer.class, SCHOOL_A, recipientId.value(), orderId.value())).isEqualTo(expected);
    }

    private int retryJobCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM durable_job WHERE job_type='notification.channelRetry'
                """, Integer.class);
    }
}
