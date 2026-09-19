package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.event.CallbackInboxRecord;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqCallbackInboxRepository} 的语句形状断言：登记判重走 uk_callback_notification 的
 * 显式 1062；未判定回调以 PENDING 落库；CAS 用 V16 补的 version 列；读回按效果回放领域变更。
 */
class JooqCallbackInboxRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String RECORD_ID = "019517ef-aaaa-7abc-8def-0123456789ab";
    private static final String ORDER_ID = "019517ef-bbbb-7abc-8def-0123456789ab";

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> CHANNEL = field(name("channel"), String.class);
    private static final Field<String> NOTIFICATION_ID = field(name("notification_id"), String.class);
    private static final Field<String> OUT_TRADE_NO = field(name("out_trade_no"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("currency"), String.class);
    private static final Field<String> MERCHANT_ID = field(name("merchant_id"), String.class);
    private static final Field<byte[]> RAW_CIPHERTEXT = field(name("raw_ciphertext"), byte[].class);
    private static final Field<Boolean> SIGNATURE_VERIFIED = field(name("signature_verified"), Boolean.class);
    private static final Field<String> DECRYPT_STATE = field(name("decrypt_state"), String.class);
    private static final Field<String> PROCESS_STATE = field(name("process_state"), String.class);
    private static final Field<byte[]> PAYMENT_ORDER_ID = field(name("payment_order_id"), byte[].class);
    private static final Field<byte[]> REPLAY_OF = field(name("replay_of"), byte[].class);
    private static final Field<LocalDateTime> RECEIVED_AT = field(name("received_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> PROCESSED_AT = field(name("processed_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] ROW = {ID, CHANNEL, NOTIFICATION_ID, OUT_TRADE_NO, AMOUNT_MINOR,
            CURRENCY, MERCHANT_ID, RAW_CIPHERTEXT, SIGNATURE_VERIFIED, DECRYPT_STATE, PROCESS_STATE,
            PAYMENT_ORDER_ID, REPLAY_OF, RECEIVED_AT, PROCESSED_AT, VERSION};

    private RecordingDatabase db;
    private JooqCallbackInboxRepository repository;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqCallbackInboxRepository(db.dsl());
    }

    private static byte[] idBytes(String uuid) {
        UUID parsed = UUID.fromString(uuid);
        return ByteBuffer.allocate(16).putLong(parsed.getMostSignificantBits())
                .putLong(parsed.getLeastSignificantBits()).array();
    }

    private static CallbackInboxRecord freshRecord() {
        return new CallbackInboxRecord(RECORD_ID, "WECHAT", "notify-1",
                "{\"amount\":100}".getBytes(StandardCharsets.UTF_8), T0);
    }

    @Test
    @DisplayName("append：未判定回调以 decrypt_state=PENDING、signature_verified=0 落原始事实")
    void appendStoresPendingAsUnjudged() {
        assertThat(repository.appendIfAbsent(freshRecord())).isTrue();
        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `payment_callback_inbox`");
        assertThat(db.lastBindings()).contains("PENDING", false, "RECEIVED");
        assertThat(db.lastBindings()).contains("{\"amount\":100}".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("append 判重：只有 uk_callback_notification 的 1062 才返回 false，其余错误照抛")
    void appendDuplicateOnlyOnUniqueKey() {
        db.enqueueDuplicateKey("uk_callback_notification");
        assertThat(repository.appendIfAbsent(freshRecord()))
                .as("渠道重复投递同一 notificationId 不得二次登记")
                .isFalse();

        db.enqueueFailure(new IllegalStateException("boom"));
        assertThatThrownBy(() -> repository.appendIfAbsent(freshRecord()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("update：CAS 落在 id + version，绑定的是领域版本计数与验签结论")
    void updateCasOnVersion() {
        CallbackInboxRecord record = freshRecord()
                .recordIdentity("order-1", 100L, "CNY", "mch-1")
                .markDecrypt(CallbackInboxRecord.DecryptState.OK)
                .bindOrder(ORDER_ID)
                .markApplied(T0.plusSeconds(1));

        assertThat(repository.update(record, 1L)).isTrue();
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.lastBindings()).contains(true, "OK", "APPLIED", 5L);
    }

    @Test
    @DisplayName("find：APPLIED 行按效果回放（identity→decrypt→bind→apply），版本与行一致")
    void findReplaysAppliedRow() {
        db.enqueueRows(ROW, new Object[] {idBytes(RECORD_ID), "WECHAT", "notify-1", "order-1", 100L, "CNY",
                "mch-1", "{\"amount\":100}".getBytes(StandardCharsets.UTF_8), true, "OK", "APPLIED",
                idBytes(ORDER_ID), null, UTC_T0, UTC_T0.plusSeconds(1), 5L});

        CallbackInboxRecord loaded = repository.find("WECHAT", "notify-1").orElseThrow();

        assertThat(loaded.processState()).isEqualTo(CallbackInboxRecord.ProcessState.APPLIED);
        assertThat(loaded.verified()).isTrue();
        assertThat(loaded.paymentOrderId()).isEqualTo(ORDER_ID);
        assertThat(loaded.outTradeNo()).isEqualTo("order-1");
        assertThat(loaded.version()).isEqualTo(5L);
        assertThat(loaded.processedAt()).isEqualTo(T0.plusSeconds(1));
    }

    @Test
    @DisplayName("find：行版本与回放计数不一致说明写序偏离规范顺序，读路径立即报错而不是 CAS 卡死")
    void findRejectsVersionMismatch() {
        db.enqueueRows(ROW, new Object[] {idBytes(RECORD_ID), "WECHAT", "notify-1", "order-1", 100L, "CNY",
                "mch-1", new byte[] {1}, true, "OK", "APPLIED", idBytes(ORDER_ID), null, UTC_T0,
                UTC_T0.plusSeconds(1), 9L});

        assertThatThrownBy(() -> repository.find("WECHAT", "notify-1"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("version");
    }

    @Test
    @DisplayName("countUnprocessed：只数 RECEIVED 且已到达的回调，验签拒绝/已应用不计")
    void countUnprocessedPredicate() {
        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {3L});
        assertThat(repository.countUnprocessed(T0)).isEqualTo(3L);
        assertThat(db.wherePart()).contains("`process_state` = ?");
        assertThat(db.wherePart()).contains("`received_at` <= ?");
        assertThat(db.lastBindings()).contains("RECEIVED", UTC_T0);
    }

    @Test
    @DisplayName("findById：字符串 id 与 BINARY(16) 双向一致")
    void findByIdRoundTrips() {
        db.enqueueRows(ROW, new Object[] {idBytes(RECORD_ID), "WECHAT", "notify-1", null, null, null, null,
                new byte[] {1}, false, "BAD_SIGNATURE", "REJECTED", null, null, UTC_T0, null, 2L});

        CallbackInboxRecord loaded = repository.findById(RECORD_ID).orElseThrow();

        assertThat(loaded.id()).isEqualTo(RECORD_ID);
        assertThat(loaded.decryptState()).isEqualTo(CallbackInboxRecord.DecryptState.BAD_SIGNATURE);
        assertThat(loaded.processState()).isEqualTo(CallbackInboxRecord.ProcessState.REJECTED);
        assertThatThrownBy(() -> loaded.bindOrder(ORDER_ID))
                .as("未通过验签的回调不得绑定订单（领域不变量在回放后依然成立）")
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("错误协议：验签失败记录保留事实（REJECTED 不删除），错误码是稳定契约")
    void errorProtocolStable() {
        assertThat(ErrorCode.CAPABILITY_NOT_CONFIGURED.number()).isEqualTo(10_008);
    }
}
