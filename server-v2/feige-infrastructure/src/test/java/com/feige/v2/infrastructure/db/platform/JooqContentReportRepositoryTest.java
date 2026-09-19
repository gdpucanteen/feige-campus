package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.ContentReportRepository.Report;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqContentReportRepository} 的语句形状断言：举报判重走 uk_content_report_dedup 的
 * 显式 1062；处置写 handler + handled_at 且以 version CAS（后提交者失败重读）。
 */
class JooqContentReportRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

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

    /** 仓储投影里的列顺序。 */
    private static final Field<?>[] ROW = {ID, TENANT_ID, REPORTER_ID, TARGET_TYPE, TARGET_ID,
            REASON_CODE, DETAIL, STATE, HANDLER_ID, HANDLED_AT, CREATED_AT, VERSION};

    private static final Function<PublicId, byte[]> BYTES = id ->
            com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());

    private RecordingDatabase db;
    private JooqContentReportRepository repository;
    private PublicId reportId;
    private PublicId reporterId;
    private PublicId targetId;
    private PublicId handlerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqContentReportRepository(db.dsl());
        reportId = PublicId.random();
        reporterId = PublicId.random();
        targetId = PublicId.random();
        handlerId = PublicId.random();
    }

    private Report open() {
        return Report.open(reportId, 1L, reporterId, "CONTENT", targetId, "spam.v1", "垃圾广告", T0);
    }

    private Object[] row(Report report) {
        return new Object[] {BYTES.apply(report.id()), report.tenantId(), BYTES.apply(report.reporterId()),
                report.targetType(), BYTES.apply(report.targetId()), report.reasonCode(), report.detail(),
                report.state(),
                report.handlerId() == null ? null : BYTES.apply(report.handlerId()),
                report.handledAt() == null ? null : LocalDateTime.ofInstant(report.handledAt(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(report.createdAt(), ZoneOffset.UTC), report.version()};
    }

    @Test
    @DisplayName("insert：uk_content_report_dedup 的 1062 = 同举报人同目标同理由已开单返回 false")
    void insertDedup() {
        assertThat(repository.insert(open())).isTrue();
        assertThat(db.lastBindings()).contains("spam.v1", "OPEN", "CONTENT");

        db.enqueueDuplicateKey("uk_content_report_dedup");
        assertThat(repository.insert(open()))
                .as("同一举报人同一目标同一理由不允许重复开单")
                .isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(open()))
                .as("举报 id 被复用是调用方 bug，照抛 CONFLICT")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("update：处置写 handler + handled_at，CAS 落在 id + version")
    void updateCasWithHandler() {
        Report upheld = open().open() ? new Report(reportId, 1L, reporterId, "CONTENT", targetId, "spam.v1",
                "垃圾广告", "UPHELD", handlerId, T0.plusSeconds(60), T0, 2L) : open();

        assertThat(repository.update(upheld, 1L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`handler_id` = ?")
                .contains("`handled_at` = ?");
        assertThat(db.lastBindings()).contains("UPHELD", 2L);
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(upheld, 1L))
                .as("两名管理员同时处置同一条时后提交者必须失败重读")
                .isFalse();
    }

    @Test
    @DisplayName("listOpen：OPEN + 可选 target_type 过滤，id 键集翻页")
    void listOpenKeyset() {
        db.enqueueRows(ROW, row(open()));
        CursorPage<Report> page = repository.listOpen(1L, "CONTENT", null, 1);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?")
                .contains("`target_type` = ?");
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();

        db.enqueueRows(ROW, row(open()));
        CursorPage<Report> second = repository.listOpen(1L, null, reportId, 1);
        assertThat(db.wherePart()).contains("`id` > ?");
        assertThat(second.items()).hasSize(1);
    }

    @Test
    @DisplayName("countOpenAgainst：只数目标上的 OPEN 举报")
    void countOpenAgainstPredicate() {
        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {7L});
        assertThat(repository.countOpenAgainst("CONTENT", targetId)).isEqualTo(7L);
        assertThat(db.wherePart()).contains("`target_type` = ?").contains("`target_id` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains("OPEN");
    }

    @Test
    @DisplayName("findById：行还原完整举报事实（handler 可空、状态与版本一致）")
    void findByIdRoundTrip() {
        db.enqueueRows(ROW, row(open()));

        Report loaded = repository.findById(reportId).orElseThrow();

        assertThat(db.wherePart()).contains("`id` = ?");
        assertThat(loaded.open()).isTrue();
        assertThat(loaded.reasonCode()).isEqualTo("spam.v1");
        assertThat(loaded.detail()).isEqualTo("垃圾广告");
        assertThat(loaded.handlerId()).isNull();
        assertThat(loaded.version()).isEqualTo(1L);
        assertThat(loaded.createdAt()).isEqualTo(T0);
    }
}
