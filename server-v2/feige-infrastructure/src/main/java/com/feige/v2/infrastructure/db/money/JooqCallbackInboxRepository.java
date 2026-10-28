package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.truncate;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackInboxRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code payment_callback_inbox} 的 jOOQ 仓储：渠道"说过什么"必须先落库，再做任何资金判定。
 *
 * <p>幂等防线：端口契约的三元组 {@code (channel, channelTransactionId, payloadDigest)}。
 * {@code recordIfAbsent} 直接 INSERT，命中 {@code uk_callback_tx_digest} 后回读既有行原样返回
 * （调用方据此走重放分支，绝不产生第二份资金事实）；既有行回读不到属于数据被并发清理的异常态，
 * 落稳定 409 而不是假装成功。原始报文在到达本仓储前已被验签层消费，落库的是摘要密文
 * （AAD 绑收件 ID）：争议核验以收件箱判定轨迹 + 渠道账单行复核，明文不进库。
 *
 * <p>{@link #decide} 是唯一的结论写入通道：WHERE 限定仍是 RECEIVED（PENDING），0 行表示
 * 已被并发回调判定，调用方必须返回首次结果。
 */
public final class JooqCallbackInboxRepository implements CallbackInboxRepository {

    private static final Table<?> INBOX = table(name("payment_callback_inbox"));

    private static final Field<byte[]> ID = field(name("payment_callback_inbox", "id"), byte[].class);
    private static final Field<String> CHANNEL = field(name("payment_callback_inbox", "channel"), String.class);
    private static final Field<String> NOTIFICATION_ID =
            field(name("payment_callback_inbox", "notification_id"), String.class);
    private static final Field<String> OUT_TRADE_NO =
            field(name("payment_callback_inbox", "out_trade_no"), String.class);
    private static final Field<String> TRANSACTION_ID =
            field(name("payment_callback_inbox", "transaction_id"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("payment_callback_inbox", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("payment_callback_inbox", "currency"), String.class);
    private static final Field<String> MERCHANT = field(name("payment_callback_inbox", "merchant_id"), String.class);
    private static final Field<byte[]> RAW_CIPHERTEXT =
            field(name("payment_callback_inbox", "raw_ciphertext"), byte[].class);
    private static final Field<Boolean> SIGNATURE_VERIFIED =
            field(name("payment_callback_inbox", "signature_verified"), boolean.class);
    private static final Field<String> DECRYPT_STATE =
            field(name("payment_callback_inbox", "decrypt_state"), String.class);
    private static final Field<String> PROCESS_STATE =
            field(name("payment_callback_inbox", "process_state"), String.class);
    private static final Field<byte[]> PAYMENT_ORDER_ID =
            field(name("payment_callback_inbox", "payment_order_id"), byte[].class);
    private static final Field<Long> TENANT = field(name("payment_callback_inbox", "tenant_id"), Long.class);
    private static final Field<String> PAYLOAD_DIGEST =
            field(name("payment_callback_inbox", "payload_digest"), String.class);
    private static final Field<String> RAW_STATE = field(name("payment_callback_inbox", "raw_state"), String.class);
    private static final Field<String> NOTE = field(name("payment_callback_inbox", "note"), String.class);
    private static final Field<java.time.LocalDateTime> RECEIVED_AT =
            field(name("payment_callback_inbox", "received_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> PROCESSED_AT =
            field(name("payment_callback_inbox", "processed_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, CHANNEL, TRANSACTION_ID, PAYMENT_ORDER_ID, MERCHANT,
            AMOUNT_MINOR, CURRENCY, RAW_STATE, PAYLOAD_DIGEST, PROCESS_STATE, NOTE, RECEIVED_AT, PROCESSED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCallbackInboxRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public CallbackInbox recordIfAbsent(CallbackInbox inbox) {
        Objects.requireNonNull(inbox, "inbox");
        try {
            dsl.insertInto(INBOX)
                    .set(ID, bytes(inbox.receiptId()))
                    .set(CHANNEL, inbox.channel().name())
                    // notification_id 列承载"同一报文重放必然相同"的稳定标识：取规范化摘要
                    // （验签层保证同报文同摘要），与 uk_callback_notification 共同兜底。
                    .set(NOTIFICATION_ID, requireDigest(inbox))
                    .set(OUT_TRADE_NO, outTradeNoOf(inbox))
                    .set(TRANSACTION_ID, inbox.channelTransactionId())
                    .set(AMOUNT_MINOR, inbox.paidAmount() == null ? null : inbox.paidAmount().minor())
                    .set(CURRENCY, inbox.paidAmount() == null ? null : inbox.paidAmount().currency())
                    .set(MERCHANT, inbox.merchantId())
                    .set(RAW_CIPHERTEXT, sealDigest(inbox))
                    .set(SIGNATURE_VERIFIED, false)
                    .set(DECRYPT_STATE, "OK")
                    .set(PROCESS_STATE, processState(inbox.disposition()))
                    .set(PAYMENT_ORDER_ID, bytes(inbox.paymentOrderId()))
                    .set(TENANT, inbox.tenantId())
                    .set(PAYLOAD_DIGEST, requireDigest(inbox))
                    .set(RAW_STATE, inbox.rawState())
                    .set(NOTE, truncate(inbox.note(), 256))
                    .set(RECEIVED_AT, MoneyValues.utc(inbox.receivedAt()))
                    .set(PROCESSED_AT, MoneyValues.utc(inbox.decidedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return findByTransaction(inbox.channel(), inbox.channelTransactionId(), inbox.payloadDigest())
                    .orElseThrow(() -> ErrorCode.CONFLICT.of(
                            "回调收件冲突（唯一键挡下且无法回读既有行）: " + inbox.receiptId() + " – "
                                    + duplicateKeyDetail(ex)));
        }
        return inbox;
    }

    @Override
    public Optional<CallbackInbox> findById(PublicId receiptId) {
        Objects.requireNonNull(receiptId, "receiptId");
        return fetchOne(ID.eq(UuidBytes.toBytes(receiptId.uuid())));
    }

    @Override
    public Optional<CallbackInbox> findByTransaction(PaymentChannel channel, String channelTransactionId,
                                                     String payloadDigest) {
        Objects.requireNonNull(channel, "channel");
        if (channelTransactionId == null || channelTransactionId.isBlank()
                || payloadDigest == null || payloadDigest.isBlank()) {
            return Optional.empty();
        }
        return fetchOne(CHANNEL.eq(channel.name())
                .and(TRANSACTION_ID.eq(channelTransactionId))
                .and(PAYLOAD_DIGEST.eq(payloadDigest)));
    }

    @Override
    public List<CallbackInbox> findByPaymentOrder(PublicId paymentOrderId) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        return dsl.select(COLUMNS).from(INBOX)
                .where(PAYMENT_ORDER_ID.eq(UuidBytes.toBytes(paymentOrderId.uuid())))
                .orderBy(RECEIVED_AT, ID)
                .fetch(this::map);
    }

    @Override
    public boolean decide(CallbackInbox inbox) {
        Objects.requireNonNull(inbox, "inbox");
        if (!inbox.alreadyDecided()) {
            throw ErrorCode.VALIDATION_FAILED.of("收件 " + inbox.receiptId() + " 尚无结论，不能写回收件箱");
        }
        int affected = dsl.update(INBOX)
                .set(PROCESS_STATE, processState(inbox.disposition()))
                .set(NOTE, truncate(inbox.note(), 256))
                .set(PROCESSED_AT, MoneyValues.utc(inbox.decidedAt()))
                .where(ID.eq(UuidBytes.toBytes(inbox.receiptId().uuid())))
                // 只有仍是 PENDING（RECEIVED）的收件能被判定：并发回调只有一方写结论。
                .and(PROCESS_STATE.eq(processState(CallbackInbox.Disposition.PENDING)))
                .execute();
        return affected == 1;
    }

    @Override
    public boolean markSignatureVerified(PublicId receiptId) {
        Objects.requireNonNull(receiptId, "receiptId");
        // 只写这一格：验签结论与业务判定是两条事实，后者由 decide 的 CAS 负责。
        return dsl.update(INBOX)
                .set(SIGNATURE_VERIFIED, true)
                .where(ID.eq(UuidBytes.toBytes(receiptId.uuid())))
                .execute() == 1;
    }

    private Optional<CallbackInbox> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(INBOX)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    private CallbackInbox map(Record row) {
        PublicId receiptId = requireColumn(id(row.get(ID)), "id", "回调收件", null);
        return new CallbackInbox(receiptId,
                requireColumn(row.get(TENANT), "tenant_id", "回调收件", receiptId),
                PaymentChannel.valueOf(requireColumn(row.get(CHANNEL), "channel", "回调收件", receiptId)),
                requireColumn(row.get(TRANSACTION_ID), "transaction_id", "回调收件", receiptId),
                id(row.get(PAYMENT_ORDER_ID)),
                row.get(MERCHANT),
                amountOf(row),
                row.get(RAW_STATE),
                requireColumn(row.get(PAYLOAD_DIGEST), "payload_digest", "回调收件", receiptId),
                requireColumn(MoneyValues.instant(row.get(RECEIVED_AT)), "received_at", "回调收件", receiptId),
                dispositionOf(requireColumn(row.get(PROCESS_STATE), "process_state", "回调收件", receiptId)),
                row.get(NOTE),
                MoneyValues.instant(row.get(PROCESSED_AT)));
    }

    private static Money amountOf(Record row) {
        Long minor = row.get(AMOUNT_MINOR);
        String currency = row.get(CURRENCY);
        return minor == null || currency == null ? null : Money.ofMinor(minor, currency);
    }

    /** process_state 列与领域 Disposition 的双向映射；PENDING 落库为 RECEIVED。 */
    private static String processState(CallbackInbox.Disposition disposition) {
        return switch (disposition) {
            case PENDING -> "RECEIVED";
            case ACCEPTED -> "APPLIED";
            case REPLAYED -> "DUPLICATE";
            case REJECTED -> "REJECTED";
            case COMPENSATED -> "MANUAL";
        };
    }

    private static CallbackInbox.Disposition dispositionOf(String processState) {
        return switch (processState) {
            case "RECEIVED" -> CallbackInbox.Disposition.PENDING;
            case "APPLIED" -> CallbackInbox.Disposition.ACCEPTED;
            case "DUPLICATE" -> CallbackInbox.Disposition.REPLAYED;
            case "REJECTED" -> CallbackInbox.Disposition.REJECTED;
            case "MANUAL" -> CallbackInbox.Disposition.COMPENSATED;
            default -> throw ErrorCode.INTERNAL_ERROR.of("回调收件存在未知处理状态: " + processState);
        };
    }

    private static String outTradeNoOf(CallbackInbox inbox) {
        return inbox.paymentOrderId() == null ? null : inbox.paymentOrderId().value();
    }

    private static String requireDigest(CallbackInbox inbox) {
        if (inbox.payloadDigest() == null || inbox.payloadDigest().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("回调收件缺少报文摘要，无法判重: " + inbox.receiptId());
        }
        return inbox.payloadDigest();
    }

    /** 摘要密文：AAD 绑收件 ID，密文搬去别的行解不开；明文摘要本身经 payload_digest 列做等值查找。 */
    private byte[] sealDigest(CallbackInbox inbox) {
        return cipher.encrypt("digest:" + requireDigest(inbox), aad(inbox.receiptId()));
    }

    private static String aad(PublicId receiptId) {
        return "money:callback-inbox:" + receiptId.value() + ":raw";
    }
}
