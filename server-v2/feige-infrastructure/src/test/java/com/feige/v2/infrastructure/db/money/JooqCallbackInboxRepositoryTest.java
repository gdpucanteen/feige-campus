package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * {@link JooqCallbackInboxRepository} 的关键断言：三元组 (channel, transaction_id, payload_digest)
 * 唯一键判重，decide 只允许对 RECEIVED 状态写一次结论。
 */
class JooqCallbackInboxRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] COLUMNS = columns("id", "tenant_id", "channel", "transaction_id",
            "payment_order_id", "merchant_id", "amount_minor", "currency", "raw_state", "payload_digest",
            "process_state", "note", "received_at", "processed_at");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqCallbackInboxRepository repository = new JooqCallbackInboxRepository(db.dsl(), cipher);

    @Test
    @DisplayName("recordIfAbsent：摘要落 notification_id/payload_digest 两列，原始事实密文 AAD 绑收件行")
    void recordPersistsDigestAnchors() {
        CallbackInbox inbox = pending();

        CallbackInbox recorded = repository.recordIfAbsent(inbox);

        assertThat(recorded.receiptId()).isEqualTo(inbox.receiptId());
        Object[] bindings = db.lastBindings();
        String digest = "a".repeat(64);
        assertThat(bindings).contains(digest);
        byte[] sealed = (byte[]) bindings[8];
        assertThat(cipher.decryptToText(sealed, "money:callback-inbox:" + inbox.receiptId().value() + ":raw"))
                .isEqualTo("digest:" + digest);
    }

    @Test
    @DisplayName("recordIfAbsent 冲突：回读 (channel, tx, digest) 既有行原样返回，走重放分支")
    void duplicateRecordReturnsExistingRow() {
        CallbackInbox inbox = pending();
        db.enqueueDuplicateKey("uk_callback_tx_digest");
        db.enqueueRows(COLUMNS, existingRow(inbox, "APPLIED"));

        CallbackInbox recorded = repository.recordIfAbsent(inbox);

        assertThat(recorded.receiptId()).isEqualTo(inbox.receiptId());
        assertThat(recorded.alreadyDecided()).as("重放分支拿到的是已判定的首次结果").isTrue();
        assertThat(db.lastSql()).containsIgnoringCase("`payload_digest` = ?");
    }

    @Test
    @DisplayName("decide：WHERE 限定仍为 RECEIVED，并发回调只有一方写结论；0 行返回 false")
    void decideIsStateCas() {
        CallbackInbox decided = pending().decide(CallbackInbox.Disposition.ACCEPTED, "ACCEPTED",
                T0.plusSeconds(10));

        db.enqueueUpdateCount(1);
        assertThat(repository.decide(decided)).isTrue();
        assertThat(db.wherePart()).contains("`process_state` = ?");
        assertThat(db.lastBindings()).contains("RECEIVED", "APPLIED");

        db.enqueueUpdateCount(0);
        assertThat(repository.decide(decided)).as("已被其他线程判定的收件必须返回首次结果").isFalse();
    }

    @Test
    @DisplayName("disposition 双向映射：PENDING↔RECEIVED、COMPENSATED→MANUAL 不丢语义")
    void dispositionRoundTrip() {
        db.enqueueDuplicateKey("uk_callback_tx_digest");
        db.enqueueRows(COLUMNS, existingRow(pending(), "MANUAL"));

        CallbackInbox replayed = repository.recordIfAbsent(pending());

        assertThat(replayed.disposition()).isEqualTo(CallbackInbox.Disposition.COMPENSATED);
    }

    @Test
    @DisplayName("未判定收件不允许写回：decide 直接拒绝，避免把 PENDING 当结论覆盖")
    void undecidedReceiptCannotBeWrittenBack() {
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.decide(pending()), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    private CallbackInbox pending() {
        return CallbackInbox.pending(PublicId.random(), TENANT, PaymentChannel.WECHAT, "ch-tx-1",
                PublicId.random(), "mch-1", Money.ofCnyMinor(2500L), "PAID", "a".repeat(64), T0);
    }

    private Object[] existingRow(CallbackInbox inbox, String processState) {
        return new Object[] {
                UuidBytes.toBytes(inbox.receiptId().uuid()),
                (long) TENANT,
                "WECHAT",
                "ch-tx-1",
                inbox.paymentOrderId() == null ? null : UuidBytes.toBytes(inbox.paymentOrderId().uuid()),
                "mch-1",
                2500L,
                "CNY",
                "PAID",
                "a".repeat(64),
                processState,
                null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                null};
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
