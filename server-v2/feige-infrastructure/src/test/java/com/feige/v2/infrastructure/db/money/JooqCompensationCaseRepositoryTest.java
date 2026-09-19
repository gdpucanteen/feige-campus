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
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.port.CompensationCaseRepository;

/**
 * {@link JooqCompensationCaseRepository} 的关键断言：dedupe_key 唯一键承担幂等开单、
 * 差异快照密文 AAD 绑工单行、裁决走版本 CAS。
 */
class JooqCompensationCaseRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] COLUMNS = columns("id", "tenant_id", "kind", "aggregate_type", "aggregate_id",
            "amount_minor", "currency", "detail_ciphertext", "state", "assignee_id", "resolution_note",
            "dedupe_key", "opened_by", "trace_id", "opened_at", "closed_at", "updated_at", "version");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqCompensationCaseRepository repository = new JooqCompensationCaseRepository(db.dsl(), cipher);

    @Test
    @DisplayName("openIfAbsent：dedupe_key = kind:subjectId 落列，差异快照密文可解且 AAD 绑工单行")
    void openPersistsDedupeKeyAndSealedDetail() {
        CompensationCase item = newCase();

        CompensationCaseRepository.OpenResult opened = repository.openIfAbsent(item);

        assertThat(opened.createdThisCall()).isTrue();
        assertThat(db.lastBindings()).contains("RECONCILIATION_DIFFERENCE:" + item.subjectId());
        byte[] sealed = (byte[]) db.lastBindings()[7];
        assertThat(cipher.decryptToText(sealed, "money:compensation-case:" + item.caseId().value() + ":detail"))
                .contains("金额不一致");
    }

    @Test
    @DisplayName("openIfAbsent 冲突：返回既有工单且 createdThisCall=false，不覆盖其状态")
    void duplicateOpenReturnsExistingCase() {
        CompensationCase item = newCase();
        PublicId existingId = PublicId.random();
        db.enqueueDuplicateKey("uk_compensation_dedupe");
        db.enqueueRows(COLUMNS, existingRow(existingId));

        CompensationCaseRepository.OpenResult opened = repository.openIfAbsent(item);

        assertThat(opened.createdThisCall()).isFalse();
        assertThat(opened.caseId()).isEqualTo(existingId);
        assertThat(opened.compensationCase().state()).isEqualTo(CompensationCase.State.IN_REVIEW);
    }

    @Test
    @DisplayName("save：先认领再结单（OPEN→IN_REVIEW→RESOLVED），写 resolution_note/closed_at 并带版本 CAS")
    void saveAdjudicationIsVersionCas() {
        PublicId adjudicator = PublicId.random();
        CompensationCase current = newCase().claimForAdjudication(adjudicator, T0.plusSeconds(30));
        CompensationCase resolved = current.resolve("已红冲平账", adjudicator, T0.plusSeconds(60));

        db.enqueueUpdateCount(1);
        repository.save(resolved, current.expectedVersion());

        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.lastBindings()).contains("RESOLVED", "已红冲平账", 2L, 1L);

        db.enqueueUpdateCount(0);
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.save(resolved, current.expectedVersion()), V2Exception.class);
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("findOpenByTenant：只查 OPEN/IN_REVIEW 两态，带租户谓词与条数上限")
    void openScanFiltersStates() {
        repository.findOpenByTenant(TENANT, 25);

        assertThat(db.wherePart()).contains("`state` in (?, ?)");
        assertThat(db.lastBindings()).contains(TENANT, "OPEN", "IN_REVIEW", 25L);
    }

    private CompensationCase newCase() {
        return CompensationCase.open(PublicId.random(), TENANT, CompensationKind.RECONCILIATION_DIFFERENCE,
                "payment_order", PublicId.random(), Money.ofCnyMinor(300L),
                "金额不一致: 账本 2500 vs 渠道 2200", null, "trace-c", T0);
    }

    private Object[] existingRow(PublicId caseId) {
        return new Object[] {
                UuidBytes.toBytes(caseId.uuid()),
                (long) TENANT,
                "RECONCILIATION_DIFFERENCE",
                "payment_order",
                UuidBytes.toBytes(PublicId.random().uuid()),
                300L, "CNY",
                cipher.encrypt("金额不一致", "money:compensation-case:" + caseId.value() + ":detail"),
                "IN_REVIEW",
                UuidBytes.toBytes(PublicId.random().uuid()),
                null,
                "RECONCILIATION_DIFFERENCE:" + PublicId.random(),
                null, null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC),
                1L};
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
