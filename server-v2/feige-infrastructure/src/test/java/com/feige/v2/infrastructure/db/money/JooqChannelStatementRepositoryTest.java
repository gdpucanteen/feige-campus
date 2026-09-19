package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.ReconciliationPort;

/**
 * {@link JooqChannelStatementRepository} 的关键断言：账单行按 (channel, merchant, statement_date)
 * 过滤、out_trade_no 还原订单号、游标键集翻页不使用 offset。
 */
class JooqChannelStatementRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDate DATE = LocalDate.of(2026, 9, 18);
    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] COLUMNS = columns("channel", "merchant_id", "statement_date", "out_trade_no",
            "channel_txn_id", "amount_minor", "currency", "paid", "channel_notified_at");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqChannelStatementRepository repository = new JooqChannelStatementRepository(db.dsl(),
            new CursorCodec(KEY_32, Duration.ofMinutes(30)), () -> NOW);

    @Test
    @DisplayName("statement：谓词落在渠道/商户/账单日三列，limit 取 pageSize+1 探测")
    void statementFiltersByChannelMerchantDate() {
        PublicId orderId = PublicId.random();
        String cursor = new CursorCodec(KEY_32, Duration.ofMinutes(30)).encode(orderId.value(), NOW);

        repository.statement(PaymentChannel.WECHAT, "mch-1", DATE, cursor, 100);

        assertThat(db.wherePart()).contains("`merchant_id` = ?", "`statement_date` = ?", "`out_trade_no` > ?");
        assertThat(db.lastBindings()).contains(orderId.value(), 101L);
    }

    @Test
    @DisplayName("findLine：按 out_trade_no = 订单号字符串定位（V2 契约），行还原为中立事实")
    void findLineMapsByOutTradeNo() {
        PublicId orderId = PublicId.random();
        db.enqueueRows(COLUMNS, new Object[] {"WECHAT", "mch-1", DATE, orderId.value(), "wx-tx-9", 2500L, "CNY",
                true, java.time.LocalDateTime.ofInstant(NOW, java.time.ZoneOffset.UTC)});

        var line = repository.findLine(PaymentChannel.WECHAT, "mch-1", DATE, orderId).orElseThrow();

        assertThat(line.paymentOrderId()).isEqualTo(orderId);
        assertThat(line.channelTransactionId()).isEqualTo("wx-tx-9");
        assertThat(line.billedAmount()).isEqualTo(Money.ofCnyMinor(2500L));
        assertThat(line.paid()).isTrue();
        assertThat(db.lastBindings()).contains(orderId.value());
    }

    @Test
    @DisplayName("没有订单号的 findLine 明确返回空：uk 第三列是 out_trade_no，拒绝猜测")
    void findLineWithoutOrderIdIsEmpty() {
        assertThat(repository.findLine(PaymentChannel.WECHAT, "mch-1", DATE, null)).isEmpty();
        assertThat(db.executed()).as("不产生任何查询").isEmpty();
    }

    @Test
    @DisplayName("商户号是定位条件：缺失直接 400，不做全账单扫描")
    void merchantIsRequired() {
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.statement(PaymentChannel.WECHAT, " ", DATE, null, 10), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
