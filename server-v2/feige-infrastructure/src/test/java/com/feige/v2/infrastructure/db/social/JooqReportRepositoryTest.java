package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;

/**
 * {@link JooqReportRepository} 的 SQL 与映射断言：唯一键挡重复举报、状态四态映射、
 * 端口无版本参数时的"读版本 + 条件写"CAS。
 */
class JooqReportRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> REPORTER_ID = field(name("reporter_id"), byte[].class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> REASON_CODE = field(name("reason_code"), String.class);
    private static final Field<String> DETAIL = field(name("detail"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> HANDLER_ID = field(name("handler_id"), byte[].class);
    private static final Field<LocalDateTime> HANDLED_AT = field(name("handled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Integer> COUNT_DISTINCT = field(name("reporter_count"), Integer.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, REPORTER_ID, TARGET_TYPE, TARGET_ID, REASON_CODE, DETAIL,
            STATE, HANDLER_ID, HANDLED_AT, CREATED_AT, VERSION};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqReportRepository repository = new JooqReportRepository(db.dsl());

    private Report report() {
        return Report.pending(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT, TENANT,
                PublicId.random(), Report.Reason.SPAM, "举报说明", T0, false);
    }

    private Object[] rowOf(Report report, Report.Status status, Instant decidedAt) {
        return new Object[] {UuidBytes.toBytes(report.reportId().uuid()), TENANT,
                UuidBytes.toBytes(report.reporterId().uuid()), report.targetType().name(),
                UuidBytes.toBytes(report.targetId().uuid()), report.reason().name(), report.detail(),
                JooqReportRepository.stateOf(status),
                null, decidedAt == null ? null : LocalDateTime.ofInstant(decidedAt, ZoneOffset.UTC),
                UTC_T0, 1L};
    }

    @Test
    @DisplayName("insertIfNew：PENDING 落 OPEN，全列绑定，首插返回事实")
    void insertBindsPendingAsOpen() {
        Report report = report();
        assertThat(repository.insertIfNew(report)).contains(report);
        Object[] bindings = db.lastBindings();
        assertThat(bindings[5]).isEqualTo("SPAM");
        assertThat(bindings[7]).isEqualTo("OPEN");
        assertThat(bindings[8]).isNull();
        assertThat(bindings[9]).isNull();
        assertThat(bindings[11]).isEqualTo(1L);
    }

    @Test
    @DisplayName("撞唯一键且举报人已举报过：重读确认后返回 empty；撞的是其它键则 CONFLICT")
    void duplicateIsConfirmedByReread() {
        Report report = report();
        db.enqueueDuplicateKey("uk_report_reporter");
        db.enqueueExists(true);
        assertThat(repository.insertIfNew(report)).isEmpty();

        db.enqueueDuplicateKey("uk_report_reporter");
        db.enqueueExists(false);
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.insertIfNew(report))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("update：读当前版本 + 条件写（CAS），0 行即并发冲突")
    void updateUsesReadThenConditionalWrite() {
        Report report = report().decide(PublicId.random(), Report.Status.UPHELD, "成立", T0.plusSeconds(5));
        db.enqueueRows(new Field<?>[] {VERSION}, new Object[] {4L});
        db.enqueueUpdateCount(1);

        repository.update(report);

        assertThat(db.statementCount()).isEqualTo(2);
        String updateSql = db.executed().get(1).normalised();
        assertThat(updateSql).contains("`state` = ?").contains("`version` = ?");
        Object[] bindings = db.executed().get(1).bindings();
        assertThat(bindings[0]).isEqualTo("UPHELD");
        assertThat(bindings[1]).isEqualTo(UuidBytes.toBytes(report.decidedBy().uuid()));
        assertThat(bindings[3]).as("SET version = 读到的版本 + 1").isEqualTo(5L);
        assertThat(bindings[5]).as("CAS 谓词绑定读到的版本").isEqualTo(4L);

        db.enqueueRows(new Field<?>[] {VERSION}, new Object[] {4L});
        db.enqueueUpdateCount(0);
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.update(report))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
    }

    @Test
    @DisplayName("distinctReporters：COUNT(DISTINCT reporter_id) 只数去重后的独立举报人")
    void distinctReportersCountsDistinct() {
        db.enqueueRows(new Field<?>[] {COUNT_DISTINCT}, new Object[] {5});
        assertThat(repository.distinctReporters(PublicId.random(), ReactionTargetType.CONTENT)).isEqualTo(5L);
        assertThat(db.last().normalised()).contains("count(distinct");
    }

    @Test
    @DisplayName("pendingFor：未决两态（OPEN+FOLDED），按创建时间升序，有 LIMIT")
    void pendingForFiltersOpenState() {
        db.enqueueEmptySelect();
        assertThat(repository.pendingFor(PublicId.random(), ReactionTargetType.COMMENT, 10)).isEmpty();
        String sql = db.last().normalised();
        // 未决 = PENDING + FOLDED（论坛审查 2026-10-01 P2-7）：只查 OPEN 会把阈值折叠的
        // 其余举报漏掉，"第 1 份驳回即解封"在真库上原样复发
        assertThat(sql).contains("`state` in (?, ?)").contains("limit ?");
        assertThat(db.lastBindings()).contains("OPEN", "FOLDED");
        assertThat(db.lastBindings()[db.lastBindings().length - 1]).isEqualTo(10L);
    }

    @Test
    @DisplayName("状态映射：FOLDED 以新值落库（不冒充人工 UPHELD），读取还原四态")
    void stateRoundTrip() {
        Report pending = report();
        Report folded = pending.folded(T0.plusSeconds(1));
        db.enqueueRows(ROW, rowOf(folded, Report.Status.FOLDED, T0.plusSeconds(1)));

        Report restored = repository.findById(folded.reportId()).orElseThrow();
        assertThat(restored.status()).isEqualTo(Report.Status.FOLDED);
        assertThat(restored.decidedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(restored.decidedBy()).as("自动折叠没有人类裁决者").isNull();
        assertThat(restored.countedTowardThreshold()).isTrue();
    }
}
