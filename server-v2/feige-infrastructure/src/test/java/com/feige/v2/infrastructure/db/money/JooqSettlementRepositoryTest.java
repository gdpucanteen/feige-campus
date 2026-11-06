package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.settlement.SettlementRecord;

/**
 * {@link JooqSettlementRepository} 的关键断言：两条唯一键（业务事实 / 订单+结算类型）
 * 都映射为 SETTLEMENT_ALREADY_DONE，状态迁移走版本 CAS。
 */
class JooqSettlementRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    // 与 JooqSettlementRepository.COLUMNS 同序（LED-02：SELECT 扩 channel_ref/channel_accepted_at 两列，
    // RecordingDatabase 按位置取值，夹具必须随列清单同步）。
    private static final Field<?>[] COLUMNS = columns("id", "tenant_id", "business_event_id", "kind", "unique_suffix",
            "aggregate_type", "aggregate_id", "payer_account_id", "payee_account_id", "amount_minor", "currency",
            "state", "operator_id", "trace_id", "requested_at", "applied_at", "failure_reason",
            "channel_ref", "channel_accepted_at", "version");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final CursorCodec cursors = new CursorCodec(
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), Duration.ofMinutes(30));
    private final JooqSettlementRepository repository =
            new JooqSettlementRepository(db.dsl(), cursors, () -> T0);

    @Test
    @DisplayName("insert：businessEventId 落列，两条唯一键的冲突都映射为 SETTLEMENT_ALREADY_DONE")
    void insertDuplicateMapsToSettlementAlreadyDone() {
        SettlementRecord record = newRecord();
        db.enqueueDuplicateKey("uk_settlement_event");

        V2Exception byEvent = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(record), V2Exception.class);
        assertThat(byEvent.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_ALREADY_DONE);

        db.enqueueDuplicateKey("uk_settlement_scope");
        V2Exception byUniqueKey = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(record), V2Exception.class);
        assertThat(byUniqueKey.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_ALREADY_DONE);
    }

    @Test
    @DisplayName("save：PENDING→SETTLED 写 applied_at 与 expectedVersion+1，CAS 0 行抛乐观锁冲突")
    void saveIsVersionCas() {
        SettlementRecord settled = newRecord().settled(T0.plusSeconds(30));

        db.enqueueUpdateCount(1);
        SettlementRecord saved = repository.save(settled, 0L);

        assertThat(saved.state()).isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.lastBindings()).contains(0L, 1L);

        db.enqueueUpdateCount(0);
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.save(settled, 0L), V2Exception.class);
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("findByUniqueKey：谓词落在 (tenant_id, aggregate_id, kind, unique_suffix) 四列上")
    void uniqueKeyLookupPredicate() {
        PublicId orderId = PublicId.random();

        repository.findByUniqueKey(TENANT, orderId, SettlementCommand.SettlementKind.ESCROW_RELEASE,
                SettlementCommand.SettlementKind.ESCROW_RELEASE.idempotencySuffix());

        assertThat(db.wherePart()).contains("`aggregate_id` = ?", "`kind` = ?", "`unique_suffix` = ?");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(orderId.uuid()), "ESCROW_RELEASE",
                "ESCROW_RELEASE");
    }

    @Test
    @DisplayName("退款按工单粒度查重：同一订单第二张退款工单的 suffix 不同，查到的是各自的行")
    void refundLookupUsesTicketScopedSuffix() {
        PublicId orderId = PublicId.random();

        repository.findByUniqueKey(TENANT, orderId, SettlementCommand.SettlementKind.ESCROW_REFUND,
                orderId + ":ESCROW_REFUND:ticket-2");

        assertThat(db.wherePart()).contains("`kind` = ?", "`unique_suffix` = ?");
        assertThat(db.lastBindings()).contains("ESCROW_REFUND", orderId + ":ESCROW_REFUND:ticket-2");
    }

    @Test
    @DisplayName("读回：kind/state/金额完整还原，SETTLED 态带 settledAt")
    void restoreCarriesRecord() {
        PublicId settlementId = PublicId.random();
        PublicId orderId = PublicId.random();
        db.enqueueRows(COLUMNS, new Object[] {UuidBytes.toBytes(settlementId.uuid()), (long) TENANT,
                "order:" + orderId + ":ESCROW_RELEASE", "ESCROW_RELEASE", "ESCROW_RELEASE", "secondhand_order",
                UuidBytes.toBytes(orderId.uuid()), null, UuidBytes.toBytes(PublicId.random().uuid()),
                2500L, "CNY", "SETTLED", null, "trace-s",
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(30), java.time.ZoneOffset.UTC), "用户撤销",
                null, null, 1L});

        SettlementRecord restored = repository.findById(settlementId).orElseThrow();

        assertThat(restored.kind()).isEqualTo(SettlementCommand.SettlementKind.ESCROW_RELEASE);
        assertThat(restored.isSettled()).isTrue();
        assertThat(restored.amount()).isEqualTo(Money.ofCnyMinor(2500L));
        assertThat(restored.failureReason()).as("驳回/失败原因必须能从库里读回").isEqualTo("用户撤销");
        assertThat(restored.version()).isEqualTo(1L);
    }

    @Test
    @DisplayName("save：PENDING→FAILED 把 reason 写进 failure_reason（管理端队列与用户 reviewNote 的唯一来源）")
    void failedReasonIsPersisted() {
        SettlementRecord failed = newRecord().failed("余额不足，转人工", T0.plusSeconds(30));
        db.enqueueUpdateCount(1);

        repository.save(failed, 0L);

        assertThat(db.lastBindings()).contains("余额不足，转人工");
        assertThat(db.lastSql()).contains("`failure_reason`");
    }

    @Test
    @DisplayName("提现分页：租户 + 付款账户 + kind=WITHDRAWAL 三个谓词同进 WHERE，ID 倒序 + limit+1 探测")
    void withdrawalPagingIsTenantAndAccountScoped() {
        PublicId payer = PublicId.random();
        PublicId newest = PublicId.random();
        PublicId older = PublicId.random();
        PublicId oldest = PublicId.random();
        db.enqueueRows(COLUMNS, withdrawalRow(newest, payer), withdrawalRow(older, payer),
                withdrawalRow(oldest, payer));

        CursorPage<SettlementRecord> page = repository.findWithdrawalsByPayerAccount(TENANT, payer, null, 2);

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`payer_account_id` = ?", "`kind` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `settlement_record`.`id` desc");
        assertThat(db.lastBindings()).contains(TENANT, UuidBytes.toBytes(payer.uuid()), "WITHDRAWAL");
        assertThat(page.items()).extracting(SettlementRecord::settlementId).containsExactly(newest, older);
        assertThat(page.hasMore()).isTrue();
        assertThat(PublicId.parse(cursors.decode(page.nextCursor(), T0))).as("游标停在页内最后一条").isEqualTo(older);

        db.enqueueRows(COLUMNS, withdrawalRow(oldest, payer));
        CursorPage<SettlementRecord> next = repository.findWithdrawalsByPayerAccount(TENANT, payer,
                page.nextCursor(), 2);
        assertThat(db.wherePart()).contains("`id` < ?");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(older.uuid()));
        assertThat(next.hasMore()).isFalse();
        assertThat(next.nextCursor()).isNull();
    }

    @Test
    @DisplayName("提现分页不接受客户端自造游标：裸单号一律 400，翻页越界挡在签名这一关")
    void withdrawalPagingRejectsUnsignedCursor() {
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.findWithdrawalsByPayerAccount(TENANT, PublicId.random(),
                        PublicId.random().value(), 2),
                V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("提现状态筛选：状态进入数据库 WHERE，失败和红冲共用同一个游标分页")
    void withdrawalStatusIsFilteredBeforePaging() {
        PublicId payer = PublicId.random();
        db.enqueueRows(COLUMNS, withdrawalRow(PublicId.random(), payer));

        repository.findWithdrawalsByPayerAccount(TENANT, payer, null, 2,
                Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED));

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`payer_account_id` = ?", "`kind` = ?",
                "`state` in (?, ?)");
        assertThat(db.lastBindings()).contains(TENANT, UuidBytes.toBytes(payer.uuid()), "WITHDRAWAL",
                "FAILED", "REVERSED");
        assertThat(db.lastSql()).containsIgnoringCase("order by `settlement_record`.`id` desc");
    }

    private SettlementRecord newRecord() {
        PublicId settlementId = PublicId.random();
        PublicId orderId = PublicId.random();
        return SettlementRecord.request(new SettlementCommand("order:" + orderId + ":ESCROW_RELEASE",
                SettlementCommand.SettlementKind.ESCROW_RELEASE, orderId, "secondhand_order", TENANT,
                PublicId.random(), PublicId.random(), Money.ofCnyMinor(2500L), T0, "trace-s"), settlementId, null, T0);
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }

    /** 一行提现结算记录：列顺序与 {@link #COLUMNS} 一致（含 LED-02 扩的 channel 两列）。 */
    private static Object[] withdrawalRow(PublicId settlementId, PublicId payerAccountId) {
        java.time.LocalDateTime requestedAt = java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC);
        return new Object[] {UuidBytes.toBytes(settlementId.uuid()), TENANT,
                "withdrawal:" + settlementId + ":payout", "WITHDRAWAL", "WITHDRAWAL", "withdrawal",
                UuidBytes.toBytes(settlementId.uuid()), UuidBytes.toBytes(payerAccountId.uuid()), null,
                8800L, "CNY", "SETTLED", null, "trace-w", requestedAt, requestedAt, null,
                null, null, 1L};
    }
}
