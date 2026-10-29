package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireInstant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.truncate;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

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
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.port.CompensationCaseRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code compensation_case} 的 jOOQ 仓储。
 *
 * <p>{@code uk_compensation_dedupe (dedupe_key)} 是差异检出的幂等防线：每日对账重跑、
 * 多个 worker 并发检出同一差异时，只有第一张工单被创建，其余拿到既有工单
 * （{@code createdThisCall=false}，调用方不再重复发补偿事件）。没有这条防线，
 * 人工处理通道会被重复工单淹没。
 *
 * <p>差异快照（{@code detail}）以 AES-GCM 密文落 {@code detail_ciphertext}，
 * AAD 绑工单 ID：密文搬去别的行解不开。裁决（{@link #save}）走版本 CAS——
 * 两个管理员同时结单只有一个生效。
 */
public final class JooqCompensationCaseRepository implements CompensationCaseRepository {

    private static final Table<?> CASE = table(name("compensation_case"));

    private static final Field<byte[]> ID = field(name("compensation_case", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("compensation_case", "tenant_id"), Long.class);
    private static final Field<String> KIND = field(name("compensation_case", "kind"), String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("compensation_case", "aggregate_type"), String.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("compensation_case", "aggregate_id"), byte[].class);
    private static final Field<Long> AMOUNT_MINOR = field(name("compensation_case", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("compensation_case", "currency"), String.class);
    private static final Field<byte[]> DETAIL_CIPHERTEXT =
            field(name("compensation_case", "detail_ciphertext"), byte[].class);
    private static final Field<String> STATE = field(name("compensation_case", "state"), String.class);
    private static final Field<byte[]> ASSIGNEE_ID = field(name("compensation_case", "assignee_id"), byte[].class);
    private static final Field<String> RESOLUTION_NOTE =
            field(name("compensation_case", "resolution_note"), String.class);
    private static final Field<String> DEDUPE_KEY = field(name("compensation_case", "dedupe_key"), String.class);
    private static final Field<byte[]> OPENED_BY = field(name("compensation_case", "opened_by"), byte[].class);
    private static final Field<String> TRACE_ID = field(name("compensation_case", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> OPENED_AT =
            field(name("compensation_case", "opened_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CLOSED_AT =
            field(name("compensation_case", "closed_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("compensation_case", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("compensation_case", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, KIND, AGGREGATE_TYPE, AGGREGATE_ID, AMOUNT_MINOR,
            CURRENCY, DETAIL_CIPHERTEXT, STATE, ASSIGNEE_ID, RESOLUTION_NOTE, DEDUPE_KEY, OPENED_BY, TRACE_ID,
            OPENED_AT, CLOSED_AT, UPDATED_AT, VERSION};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCompensationCaseRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public OpenResult openIfAbsent(CompensationCase caseToOpen) {
        Objects.requireNonNull(caseToOpen, "caseToOpen");
        try {
            dsl.insertInto(CASE)
                    .set(ID, UuidBytes.toBytes(caseToOpen.caseId().uuid()))
                    .set(TENANT, caseToOpen.tenantId())
                    .set(KIND, caseToOpen.kind().name())
                    .set(AGGREGATE_TYPE, caseToOpen.subjectType())
                    .set(AGGREGATE_ID, UuidBytes.toBytes(caseToOpen.subjectId().uuid()))
                    .set(AMOUNT_MINOR, caseToOpen.discrepancyAmount() == null
                            ? null : caseToOpen.discrepancyAmount().minor())
                    .set(CURRENCY, caseToOpen.discrepancyAmount() == null
                            ? null : caseToOpen.discrepancyAmount().currency())
                    .set(DETAIL_CIPHERTEXT, sealDetail(caseToOpen))
                    .set(STATE, caseToOpen.state().name())
                    .set(ASSIGNEE_ID, bytes(caseToOpen.assignee()))
                    .set(RESOLUTION_NOTE, truncate(caseToOpen.resolutionNote(), 1024))
                    .set(DEDUPE_KEY, dedupeKeyOf(caseToOpen))
                    .set(OPENED_BY, bytes(caseToOpen.openedBy()))
                    .set(TRACE_ID, caseToOpen.traceId())
                    .set(OPENED_AT, utc(caseToOpen.openedAt()))
                    .set(CLOSED_AT, utc(closedAtOf(caseToOpen)))
                    .set(UPDATED_AT, utc(caseToOpen.updatedAt()))
                    .set(VERSION, caseToOpen.version())
                    .execute();
            return new OpenResult(caseToOpen, true);
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 幂等开单：返回既有工单且不覆盖其状态——调用方据此不再重复发补偿事件。
            CompensationCase existing = findByDedupeKey(caseToOpen.kind(), caseToOpen.subjectId())
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("补偿工单开单冲突（唯一键挡下且无法回读既有行）: "
                            + caseToOpen.caseId() + " – " + duplicateKeyDetail(ex)));
            return new OpenResult(existing, false);
        }
    }

    @Override
    public Optional<CompensationCase> findById(PublicId caseId) {
        Objects.requireNonNull(caseId, "caseId");
        return fetchOne(ID.eq(UuidBytes.toBytes(caseId.uuid())));
    }

    @Override
    public Optional<CompensationCase> findByDedupeKey(CompensationKind kind, PublicId subjectId) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        return fetchOne(KIND.eq(kind.name()).and(AGGREGATE_ID.eq(UuidBytes.toBytes(subjectId.uuid())))
                .and(DEDUPE_KEY.eq(dedupeKey(kind, subjectId))));
    }

    @Override
    public List<CompensationCase> findBySubject(CompensationKind kind, PublicId subjectId) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        return dsl.select(COLUMNS).from(CASE)
                .where(KIND.eq(kind.name())).and(AGGREGATE_ID.eq(UuidBytes.toBytes(subjectId.uuid())))
                .orderBy(OPENED_AT, ID)
                .fetch(this::map);
    }

    @Override
    public List<CompensationCase> findOpenByTenant(long tenantId, int limit) {
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("查询条数必须为正");
        }
        return dsl.select(COLUMNS).from(CASE)
                .where(TENANT.eq(tenantId)).and(STATE.in("OPEN", "IN_REVIEW"))
                .orderBy(OPENED_AT, ID)
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<CompensationCase> findPageByTenant(
            long tenantId, java.util.Set<CompensationCase.State> states, String cursor, int limit) {
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("查询条数必须为正");
        }
        org.jooq.Condition condition = TENANT.eq(tenantId);
        if (states != null && !states.isEmpty()) {
            condition = condition.and(STATE.in(states.stream().map(Enum::name).toList()));
        }
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        List<CompensationCase> fetched = dsl.select(COLUMNS).from(CASE)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return MoneyValues.pageOf(fetched, limit, item -> item.caseId().value());
    }

    @Override
    public CompensationCase save(CompensationCase caseToUpdate, long expectedVersion) {
        Objects.requireNonNull(caseToUpdate, "caseToUpdate");
        MoneyValues.requireNextVersion(caseToUpdate.version(), expectedVersion + 1, "补偿工单",
                caseToUpdate.caseId());
        int affected = dsl.update(CASE)
                .set(STATE, caseToUpdate.state().name())
                .set(ASSIGNEE_ID, bytes(caseToUpdate.assignee()))
                .set(RESOLUTION_NOTE, truncate(caseToUpdate.resolutionNote(), 1024))
                .set(DETAIL_CIPHERTEXT, sealDetail(caseToUpdate))
                .set(CLOSED_AT, utc(closedAtOf(caseToUpdate)))
                .set(UPDATED_AT, utc(caseToUpdate.updatedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(caseToUpdate.caseId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("补偿工单 " + caseToUpdate.caseId()
                    + " 乐观锁冲突：已被其他管理员处理（期望 version=" + expectedVersion + "）");
        }
        return caseToUpdate;
    }

    private Optional<CompensationCase> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(CASE)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    private CompensationCase map(Record row) {
        PublicId caseId = requireColumn(id(row.get(ID)), "id", "补偿工单", null);
        Long amountMinor = row.get(AMOUNT_MINOR);
        String currency = row.get(CURRENCY);
        return CompensationCase.restore(caseId,
                requireColumn(row.get(TENANT), "tenant_id", "补偿工单", caseId),
                CompensationKind.valueOf(requireColumn(row.get(KIND), "kind", "补偿工单", caseId)),
                requireColumn(row.get(AGGREGATE_TYPE), "aggregate_type", "补偿工单", caseId),
                requireColumn(id(row.get(AGGREGATE_ID)), "aggregate_id", "补偿工单", caseId),
                amountMinor == null || currency == null ? null : Money.ofMinor(amountMinor, currency),
                openDetail(caseId, row),
                CompensationCase.State.valueOf(requireColumn(row.get(STATE), "state", "补偿工单", caseId)),
                id(row.get(OPENED_BY)),
                id(row.get(ASSIGNEE_ID)),
                row.get(RESOLUTION_NOTE),
                row.get(TRACE_ID),
                requireInstant(row.get(OPENED_AT), "opened_at", "补偿工单", caseId),
                instant(row.get(UPDATED_AT)),
                requireColumn(row.get(VERSION), "version", "补偿工单", caseId));
    }

    private byte[] sealDetail(CompensationCase item) {
        // detail 列 NOT NULL：无差异描述时以空串占位（保持列约束），不捏造内容。
        String detail = item.detail() == null ? "" : item.detail();
        return cipher.encrypt(detail, aad(item.caseId()));
    }

    private String openDetail(PublicId caseId, Record row) {
        byte[] ciphertext = requireColumn(row.get(DETAIL_CIPHERTEXT), "detail_ciphertext", "补偿工单", caseId);
        String detail = cipher.decryptToText(ciphertext, aad(caseId));
        return detail.isEmpty() ? null : detail;
    }

    private static String dedupeKeyOf(CompensationCase item) {
        return dedupeKey(item.kind(), item.subjectId());
    }

    private static String dedupeKey(CompensationKind kind, PublicId subjectId) {
        return kind + ":" + subjectId;
    }

    /** 终态工单的关单时刻 = 最后动作时刻；进行中的工单为 NULL。 */
    private static java.time.Instant closedAtOf(CompensationCase item) {
        return item.state().isFinal() ? item.updatedAt() : null;
    }

    private static String aad(PublicId caseId) {
        return "money:compensation-case:" + caseId.value() + ":detail";
    }

    private static java.time.Instant instant(java.time.LocalDateTime value) {
        return MoneyValues.instant(value);
    }
}
