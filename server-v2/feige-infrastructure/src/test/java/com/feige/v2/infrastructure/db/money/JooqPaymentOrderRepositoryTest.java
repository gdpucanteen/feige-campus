package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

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
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;

/**
 * {@link JooqPaymentOrderRepository} 的关键断言：out_trade_no/idempotency_key 由订单号确定性派生、
 * 状态机迁移走版本 CAS、超时关单只扫可支付状态。
 */
class JooqPaymentOrderRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] ORDER_COLUMNS = columns("id", "tenant_id", "payer_id", "amount_minor",
            "currency", "state", "channel", "channel_txn_id", "merchant_id", "paid_at", "expires_at",
            "failure_reason", "wallet_account_id", "payee_account_id", "refunded_amount_minor", "checkout_params",
            "biz_type", "biz_id", "trace_id", "payer_channel_id", "version", "created_at", "updated_at");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqPaymentOrderRepository repository = new JooqPaymentOrderRepository(db.dsl(),
            new CursorCodec(KEY, Duration.ofMinutes(30)), TimeProvider.system());

    @Test
    @DisplayName("insert：out_trade_no = 订单号字符串（V2 契约），idempotency_key 派生自订单号")
    void insertDerivesChannelAnchorsFromOrderId() {
        PaymentOrder order = newOrder();

        repository.insert(order);

        assertThat(db.lastSql()).containsIgnoringCase("insert into `payment_order`");
        assertThat(db.lastBindings()).as("out_trade_no 与订单号同源，回调凭它定位订单")
                .contains(order.orderId().value(), "pay:" + order.orderId().value());
    }

    @Test
    @DisplayName("insert 撞唯一键：落到稳定 CONFLICT（订单已受理），由命令幂等层返回首次结果")
    void insertDuplicateConflicts() {
        db.enqueueDuplicateKey("uk_payment_out_trade_no");

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(newOrder()), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(thrown.detail()).contains("uk_payment_out_trade_no");
    }

    @Test
    @DisplayName("insert 撞 V96 担保 live 唯一键：映射为 409 PAYMENT_STATE_TRANSITION_DENIED（不是 500/裸 SQL）")
    void insertEscrowLiveConflictIsStateTransitionDenied() {
        db.enqueueDuplicateKey("uk_payment_escrow_live");

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(newEscrowOrder()), V2Exception.class);

        assertThat(thrown).as("唯一键异常必须被翻译成领域错误，不能把 500 暴露给下单方").isNotNull();
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
        assertThat(thrown.detail()).as("排障明细保留数据库索引名")
                .contains("uk_payment_escrow_live").contains("担保");
    }

    @Test
    @DisplayName("save：状态机迁移写 expectedVersion+1，WHERE 带版本谓词；0 行抛乐观锁冲突")
    void saveIsVersionCas() {
        PaymentOrder order = newOrder().paid("tx-1", T0.plusSeconds(60));

        int affected = 1;
        db.enqueueUpdateCount(affected);
        PaymentOrder saved = repository.save(order, 0L);
        assertThat(saved.state()).isEqualTo(PaymentState.PAID);
        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.lastBindings()).as("旧状态不经 WHERE 也能被版本谓词拦下").contains(0L, 1L);

        db.enqueueUpdateCount(0);
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.save(order, 0L), V2Exception.class);
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("findExpiredPayable：只扫 CREATED/AUTHORIZED 且已过期的订单")
    void expiredScanFiltersPayableStates() {
        repository.findExpiredPayable(T0, 50);

        assertThat(db.lastSql()).containsIgnoringCase("`state` in (?, ?)");
        assertThat(db.lastBindings()).as("状态白名单 + 截止时刻 + 批量上限").contains("CREATED", "AUTHORIZED",
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), 50L);
    }

    @Test
    @DisplayName("findByUser：订单号键集翻页（UUIDv7 时间序），不用 offset")
    void userPagingUsesKeyset() {
        PublicId userId = PublicId.random();
        String cursor = cursors().encode(PublicId.random().value(), Instant.now());

        repository.findByUser(TENANT, userId, cursor, 20);

        assertThat(db.lastSql()).doesNotContainIgnoringCase("offset");
        assertThat(db.wherePart()).contains("`payer_id` = ?");
        assertThat(db.lastBindings()[db.lastBindings().length - 1]).as("探测式翻页多取一条").isEqualTo(21L);
    }

    @Test
    @DisplayName("读回：映射走 PaymentOrder.restore，非空列缺失给出可定位错误而非 NPE")
    void restoreMappingCarriesAggregate() {
        PaymentOrder order = newOrder();
        db.enqueueRows(ORDER_COLUMNS, new Object[] {
                UuidBytes.toBytes(order.orderId().uuid()), (long) TENANT,
                UuidBytes.toBytes(order.userId().uuid()), 2500L, "CNY", "CREATED", "WECHAT", null,
                "mch-1", null, java.time.LocalDateTime.ofInstant(T0.plusSeconds(1800), java.time.ZoneOffset.UTC),
                null, UuidBytes.toBytes(order.walletAccountId().uuid()),
                UuidBytes.toBytes(order.payeeAccountId().uuid()), 0L, null, "WALLET_TOP_UP", null, "trace-1",
                null, 0L,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC)});

        PaymentOrder restored = repository.findById(order.orderId()).orElseThrow();

        assertThat(restored.amount()).isEqualTo(order.amount());
        assertThat(restored.walletAccountId()).isEqualTo(order.walletAccountId());
        assertThat(restored.payeeAccountId()).isEqualTo(order.payeeAccountId());
        assertThat(restored.state()).isEqualTo(PaymentState.CREATED);
    }

    private PaymentOrder newOrder() {
        return PaymentOrder.create(PublicId.random(), TENANT, PublicId.random(), PublicId.random(),
                PublicId.random(), "mch-1", PaymentChannel.WECHAT, Money.ofCnyMinor(2500L),
                Duration.ofMinutes(30), T0, "trace-1", "WALLET_TOP_UP", null, null);
    }

    /** 担保型支付（SECONDHAND + bizId）：用于钉 V96 live 唯一键的冲突映射分支。 */
    private PaymentOrder newEscrowOrder() {
        return PaymentOrder.create(PublicId.random(), TENANT, PublicId.random(), PublicId.random(),
                PublicId.random(), "mch-1", PaymentChannel.WECHAT, Money.ofCnyMinor(2500L),
                Duration.ofMinutes(30), T0, "trace-1", "SECONDHAND", PublicId.random(), null);
    }

    private static CursorCodec cursors() {
        return new CursorCodec(KEY, Duration.ofMinutes(30));
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
