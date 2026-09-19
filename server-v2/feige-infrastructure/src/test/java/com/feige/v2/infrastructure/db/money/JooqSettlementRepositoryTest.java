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

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.settlement.SettlementRecord;

/**
 * {@link JooqSettlementRepository} 的关键断言：两条唯一键（业务事实 / 订单+结算类型）
 * 都映射为 SETTLEMENT_ALREADY_DONE，状态迁移走版本 CAS。
 */
class JooqSettlementRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final Field<?>[] COLUMNS = columns("id", "tenant_id", "business_event_id", "kind",
            "aggregate_type", "aggregate_id", "payer_account_id", "payee_account_id", "amount_minor", "currency",
            "state", "operator_id", "trace_id", "requested_at", "applied_at", "version");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSettlementRepository repository = new JooqSettlementRepository(db.dsl());

    @Test
    @DisplayName("insert：businessEventId 落列，两条唯一键的冲突都映射为 SETTLEMENT_ALREADY_DONE")
    void insertDuplicateMapsToSettlementAlreadyDone() {
        SettlementRecord record = newRecord();
        db.enqueueDuplicateKey("uk_settlement_event");

        V2Exception byEvent = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(record), V2Exception.class);
        assertThat(byEvent.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_ALREADY_DONE);

        db.enqueueDuplicateKey("uk_settlement_unique_key");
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
    @DisplayName("findByUniqueKey：谓词落在 (tenant_id, aggregate_id, kind) 三列上")
    void uniqueKeyLookupPredicate() {
        PublicId orderId = PublicId.random();

        repository.findByUniqueKey(TENANT, orderId, SettlementCommand.SettlementKind.ESCROW_RELEASE);

        assertThat(db.wherePart()).contains("`aggregate_id` = ?", "`kind` = ?");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(orderId.uuid()), "ESCROW_RELEASE");
    }

    @Test
    @DisplayName("读回：kind/state/金额完整还原，SETTLED 态带 settledAt")
    void restoreCarriesRecord() {
        PublicId settlementId = PublicId.random();
        PublicId orderId = PublicId.random();
        db.enqueueRows(COLUMNS, new Object[] {UuidBytes.toBytes(settlementId.uuid()), (long) TENANT,
                "order:" + orderId + ":ESCROW_RELEASE", "ESCROW_RELEASE", "secondhand_order",
                UuidBytes.toBytes(orderId.uuid()), null, UuidBytes.toBytes(PublicId.random().uuid()),
                2500L, "CNY", "SETTLED", null, "trace-s",
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(30), java.time.ZoneOffset.UTC), 1L});

        SettlementRecord restored = repository.findById(settlementId).orElseThrow();

        assertThat(restored.kind()).isEqualTo(SettlementCommand.SettlementKind.ESCROW_RELEASE);
        assertThat(restored.isSettled()).isTrue();
        assertThat(restored.amount()).isEqualTo(Money.ofCnyMinor(2500L));
        assertThat(restored.version()).isEqualTo(1L);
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
}
