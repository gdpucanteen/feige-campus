package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqNotificationFactGateway} 的语句形状断言：判重只认 uk_notification_dedupe 的 1062、
 * 同事件回查落 event_id、渠道回执是带幂等谓词的追加 UPDATE。
 */
class JooqNotificationFactGatewayTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("dedupe_key"), String.class);
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> TITLE = field(name("title_ciphertext"), byte[].class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<Boolean> MASKED = field(name("masked"), Boolean.class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> ROUTE = field(name("route"), String.class);
    private static final Field<LocalDateTime> READ_AT = field(name("read_at"), LocalDateTime.class);
    private static final Field<String> DELIVERED_CHANNELS = field(name("delivered_channels"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, RECIPIENT_ID, DEDUPE_KEY, EVENT_ID, KIND,
            TITLE, BODY, MASKED, TARGET_TYPE, TARGET_ID, ROUTE, READ_AT, DELIVERED_CHANNELS, CREATED_AT};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqNotificationFactGateway gateway;
    private PublicId notificationId;
    private PublicId recipientId;
    private PublicId actorId;
    private PublicId targetId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        gateway = new JooqNotificationFactGateway(db.dsl(), cipher);
        notificationId = PublicId.random();
        recipientId = PublicId.random();
        actorId = PublicId.random();
        targetId = PublicId.random();
    }

    private NotificationFact fact() {
        return new NotificationFact(notificationId, 7L, recipientId,
                NotificationFact.dedupeKeyOf(actorId, "LIKE", "CONTENT", targetId),
                "LIKE", "有人赞了你的内容", "正文", null, false, "CONTENT", targetId,
                "evt-1", null, T0);
    }

    private Object[] row(NotificationFact source) {
        return new Object[] {BYTES.apply(source.id().value()), source.tenantId(),
                BYTES.apply(source.recipientId().value()), source.dedupeKey(), source.sourceEventId(),
                source.kind(),
                cipher.encrypt(source.title(), "notification:" + source.id().value() + ":title"),
                cipher.encrypt(source.body(), "notification:" + source.id().value() + ":body"),
                source.masked(), source.targetType(), BYTES.apply(source.targetId().value()),
                source.route(),
                null,
                "WEBSOCKET",
                LocalDateTime.ofInstant(source.createdAt(), ZoneOffset.UTC)};
    }

    @Test
    @DisplayName("appendIfAbsent：uk_notification_dedupe 的 1062 = 幂等命中返回 false；PRIMARY 冲突照抛")
    void appendIfAbsentDuplicateSemantics() {
        assertThat(gateway.appendIfAbsent(fact())).isTrue();
        assertThat(db.lastBindings()).contains("LIKE", "evt-1");

        db.enqueueDuplicateKey("uk_notification_dedupe");
        assertThat(gateway.appendIfAbsent(fact()))
                .as("同一收件人同一去重键 = 重复投递幂等命中")
                .isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> gateway.appendIfAbsent(fact()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);

        db.enqueueFailure(new IllegalStateException("非约束失败"));
        assertThatThrownBy(() -> gateway.appendIfAbsent(fact()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("历史 commerce 通知：body 用旧 :params AAD 仍可读；参数 JSON 不作为摘要展示")
    void legacyParamsBodyIsTolerated() {
        Object[] legacy = {BYTES.apply(notificationId.value()), 7L, BYTES.apply(recipientId.value()),
                "legacy-key", "evt-legacy", "secondhand.order.paid",
                null,
                cipher.encrypt("{\"orderNo\":\"SH-1\"}",
                        "notification:" + notificationId.value() + ":params"),
                false, "order", BYTES.apply(targetId.value()), null, null, "WEBSOCKET",
                LocalDateTime.ofInstant(T0, ZoneOffset.UTC)};
        db.enqueueRows(ROW, legacy);

        List<NotificationFact> facts = gateway.findBySourceEvent("evt-legacy");

        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).title()).isNull();
        assertThat(facts.get(0).body())
                .as("旧参数 JSON 不是用户文案，不能把 {\"orderNo\":...} 当摘要")
                .isNull();
    }

    @Test
    @DisplayName("findBySourceEvent：按 event_id 回查同事件扇出的全部事实行")
    void findBySourceEventPredicate() {
        db.enqueueRows(ROW, row(fact()));
        List<NotificationFact> facts = gateway.findBySourceEvent("evt-1");

        assertThat(db.wherePart()).contains("`event_id` = ?");
        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).sourceEventId()).isEqualTo("evt-1");
    }

    @Test
    @DisplayName("markDelivered：追加写 concat_ws + 幂等谓词（未登记过该渠道才受影响）")
    void markDeliveredAppendsIdempotently() {
        gateway.markDelivered(notificationId, "PUSH");

        String sql = db.last().normalised();
        assertThat(db.lastSql()).startsWith("update");
        assertThat(sql).contains("concat_ws");
        assertThat(db.wherePart()).contains("`id` = ?").contains("delivered_channels");
    }

    @Test
    @DisplayName("markDelivered：非法渠道名（带逗号/超宽）直接拒绝，防止 CSV 注入")
    void markDeliveredRejectsBadChannel() {
        assertThatThrownBy(() -> gateway.markDelivered(notificationId, "PUSH,SMS"))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(db.executed()).isEmpty();
    }

    @Test
    @DisplayName("findByDedupeKey：唯一键两列等值查询；标题/正文密文解回")
    void findByDedupeKeyRoundTrip() {
        db.enqueueRows(ROW, row(fact()));
        var loaded = gateway.findByDedupeKey(recipientId, fact().dedupeKey()).orElseThrow();

        assertThat(db.wherePart()).contains("`recipient_id` = ?").contains("`dedupe_key` = ?");
        assertThat(loaded.title()).isEqualTo("有人赞了你的内容");
        assertThat(loaded.masked()).isFalse();
    }

    @Test
    @DisplayName("Commerce 跑腿交接事实可从平台通知收件箱 TRADE 分类读取")
    void handoffFactIsVisibleInTradeInboxCategory() {
        NotificationFact handoff = new NotificationFact(notificationId, 7L, recipientId,
                "handoff:" + notificationId.value(), "errand.handoff.offered", "骑手交接邀请",
                "订单 ER-1 有新的交接邀请", null, false, "ERRAND_ORDER", targetId,
                "evt-handoff", null, T0);
        db.enqueueRows(ROW, row(handoff));
        var inbox = new PlatformNotificationInboxService(gateway, TimeProvider.mutable(T0));

        var page = inbox.page(recipientId, 7L, PlatformNotificationInboxService.CATEGORY_TRADE,
                false, null, 20);

        assertThat(db.wherePart()).contains("not like");
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo("errand.handoff.offered");
            assertThat(item.targetType()).isEqualTo("ERRAND_ORDER");
            assertThat(item.targetId()).isEqualTo(targetId);
        });

        inbox.markAllRead(recipientId, 7L, PlatformNotificationInboxService.CATEGORY_TRADE);
        assertThat(db.last().normalised()).contains("like");
        assertThat(List.of(db.lastBindings())).contains("errand.");
    }
}
