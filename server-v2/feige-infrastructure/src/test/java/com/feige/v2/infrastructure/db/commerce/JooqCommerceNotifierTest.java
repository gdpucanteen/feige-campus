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
import com.feige.v2.kernel.error.V2Exception;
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
    @DisplayName("notify 写 notification 行：kind=模板键、dedupe=模板键:订单号、target 回链订单，标题/正文渲染后加密")
    void noticeRowBindsTemplateKeyAndEncryptedParams() {
        PublicId orderId = PublicId.random();
        NotificationPort.Notice notice = new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.order.paid", orderId, Map.of("orderNo", "SH-1001-20260919-00000001"), T0);

        notifier.notify(notice);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `notification`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(11);
        assertThat(bindings[3]).isEqualTo("secondhand.order.paid:order:" + orderId.value());
        assertThat(bindings[4]).isEqualTo("secondhand.order.paid");
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        byte[] title = (byte[]) bindings[5];
        assertThat(new String(cipher.decrypt(title, JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("买家已付款");
        byte[] body = (byte[]) bindings[6];
        assertThat(new String(cipher.decrypt(body, JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 SH-1001-20260919-00000001 已付款，请尽快发货");
        assertThat(bindings[7]).isEqualTo(0);
        assertThat(bindings[8]).isEqualTo("order");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        assertThat(bindings[10]).isEqualTo(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("退款否决/撤销两条新通知有可读文案；未知模板键不被伪装成已渲染文案")
    void refundNegotiationCopiesExistAndUnknownKeysFallBack() {
        PublicId orderId = PublicId.random();
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.refund.rejected", orderId, Map.of("orderNo", "SH-9"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("退款申请被拒绝");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 SH-9 的退款申请被拒绝");

        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.unknown.event", PublicId.random(), Map.of("orderNo", "SH-10"), T0));
        Object[] fallback = db.lastBindings();
        String fallbackId = UuidBytes.toString((byte[]) fallback[0]);
        assertThat(new String(cipher.decrypt((byte[]) fallback[5], JooqCommerceNotifier.aad(fallbackId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("secondhand.unknown.event");
        assertThat(new String(cipher.decrypt((byte[]) fallback[6], JooqCommerceNotifier.aad(fallbackId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("{\"orderNo\":\"SH-10\"}");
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
    @DisplayName("撞的不是去重键就不许收敛：PRIMARY 冲突（通知 id 被复用）必须上抛")
    void duplicateOnAnotherIndexIsRethrown() {
        // 旧实现把任何 1062 都当成"这一单这个模板已通知过"静默吞掉。
        // 那一格吞掉的正是"通知根本没写进去"——看板与读者只会表现出少一条通知，查不出来源。
        db.enqueueDuplicateKey("notification.PRIMARY");

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> notifier.notify(notice()))
                .withMessageContaining("PRIMARY");
    }

    @Test
    @DisplayName("模板键超过 kind 列宽在写库前拒绝")
    void oversizedTemplateKeyIsRejected() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "列宽", () -> notifier.notify(new NotificationPort.Notice(
                1001L, PublicId.random(), "x".repeat(33), PublicId.random(), Map.of(), T0)));
    }

    @Test
    @DisplayName("商品维度通知（降价给想要者）：target_type=listing、dedupe 带 listing 维度、文案用 title/priceLabel")
    void listingScopedNoticeWritesListingTarget() {
        PublicId listingId = PublicId.random();
        notifier.notify(NotificationPort.Notice.listing(1001L, PublicId.random(),
                "secondhand.want.price_dropped", listingId,
                Map.of("title", "考研真题", "priceLabel", "¥99.0"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        // dedupe key 带维度：订单通知与商品通知即便 relatedId 同值也互不抑制
        assertThat(bindings[3]).isEqualTo("secondhand.want.price_dropped:listing:" + listingId.value());
        assertThat(bindings[8]).isEqualTo("listing");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("你想要的商品降价了");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("《考研真题》现在售价 ¥99.0，快来看看");
    }

    private NotificationPort.Notice notice() {
        return new NotificationPort.Notice(1001L, PublicId.random(), "secondhand.order.paid",
                PublicId.random(), Map.of("orderNo", "SH-1"), T0);
    }
}
