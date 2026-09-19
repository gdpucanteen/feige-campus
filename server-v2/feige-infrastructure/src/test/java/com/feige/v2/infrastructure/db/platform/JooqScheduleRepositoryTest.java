package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.ScheduleRepository.ReplaceOutcome;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.CourseSession;
import com.feige.v2.platform.schedule.Teacher;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqScheduleRepository} 的语句形状断言：replaceTerm 的批次幂等（同 batchKey 重放零写入、
 * 换批次先转历史再写入、历史行只标记不删除）、uk_course_code 判重、CAS 更新。
 */
class JooqScheduleRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDate SEMESTER_START = LocalDate.of(2026, 9, 7);

    private static final Field<byte[]> K_ID = field(name("id"), byte[].class);
    private static final Field<Long> K_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<Long> S_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> S_TERM = field(name("term_code"), String.class);
    private static final Field<LocalDateTime> S_SUPERSEDED_AT =
            field(name("superseded_at"), LocalDateTime.class);
    private static final Field<String> S_BATCH_KEY = field(name("batch_key"), String.class);
    private static final Field<String> T_DISPLAY_NAME = field(name("display_name"), String.class);
    private static final Field<String> T_DEPARTMENT = field(name("department"), String.class);
    private static final Field<Long> T_TENANT = field(name("tenant_id"), Long.class);

    private static final Function<java.util.UUID, byte[]> BYTES =
            uuid -> uuid == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(uuid);

    private RecordingDatabase db;
    private JooqScheduleRepository repository;
    private PublicId courseId;
    private PublicId sessionId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        repository = new JooqScheduleRepository(db.dsl(), new AesGcmCipher(key));
        courseId = PublicId.random();
        sessionId = PublicId.random();
    }

    private Course course() {
        return Course.imported(PublicId.random(), 7L, "CS101", "计算机导论", PublicId.random(),
                new java.math.BigDecimal("3.00"), "legacy-row-1", T0);
    }

    private CourseSession session() {
        return new CourseSession(sessionId, 7L, courseId, 1, 1, 2, CourseSession.WeekParity.ALL,
                "教学楼 A-101", "2026FALL", SEMESTER_START, T0);
    }

    @Test
    @DisplayName("insertCourse：uk_course_code 冲突返回 false（调用方改为 updateCourse）")
    void insertCourseDuplicateCode() {
        assertThat(repository.insertCourse(course())).isTrue();
        assertThat(db.lastBindings()).contains("CS101", "REGISTRY_IMPORT");

        db.enqueueDuplicateKey("uk_course_code");
        assertThat(repository.insertCourse(course())).isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insertCourse(course()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("updateCourse：CAS 在 id+tenant+version")
    void updateCourseCas() {
        Course merged = course().mergedFromImport("计算机科学导论", null, null, false);

        assertThat(repository.updateCourse(merged, 1L)).isTrue();
        assertThat(db.setPart()).contains("`name` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.updateCourse(merged, 1L)).isFalse();
    }

    @Test
    @DisplayName("replaceTerm：同 batchKey 重放零写入；新批次 = 转历史（UPDATE 计数）+ 逐条写入")
    void replaceTermBatchSemantics() {
        // 生效批次同键：重放，只有一次 SELECT，无任何 DML
        db.enqueueRows(new Field<?>[] {S_BATCH_KEY}, new Object[] {"batch-1"});
        ReplaceOutcome replayed = repository.replaceTerm(7L, "2026FALL", "batch-1",
                List.of(session()), T0);
        assertThat(replayed.replayed()).isTrue();
        assertThat(db.executed()).allSatisfy(executed ->
                assertThat(executed.normalised()).startsWith("select"));

        // 新批次：UPDATE 转历史影响 3 行，随后写入 2 条
        db.enqueueRows(new Field<?>[] {S_BATCH_KEY}, new Object[] {"batch-0"});
        db.enqueueUpdateCount(3);
        ReplaceOutcome outcome = repository.replaceTerm(7L, "2026FALL", "batch-1",
                List.of(session(), session()), T0);
        assertThat(outcome.inserted()).isEqualTo(2);
        assertThat(outcome.superseded()).isEqualTo(3);
        assertThat(db.lastBindings()).contains("batch-1", "2026FALL");
    }

    @Test
    @DisplayName("activeSessions / historicalSessions：以 superseded_at 区分生效与历史批次")
    void activeVsHistorical() {
        repository.activeSessions(7L, "2026FALL");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`term_code` = ?")
                .contains("`superseded_at` is null");

        repository.historicalSessions(7L, "2026FALL", 10);
        assertThat(db.wherePart()).contains("`superseded_at` is not null");
    }

    @Test
    @DisplayName("teacherByNaturalKey：显示名 + 院系稳定匹配（院系 NULL 走 IS NULL）")
    void teacherNaturalKey() {
        db.enqueueRows(new Field<?>[] {field(name("id"), byte[].class), T_TENANT, T_DISPLAY_NAME,
                T_DEPARTMENT, field(name("external_ref_ciphertext"), byte[].class),
                field(name("created_at"), LocalDateTime.class)},
                new Object[] {BYTES.apply(PublicId.random().uuid()), 7L, "张三", "计算机学院", null,
                        LocalDateTime.ofInstant(T0, ZoneOffset.UTC)});

        assertThat(repository.teacherByNaturalKey(7L, "张三", "计算机学院")).isPresent();
        assertThat(db.wherePart()).contains("`display_name` = ?").contains("`department` = ?");
    }

    @Test
    @DisplayName("insertTeacher：自然键已存在返回 false（导入去重）")
    void insertTeacherDedup() {
        assertThat(repository.insertTeacher(Teacher.of(PublicId.random(), 7L, "张三", "计算机学院",
                null, T0))).isTrue();

        // teacherByNaturalKey 命中 → 不插入
        db.enqueueRows(new Field<?>[] {field(name("id"), byte[].class), T_TENANT, T_DISPLAY_NAME,
                T_DEPARTMENT, field(name("external_ref_ciphertext"), byte[].class),
                field(name("created_at"), LocalDateTime.class)},
                new Object[] {BYTES.apply(PublicId.random().uuid()), 7L, "张三", "计算机学院", null,
                        LocalDateTime.ofInstant(T0, ZoneOffset.UTC)});
        assertThat(repository.insertTeacher(Teacher.of(PublicId.random(), 7L, "张三", "计算机学院",
                null, T0))).isFalse();
    }
}
