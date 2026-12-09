package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.decodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.encodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.pageOf;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.ReconciliationPort;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code channel_statement_row} 的 jOOQ 读取（{@link ReconciliationPort} 的本地侧实现）。
 *
 * <p>端口契约：对账只读<b>已导入</b>的账单，绝不在对账过程中现场调渠道 API——账单必须可重放，
 * 差异才可复核。导入侧（IMPORT_CHANNEL_STATEMENT 任务）用
 * {@code uk_statement_row (channel, statement_date, out_trade_no)} 保证同一天同一商户
 * 重复导入结果一致；本类不提供写路径，导入走独立任务。
 *
 * <p>定位规则与支付侧一致（V2 契约）：{@code out_trade_no} 就是本地支付订单号字符串，
 * 因此账单行可以直接还原 {@code paymentOrderId}；非订单号形态的历史行保留
 * {@code channelTransactionId} 定位能力。
 */
public final class JooqChannelStatementRepository implements ReconciliationPort {

    private static final Table<?> ROW = table(name("channel_statement_row"));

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

    private static final Field<?>[] COLUMNS = {CHANNEL, MERCHANT, STATEMENT_DATE, OUT_TRADE_NO, CHANNEL_TXN_ID,
            AMOUNT_MINOR, CURRENCY, PAID, CHANNEL_NOTIFIED_AT};

    private final DSLContext dsl;
    private final CursorCodec cursors;
    private final TimeProvider time;

    public JooqChannelStatementRepository(DSLContext dsl, CursorCodec cursors, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cursors = Objects.requireNonNull(cursors, "cursors");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public CursorPage<ChannelStatementLine> statement(PaymentChannel channel, String merchantId,
                                                      LocalDate statementDate, String cursor, int pageSize) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(statementDate, "statementDate");
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        Condition condition = CHANNEL.eq(channel.name())
                .and(MERCHANT.eq(requireMerchant(merchantId)))
                .and(STATEMENT_DATE.eq(statementDate));
        if (cursor != null && !cursor.isBlank()) {
            String outTradeNo = decodeCursor(cursors, cursor, time.now());
            condition = condition.and(OUT_TRADE_NO.gt(outTradeNo));
        }
        List<ChannelStatementLine> fetched = dsl.select(COLUMNS).from(ROW)
                .where(condition)
                .orderBy(OUT_TRADE_NO)
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize, line -> encodeCursor(cursors, line.paymentOrderId() == null
                ? line.channelTransactionId() : line.paymentOrderId().value(), time.now()));
    }

    @Override
    public Optional<ChannelStatementLine> findLine(PaymentChannel channel, String merchantId,
                                                   LocalDate statementDate, PublicId paymentOrderId) {
        Objects.requireNonNull(channel, "channel");
        if (paymentOrderId == null) {
            // 只有订单号才能唯一定位账单行（uk 的第三列是 out_trade_no）；没有订单号的查询
            // 应走 statement 分页，这里明确拒绝猜测。
            return Optional.empty();
        }
        Condition condition = CHANNEL.eq(channel.name())
                .and(MERCHANT.eq(requireMerchant(merchantId)))
                .and(OUT_TRADE_NO.eq(paymentOrderId.value()));
        if (statementDate != null) {
            condition = condition.and(STATEMENT_DATE.eq(statementDate));
        }
        return dsl.select(COLUMNS).from(ROW)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public boolean statementImported(PaymentChannel channel, String merchantId, LocalDate statementDate) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(statementDate, "statementDate");
        return dsl.fetchExists(dsl.selectOne().from(ROW)
                .where(CHANNEL.eq(channel.name()))
                .and(MERCHANT.eq(requireMerchant(merchantId)))
                .and(STATEMENT_DATE.eq(statementDate)));
    }

    @Override
    public boolean statementImported(long tenantId, PaymentChannel channel, String merchantId,
            LocalDate statementDate) {
        if (statementImported(channel, merchantId, statementDate)) return true;
        return Boolean.TRUE.equals(dsl.fetchSingle("""
                SELECT EXISTS (SELECT 1 FROM merchant_statement_snapshot
                    WHERE tenant_id=? AND channel=? AND merchant_id=? AND statement_date=? AND accepted_once=1)
                """, tenantId, channel.name(), merchantId, statementDate).get(0, Boolean.class));
    }

    private ChannelStatementLine map(Record row) {
        String channel = requireColumn(row.get(CHANNEL), "channel", "渠道账单行", null);
        String outTradeNo = requireColumn(row.get(OUT_TRADE_NO), "out_trade_no", "渠道账单行", null);
        String currency = requireColumn(row.get(CURRENCY), "currency", "渠道账单行", outTradeNo);
        LocalDate statementDate = requireColumn(row.get(STATEMENT_DATE), "statement_date", "渠道账单行",
                outTradeNo);
        // V2 契约：out_trade_no 即本地订单号字符串；非订单号形态的行保留渠道交易号定位。
        PublicId orderId = PublicId.isValid(outTradeNo) ? PublicId.parse(outTradeNo) : null;
        String channelTransactionId = row.get(CHANNEL_TXN_ID);
        return new ChannelStatementLine(PaymentChannel.valueOf(channel),
                row.get(MERCHANT),
                statementDate,
                orderId,
                channelTransactionId == null || channelTransactionId.isEmpty() ? null : channelTransactionId,
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "渠道账单行", outTradeNo),
                        currency),
                Boolean.TRUE.equals(row.get(PAID)),
                MoneyValues.instant(row.get(CHANNEL_NOTIFIED_AT)));
    }

    private static String requireMerchant(String merchantId) {
        if (merchantId == null || merchantId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("账单读取必须指定商户号");
        }
        return merchantId;
    }
}
