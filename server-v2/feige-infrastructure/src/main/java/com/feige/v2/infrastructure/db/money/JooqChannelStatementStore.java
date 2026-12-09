package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.port.ChannelStatementStore;
import com.feige.v2.money.port.ReconciliationPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code channel_statement_row} 的导入写半区（{@link ChannelStatementStore} 的 jOOQ 实现）。
 *
 * <p>幂等导入语义：INSERT 命中 {@code uk_statement_row (channel, statement_date, out_trade_no)}
 * 后回读已存在的行——<b>金额/状态/渠道交易号完全一致</b>视为重复导入（跳过，导入结果一致）；
 * 不一致说明同一笔交易的账单内容变了（渠道冲正/我方数据被改），必须 CONFLICT 转人工，
 * 绝不覆盖——对账的可复核性建立在"导入后的账单行不可变"上。
 */
public final class JooqChannelStatementStore implements ChannelStatementStore {

    private static final Table<?> ROW = table(name("channel_statement_row"));

    private static final Field<byte[]> ID = field(name("channel_statement_row", "id"), byte[].class);
    private static final Field<String> CHANNEL = field(name("channel_statement_row", "channel"), String.class);
    private static final Field<LocalDate> STATEMENT_DATE =
            field(name("channel_statement_row", "statement_date"), LocalDate.class);
    private static final Field<String> OUT_TRADE_NO =
            field(name("channel_statement_row", "out_trade_no"), String.class);
    private static final Field<String> CHANNEL_TXN_ID =
            field(name("channel_statement_row", "channel_txn_id"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("channel_statement_row", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("channel_statement_row", "currency"), String.class);
    private static final Field<String> MERCHANT = field(name("channel_statement_row", "merchant_id"), String.class);
    private static final Field<Boolean> PAID = field(name("channel_statement_row", "paid"), boolean.class);
    private static final Field<java.time.LocalDateTime> CHANNEL_NOTIFIED_AT =
            field(name("channel_statement_row", "channel_notified_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> IMPORTED_AT =
            field(name("channel_statement_row", "imported_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {CHANNEL, MERCHANT, STATEMENT_DATE, OUT_TRADE_NO, CHANNEL_TXN_ID,
            AMOUNT_MINOR, CURRENCY, PAID, CHANNEL_NOTIFIED_AT};

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqChannelStatementStore(DSLContext dsl) {
        this(dsl, TimeProvider.system());
    }

    public JooqChannelStatementStore(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public void upsertAll(List<ReconciliationPort.ChannelStatementLine> lines) {
        Objects.requireNonNull(lines, "lines");
        for (ReconciliationPort.ChannelStatementLine line : lines) {
            insertOne(line);
        }
    }

    private void insertOne(ReconciliationPort.ChannelStatementLine line) {
        try {
            dsl.insertInto(ROW)
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(CHANNEL, line.channel().name())
                    .set(MERCHANT, line.merchantId())
                    .set(STATEMENT_DATE, line.statementDate())
                    .set(OUT_TRADE_NO, outTradeNoOf(line))
                    .set(CHANNEL_TXN_ID, channelTransactionValue(line))
                    .set(AMOUNT_MINOR, line.billedAmount().minor())
                    .set(CURRENCY, line.billedAmount().currency())
                    .set(PAID, line.paid())
                    .set(IMPORTED_AT, utc(time.now()))
                    .set(CHANNEL_NOTIFIED_AT, line.channelNotifiedAt() == null ? null
                            : utc(line.channelNotifiedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            requireSameFact(line);
        }
    }

    /** 同键不同内容 = 账单被改写：这是对账意义上最危险的静默差异，必须显式失败。 */
    private void requireSameFact(ReconciliationPort.ChannelStatementLine line) {
        Record existing = dsl.select(COLUMNS).from(ROW)
                .where(CHANNEL.eq(line.channel().name()))
                .and(MERCHANT.eq(line.merchantId()))
                .and(STATEMENT_DATE.eq(line.statementDate()))
                .and(OUT_TRADE_NO.eq(outTradeNoOf(line)))
                .limit(1)
                .fetchOne();
        if (existing == null) {
            // 判重时撞键、回读时没有：唯一键列不一致（时区/编码）或行刚被清理，宁可失败也不猜。
            throw ErrorCode.CONFLICT.of("账单行 " + line.channel() + "/" + line.statementDate() + "/"
                    + outTradeNoOf(line) + " 撞键后无法回读");
        }
        boolean same = Objects.equals(MoneyValues.requireColumn(existing.get(AMOUNT_MINOR), "amount_minor",
                "渠道账单行", outTradeNoOf(line)), line.billedAmount().minor())
                && Objects.equals(existing.get(CURRENCY), line.billedAmount().currency())
                && Objects.equals(existing.get(CHANNEL_TXN_ID), channelTransactionValue(line))
                && Boolean.TRUE.equals(existing.get(PAID)) == line.paid();
        if (!same) {
            throw ErrorCode.CONFLICT.of("账单行 " + outTradeNoOf(line) + " 已存在且内容不一致（金额/状态/交易号），"
                    + "禁止覆盖导入，需人工核对渠道冲正");
        }
    }

    private static String channelTransactionValue(ReconciliationPort.ChannelStatementLine line) {
        String value = line.channelTransactionId();
        if (value != null && value.length() > 128) {
            throw ErrorCode.VALIDATION_FAILED.of("账单渠道交易号长度超限");
        }
        return value == null ? "" : value;
    }

    private static String outTradeNoOf(ReconciliationPort.ChannelStatementLine line) {
        if (line.paymentOrderId() != null) {
            return line.paymentOrderId().value();
        }
        if (line.channelTransactionId() != null && !line.channelTransactionId().isBlank()) {
            String transactionId = line.channelTransactionId();
            if (transactionId.length() <= 64) return transactionId;
            return java.util.UUID.nameUUIDFromBytes(transactionId.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .toString();
        }
        throw ErrorCode.VALIDATION_FAILED.of("账单行（渠道 " + line.channel() + "，账单日 " + line.statementDate()
                + "）既无订单号也无渠道交易号，无法落库");
    }
}
