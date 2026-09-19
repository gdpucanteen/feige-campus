package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.idBytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.idText;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.event.CallbackInboxRecord;
import com.feige.v2.platform.port.CallbackInboxRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code payment_callback_inbox} 的 jOOQ 仓储：渠道回调"先落原始事实，再判定"（V5 + V16 补列）。
 *
 * <p>实现约束：
 * <ul>
 *   <li><b>登记走显式 1062</b>：{@code uk_callback_notification (channel, notification_id)} 冲突
 *       才返回 {@code false}（渠道重复投递）；其余错误照抛，绝不用 INSERT IGNORE 把真 bug 降级成
 *       "已存在"。原始密文必须先于任何判定落表——验签失败的回调也保留事实。</li>
 *   <li><b>尚未判定的回调以 {@code decrypt_state='PENDING'} 落库</b>：领域对象构造后
 *       {@code decryptState} 为 null（判定尚未发生），而列 NOT NULL；PENDING 是对"未判定"事实的
 *       诚实表达，读回时映射回 null。 {@code signature_verified} 同步为 0。</li>
 *   <li><b>CAS 用 V16 补的 {@code version} 列</b>：渠道重放处理与人工处置（MANUAL）并发时，
 *       {@code WHERE id=? AND version=?} 保证后提交者失败重读，而不是互相覆盖。</li>
 *   <li><b>读回 = 按效果回放领域变更</b>：{@code CallbackInboxRecord} 没有全字段恢复构造器，
 *       只能按"recordIdentity → markDecrypt → bindOrder → 终态"的规范顺序重放可见效果
 *       （身份四元组非空、decrypt_state 非 PENDING、payment_order_id 非空、process_state 终态）。
 *       version 是变更次数的计数，只要应用侧按同一集合的变更推进，回放计数与行版本一致；
 *       适配器在校验点强制两者相等，写序偏离时在读路径立即暴露，而不是把 CAS 卡成永久失败。</li>
 * </ul>
 */
public final class JooqCallbackInboxRepository implements CallbackInboxRepository {

    private static final Table<?> CALLBACK_INBOX = table(name("payment_callback_inbox"));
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

    private static final Field<?>[] COLUMNS = {ID, CHANNEL, NOTIFICATION_ID, OUT_TRADE_NO, AMOUNT_MINOR,
            CURRENCY, MERCHANT_ID, RAW_CIPHERTEXT, SIGNATURE_VERIFIED, DECRYPT_STATE, PROCESS_STATE,
            PAYMENT_ORDER_ID, REPLAY_OF, RECEIVED_AT, PROCESSED_AT, VERSION};

    /** 尚未判定时的占位值：V5 列注释只列了判定后的值域，PENDING 表达"原始事实已落、判定未发生"。 */
    static final String DECRYPT_PENDING = "PENDING";

    private final org.jooq.DSLContext dsl;

    public JooqCallbackInboxRepository(org.jooq.DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean appendIfAbsent(CallbackInboxRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            dsl.insertInto(CALLBACK_INBOX)
                    .set(ID, idBytes(record.id()))
                    .set(CHANNEL, record.channel())
                    .set(NOTIFICATION_ID, record.notificationId())
                    .set(OUT_TRADE_NO, record.outTradeNo())
                    .set(AMOUNT_MINOR, record.amountMinor())
                    .set(CURRENCY, record.currency())
                    .set(MERCHANT_ID, record.merchantId())
                    .set(RAW_CIPHERTEXT, requireColumn(record.rawPayload(), "rawPayload", "CallbackInboxRecord",
                            record.id()))
                    .set(SIGNATURE_VERIFIED, record.verified())
                    .set(DECRYPT_STATE, record.decryptState() == null
                            ? DECRYPT_PENDING
                            : record.decryptState().name())
                    .set(PROCESS_STATE, record.processState().name())
                    .set(PAYMENT_ORDER_ID, idBytes(record.paymentOrderId()))
                    .set(REPLAY_OF, idBytes(record.replayOf()))
                    .set(RECEIVED_AT, utc(record.receivedAt()))
                    .set(PROCESSED_AT, utc(record.processedAt()))
                    .set(VERSION, record.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public Optional<CallbackInboxRecord> find(String channel, String notificationId) {
        return fetchOne(CHANNEL.eq(channel).and(NOTIFICATION_ID.eq(notificationId)));
    }

    @Override
    public Optional<CallbackInboxRecord> findById(String id) {
        Objects.requireNonNull(id, "id");
        return fetchOne(ID.eq(idBytes(id)));
    }

    @Override
    public boolean update(CallbackInboxRecord record, long expectedVersion) {
        Objects.requireNonNull(record, "record");
        // 领域 version 记录的是"变更次数"（recordIdentity/markDecrypt/bindOrder/终态各 +1），
        // 两次 update 之间可能发生多次变更，所以这里写入 record.version() 本身，
        // CAS 谓词用 expectedVersion（调用方上次读到/写入的版本）——读回时的回放校验保证两者闭环。
        return dsl.update(CALLBACK_INBOX)
                .set(OUT_TRADE_NO, record.outTradeNo())
                .set(AMOUNT_MINOR, record.amountMinor())
                .set(CURRENCY, record.currency())
                .set(MERCHANT_ID, record.merchantId())
                .set(SIGNATURE_VERIFIED, record.verified())
                .set(DECRYPT_STATE, record.decryptState() == null ? DECRYPT_PENDING : record.decryptState().name())
                .set(PROCESS_STATE, record.processState().name())
                .set(PAYMENT_ORDER_ID, idBytes(record.paymentOrderId()))
                .set(REPLAY_OF, idBytes(record.replayOf()))
                .set(PROCESSED_AT, utc(record.processedAt()))
                .set(VERSION, record.version())
                .where(ID.eq(idBytes(record.id())))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public long countUnprocessed(Instant now) {
        Objects.requireNonNull(now, "now");
        Long counted = dsl.selectCount()
                .from(CALLBACK_INBOX)
                .where(PROCESS_STATE.eq(CallbackInboxRecord.ProcessState.RECEIVED.name())
                        .and(RECEIVED_AT.le(utc(now))))
                .fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    private Optional<CallbackInboxRecord> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS)
                .from(CALLBACK_INBOX)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private CallbackInboxRecord map(Record row) {
        String id = idText(requireColumn(row.get(ID), "id", "CallbackInboxRecord", null));
        String channel = requireColumn(row.get(CHANNEL), "channel", "CallbackInboxRecord", id);
        String notificationId = requireColumn(row.get(NOTIFICATION_ID), "notification_id",
                "CallbackInboxRecord", id);
        byte[] raw = requireColumn(row.get(RAW_CIPHERTEXT), "raw_ciphertext", "CallbackInboxRecord", id);
        Instant receivedAt = requireInstant(row.get(RECEIVED_AT), "received_at", "CallbackInboxRecord", id);
        CallbackInboxRecord record = new CallbackInboxRecord(id, channel, notificationId, raw, receivedAt);

        String decryptState = row.get(DECRYPT_STATE);
        if (hasIdentity(row)) {
            record.recordIdentity(row.get(OUT_TRADE_NO), row.get(AMOUNT_MINOR), row.get(CURRENCY),
                    row.get(MERCHANT_ID));
        }
        if (decryptState != null && !DECRYPT_PENDING.equals(decryptState)) {
            record.markDecrypt(CallbackInboxRecord.DecryptState.valueOf(decryptState));
        }
        byte[] orderId = row.get(PAYMENT_ORDER_ID);
        if (orderId != null) {
            record.bindOrder(idText(orderId));
        }
        CallbackInboxRecord.ProcessState processState = CallbackInboxRecord.ProcessState.valueOf(
                requireColumn(row.get(PROCESS_STATE), "process_state", "CallbackInboxRecord", id));
        Instant processedAt = instant(row.get(PROCESSED_AT));
        switch (processState) {
            case APPLIED -> record.markApplied(processedAt);
            case MANUAL -> record.markManual(processedAt);
            case DUPLICATE -> {
                byte[] replayOf = row.get(REPLAY_OF);
                if (replayOf == null) {
                    throw ErrorCode.INTERNAL_ERROR.of("CallbackInboxRecord " + id
                            + " 的 process_state=DUPLICATE 但 replay_of 为 NULL，疑似数据损坏");
                }
                record.markDuplicate(idText(replayOf));
            }
            case RECEIVED, REJECTED -> {
                // 判定前/验签拒绝：没有额外的终态变更需要回放
            }
        }

        long rowVersion = requireColumn(row.get(VERSION), "version", "CallbackInboxRecord", id);
        if (record.version() != rowVersion) {
            throw ErrorCode.INTERNAL_ERROR.of("CallbackInboxRecord " + id + " 的 version=" + rowVersion
                    + " 与按效果回放的变更次数 " + record.version()
                    + " 不一致：写入顺序偏离规范顺序（identity→decrypt→bind→终态），请核对处理链路");
        }
        return record;
    }

    private static boolean hasIdentity(Record row) {
        return row.get(OUT_TRADE_NO) != null || row.get(AMOUNT_MINOR) != null
                || row.get(CURRENCY) != null || row.get(MERCHANT_ID) != null;
    }
}
