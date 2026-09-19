package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqCommerceNotifier} 的断言：模板键与参数分离落库（参数加密）、
 * dedupe 唯一键抑制重放通知、真错误照抛。
 */
class JooqCommerceNotifierTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqCommerceNotifier notifier = new JooqCommerceNotifier(db.dsl(), cipher);

    @Test
    @DisplayName("notify 写 notification 行：kind=模板键、dedupe=模板键:订单号、target 回链订单，参数密文 AAD 绑通知 ID")
    void noticeRowBindsTemplateKeyAndEncryptedParams() {
        PublicId orderId = PublicId.random();
        NotificationPort.Notice notice = new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.order.paid", orderId, Map.of("orderNo", "SH-1001-20260919-00000001"), T0);

        notifier.notify(notice);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `notification`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(10);
        assertThat(bindings[3]).isEqualTo("secondhand.order.paid:" + orderId.value());
        assertThat(bindings[4]).isEqualTo("secondhand.order.paid");
        assertThat(bindings[6]).isEqualTo(0);
        assertThat(bindings[7]).isEqualTo("order");
        assertThat((byte[]) bindings[8]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        byte[] body = (byte[]) bindings[5];
        assertThat(new String(cipher.decrypt(body, JooqCommerceNotifier.aad(noticeId)),
                StandardCharsets.UTF_8)).contains("\"orderNo\":\"SH-1001-20260919-00000001\"");
        assertThat(bindings[9]).isEqualTo(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("唯一键冲突 = 重复通知被抑制（尽力而为旁路的重放语义）；其余失败照抛")
    void duplicatesAreSuppressedButRealFailuresRethrown() {
        db.enqueueDuplicateKey("uk_notification_dedupe");
        notifier.notify(notice());
        assertThat(db.statementCount()).isEqualTo(1);

        db.enqueueFailure(new IllegalStateException("notification table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> notifier.notify(notice()));
    }

    @Test
    @DisplayName("模板键超过 kind 列宽在写库前拒绝")
    void oversizedTemplateKeyIsRejected() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "列宽", () -> notifier.notify(new NotificationPort.Notice(
                1001L, PublicId.random(), "x".repeat(33), PublicId.random(), Map.of(), T0)));
    }

    private NotificationPort.Notice notice() {
        return new NotificationPort.Notice(1001L, PublicId.random(), "secondhand.order.paid",
                PublicId.random(), Map.of("orderNo", "SH-1"), T0);
    }
}
