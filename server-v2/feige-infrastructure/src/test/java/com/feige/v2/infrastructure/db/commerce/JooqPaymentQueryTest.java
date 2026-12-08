package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqPaymentQuery} 的口径断言：只有渠道侧已成功的支付才算事实；
 * 付款账户走 USER_WALLET 唯一键、担保持有走租户的 PLATFORM_ESCROW，缺一即拒绝。
 */
class JooqPaymentQueryTest {

    private static final Field<?>[] PAYMENT_ROW = {
            field(name("id"), byte[].class),
            field(name("tenant_id"), Long.class),
            field(name("business_id"), byte[].class),
            field(name("biz_type"), String.class),
            field(name("amount_minor"), Long.class),
            field(name("currency"), String.class),
            field(name("state"), String.class),
            field(name("payer_id"), byte[].class),
            field(name("channel_txn_id"), String.class),
            field(name("paid_at"), LocalDateTime.class)};
    private static final Field<byte[]> ACCOUNT_ID = field(name("id"), byte[].class);

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqPaymentQuery query = new JooqPaymentQuery(db.dsl());

    @Test
    void liveSecondhandPaymentQueryScopesTenantBusinessAndNonFinalStates() {
        PublicId orderId = PublicId.random();
        db.enqueueRows(new Field<?>[] {field(name("exists"), Boolean.class)}, new Object[] {true});

        assertThat(query.hasLiveSecondhandPayment(1001L, orderId)).isTrue();
        assertThat(db.lastSql()).contains("payment_order", "biz_type", "biz_id", "state");
        assertThat(Arrays.asList(db.lastBindings())).contains(1001L, "SECONDHAND", "CREATED",
                "AUTHORIZED", "PAID", "REFUNDED_PARTIAL");
        assertThat(Arrays.asList(db.lastBindings())).anyMatch(value -> value instanceof byte[] bytes
                && Arrays.equals(bytes, UuidBytes.toBytes(orderId.uuid())));
    }

    @Test
    @DisplayName("findPayment：PAID 行 + 两个账户查询拼出完整事实（金额/双方账户/到账时刻/渠道流水）")
    void findPaymentAssemblesFactsFromThreeStatements() {
        PublicId paymentId = PublicId.random();
        PublicId orderId = PublicId.random();
        PublicId payerId = PublicId.random();
        PublicId walletId = PublicId.random();
        PublicId escrowId = PublicId.random();
        db.enqueueRows(PAYMENT_ROW, paymentRow(paymentId, orderId, payerId, "PAID"));
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID}, new Object[] {UuidBytes.toBytes(walletId.uuid())});
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID}, new Object[] {UuidBytes.toBytes(escrowId.uuid())});

        Optional<PaymentQueryPort.PaymentFacts> facts = query.findPayment(paymentId);

        assertThat(facts).isPresent();
        assertThat(facts.get().orderId()).isEqualTo(orderId);
        assertThat(facts.get().tenantId()).isEqualTo(1001L);
        assertThat(facts.get().paidAmount()).isEqualTo(Money.ofCnyMinor(5000));
        assertThat(facts.get().payerAccountId()).isEqualTo(walletId);
        assertThat(facts.get().holdingAccountId()).isEqualTo(escrowId);
        assertThat(facts.get().succeededAt()).isEqualTo(T0);
        assertThat(facts.get().channelReference()).isEqualTo("wx-txn-1");
        assertThat(facts.get().bizType()).as("事件消费路由依赖 biz_type 随事实下发").isEqualTo(PaymentBizType.SECONDHAND);
        // 钱包账户按 (kind, owner, currency) 唯一键取，担保池按租户取。
        assertThat(db.executed().get(1).wherePart()).contains("`kind` = ?").contains("`owner_id` = ?")
                .contains("`currency` = ?");
        assertThat(db.executed().get(2).wherePart()).contains("`kind` = ?").contains("`tenant_id` = ?");
        assertThat(Arrays.asList(db.executed().get(2).bindings())).contains("PLATFORM_ESCROW", 1001L);
    }

    @Test
    @DisplayName("未到账的支付（CREATED/AUTHORIZED）不是事实：返回空且不再查账户")
    void unpaidPaymentsAreNotFacts() {
        PublicId paymentId = PublicId.random();
        db.enqueueRows(PAYMENT_ROW, paymentRow(paymentId, PublicId.random(), PublicId.random(), "CREATED"));

        assertThat(query.findPayment(paymentId)).isEmpty();
        assertThat(db.statementCount()).as("未成功的支付不得触发账户查询").isEqualTo(1);
    }

    @Test
    @DisplayName("查无此支付返回空（伪造的支付通知拿不到事实）")
    void unknownPaymentIsEmpty() {
        db.enqueueEmptySelect();

        assertThat(query.findPayment(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("付款人没有钱包账户：RESOURCE_NOT_FOUND，绝不静默编造账户")
    void missingWalletAccountIsRejected() {
        PublicId paymentId = PublicId.random();
        db.enqueueRows(PAYMENT_ROW, paymentRow(paymentId, PublicId.random(), PublicId.random(), "PAID"));
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID});

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, "USER_WALLET", () -> query.findPayment(paymentId));
    }

    @Test
    @DisplayName("settlementAccountOf：CNY 钱包唯一键查询；缺账户抛 RESOURCE_NOT_FOUND")
    void settlementAccountLookup() {
        PublicId userId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID}, new Object[] {UuidBytes.toBytes(accountId.uuid())});

        assertThat(query.settlementAccountOf(1001L, userId)).isEqualTo(accountId);

        assertThat(db.wherePart()).contains("`kind` = ?").contains("`owner_id` = ?").contains("`currency` = ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("USER_WALLET", "CNY");

        db.enqueueRows(new Field<?>[] {ACCOUNT_ID});
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, "USER_WALLET", () -> query.settlementAccountOf(1001L, userId));
    }

    @Test
    @DisplayName("ensureSettlementAccount：RIDER_EARNING 缺失即开户，列值与 JooqLedgerRepository 同口径")
    void ensureRiderEarningAccountOpensWhenMissing() {
        PublicId userId = PublicId.random();
        db.enqueueEmptySelect();

        PublicId opened = query.ensureSettlementAccount(1001L, userId,
                PaymentQueryPort.SettlementPurpose.RIDER_EARNING, "CNY");

        assertThat(opened).isNotNull();
        // 先探测后插入：恰好两条语句，第二条才是 INSERT。
        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(1).normalised()).startsWith("insert into `ledger_account`");
        assertThat(Arrays.asList(db.lastBindings())).contains(1001L, "RIDER_EARNING", "CNY", 0L, 0L, 0L, false,
                "LIABILITY");
        assertThat(db.lastBindings()).as("opened_at 必须是 DATETIME(6) 而不是 null").anyMatch(
                binding -> binding instanceof LocalDateTime);
        assertThat(db.lastBindings()).as("开户id 与 owner 都以 BINARY(16) 落库").filteredOn(
                binding -> binding instanceof byte[]).hasSize(2);
    }

    @Test
    @DisplayName("ensureSettlementAccount：已存在则原样返回，绝不再插一行")
    void ensureExistingAccountIsReturnedAsIs() {
        PublicId userId = PublicId.random();
        PublicId accountId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID}, new Object[] {UuidBytes.toBytes(accountId.uuid())});

        assertThat(query.ensureSettlementAccount(1001L, userId,
                PaymentQueryPort.SettlementPurpose.RIDER_EARNING, "CNY")).isEqualTo(accountId);

        assertThat(db.statementCount()).as("命中唯一键即返回，不得追加开户").isEqualTo(1);
    }

    @Test
    @DisplayName("ensureSettlementAccount：WALLET 用途落 USER_WALLET 科目（卖家放款/退款与骑手收益分账）")
    void ensureWalletAccountUsesWalletKind() {
        PublicId userId = PublicId.random();
        db.enqueueEmptySelect();

        query.ensureSettlementAccount(1001L, userId, PaymentQueryPort.SettlementPurpose.WALLET, "CNY");

        assertThat(Arrays.asList(db.lastBindings())).contains("USER_WALLET", "LIABILITY");
    }

    @Test
    @DisplayName("ensureSettlementAccount：唯一键冲突（并发双开）后加锁回读既有行，不误报冲突")
    void duplicateKeyFallsBackToLockingReRead() {
        PublicId userId = PublicId.random();
        PublicId racer = PublicId.random();
        db.enqueueEmptySelect();
        db.enqueueDuplicateKey("uk_ledger_account");
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID}, new Object[] {UuidBytes.toBytes(racer.uuid())});

        assertThat(query.ensureSettlementAccount(1001L, userId,
                PaymentQueryPort.SettlementPurpose.RIDER_EARNING, "CNY")).isEqualTo(racer);

        assertThat(db.lastSql()).as("冲突后必须加锁回读：RR 读视图看不到对方刚提交的行").contains("for update");
    }

    @Test
    @DisplayName("ensureSettlementAccount：同一 (kind, owner, currency) 出现多行按缺账户拒绝，绝不猜一行")
    void duplicateRowsAreRejected() {
        PublicId userId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID},
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid())},
                new Object[] {UuidBytes.toBytes(PublicId.random().uuid())});

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, "多笔",
                () -> query.ensureSettlementAccount(1001L, userId,
                        PaymentQueryPort.SettlementPurpose.RIDER_EARNING, "CNY"));
    }

    private static Object[] paymentRow(PublicId paymentId, PublicId orderId, PublicId payerId, String state) {
        return new Object[] {UuidBytes.toBytes(paymentId.uuid()), 1001L, UuidBytes.toBytes(orderId.uuid()),
                PaymentBizType.SECONDHAND.name(), 5000L, "CNY", state, UuidBytes.toBytes(payerId.uuid()),
                "wx-txn-1", "CREATED".equals(state) ? null : LocalDateTime.ofInstant(T0, ZoneOffset.UTC)};
    }
}
