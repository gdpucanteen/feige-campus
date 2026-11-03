package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import com.feige.v2.platform.port.ScheduleRepository;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.CourseMaterial;
import com.feige.v2.platform.schedule.CourseSession;
import com.feige.v2.platform.schedule.Teacher;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code course / course_session / teacher / course_material} 四表 jOOQ 仓储（V7 + V17 批次列）。
 *
 * <p>教务导入两条硬约束的落点：
 * <ul>
 *   <li><b>幂等</b>：{@link #replaceTerm} 以 {@code batchKey}（V17 {@code batch_key} 列）为幂等单位。
 *       先读生效批次键：同键 → {@code ReplaceOutcome.replayed}，零写入；异键 → 旧批次整批转入
 *       历史（{@code superseded_at} 置时刻，影响行数即 superseded 数）后写入新批次。
 *       课程 {@code uk_course_code (tenant_id, code)} 的 1062 → {@code insertCourse} 返回 false。</li>
 *   <li><b>保留历史事实</b>：历史行只标记不删除——"这学期本来是这样排的"是发生过的事实；
 *       {@link #historicalSessions} 读 {@code superseded_at IS NOT NULL} 的行。</li>
 * </ul>
 * 本类没有"按 id 单条改课表"的方法（端口语义即如此）；{@code course} 的手工修正走
 * {@link #updateCourse} 的版本 CAS，导入补齐走 {@code Course.mergedFromImport} 后的 CAS。
 */
public final class JooqScheduleRepository implements ScheduleRepository {

    private static final Table<?> COURSE = table(name("course"));
    private static final Table<?> SESSION = table(name("course_session"));
    private static final Table<?> TEACHER = table(name("teacher"));
    private static final Table<?> MATERIAL = table(name("course_material"));

    private static final Field<byte[]> K_ID = field(name("id"), byte[].class);
    private static final Field<Long> K_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> K_CODE = field(name("code"), String.class);
    private static final Field<String> K_NAME = field(name("name"), String.class);
    private static final Field<byte[]> K_TEACHER = field(name("teacher_id"), byte[].class);
    private static final Field<java.math.BigDecimal> K_CREDIT = field(name("credit"), java.math.BigDecimal.class);
    private static final Field<String> K_SOURCE = field(name("source"), String.class);
    private static final Field<byte[]> K_EXTERNAL_REF = field(name("external_ref_ciphertext"), byte[].class);
    private static final Field<Long> K_VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> K_CREATED = field(name("created_at"), LocalDateTime.class);

    private static final Field<byte[]> S_ID = field(name("id"), byte[].class);
    private static final Field<Long> S_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> S_COURSE = field(name("course_id"), byte[].class);
    private static final Field<Integer> S_WEEKDAY = field(name("weekday"), Integer.class);
    private static final Field<Integer> S_START_SLOT = field(name("start_slot"), Integer.class);
    private static final Field<Integer> S_END_SLOT = field(name("end_slot"), Integer.class);
    private static final Field<String> S_WEEK_PARITY = field(name("week_parity"), String.class);
    private static final Field<String> S_CLASSROOM = field(name("classroom"), String.class);
    private static final Field<String> S_TERM = field(name("term_code"), String.class);
    private static final Field<LocalDate> S_SEMESTER_START =
            field(name("semester_start_date"), LocalDate.class);
    private static final Field<String> S_BATCH_KEY = field(name("batch_key"), String.class);
    private static final Field<LocalDateTime> S_IMPORTED_AT = field(name("imported_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> S_SUPERSEDED_AT =
            field(name("superseded_at"), LocalDateTime.class);

    private static final Field<byte[]> T_ID = field(name("id"), byte[].class);
    private static final Field<Long> T_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> T_DISPLAY_NAME = field(name("display_name"), String.class);
    private static final Field<String> T_DEPARTMENT = field(name("department"), String.class);
    private static final Field<byte[]> T_EXTERNAL_REF = field(name("external_ref_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> T_CREATED = field(name("created_at"), LocalDateTime.class);

    private static final Field<byte[]> M_ID = field(name("id"), byte[].class);
    private static final Field<Long> M_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> M_COURSE = field(name("course_id"), byte[].class);
    private static final Field<byte[]> M_MEDIA = field(name("media_id"), byte[].class);
    private static final Field<byte[]> M_UPLOADER = field(name("uploader_id"), byte[].class);
    private static final Field<String> M_TITLE = field(name("title"), String.class);
    private static final Field<LocalDateTime> M_CREATED = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] COURSE_COLUMNS = {K_ID, K_TENANT, K_CODE, K_NAME, K_TEACHER, K_CREDIT,
            K_SOURCE, K_EXTERNAL_REF, K_VERSION, K_CREATED};
    private static final Field<?>[] SESSION_COLUMNS = {S_ID, S_TENANT, S_COURSE, S_WEEKDAY, S_START_SLOT,
            S_END_SLOT, S_WEEK_PARITY, S_CLASSROOM, S_TERM, S_SEMESTER_START, S_BATCH_KEY, S_IMPORTED_AT,
            S_SUPERSEDED_AT};
    private static final Field<?>[] TEACHER_COLUMNS = {T_ID, T_TENANT, T_DISPLAY_NAME, T_DEPARTMENT,
            T_EXTERNAL_REF, T_CREATED};
    private static final Field<?>[] MATERIAL_COLUMNS = {M_ID, M_TENANT, M_COURSE, M_MEDIA, M_UPLOADER,
            M_TITLE, M_CREATED};

    private static final String UK_COURSE_CODE = "uk_course_code";
    private static final int EXTERNAL_REF_MAX = 512;

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqScheduleRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    // ------------------------------------------------------------ course

    @Override
    public Optional<Course> courseByCode(long tenantId, String code) {
        return dsl.select(COURSE_COLUMNS)
                .from(COURSE)
                .where(K_TENANT.eq(tenantId))
                .and(K_CODE.eq(code))
                .limit(1)
                .fetch(this::mapCourse)
                .stream()
                .findFirst();
    }

    @Override
    public CursorPage<Course> coursesOf(long tenantId, PublicId cursor, int limit) {
        Condition condition = K_TENANT.eq(tenantId)
                .and(cursor == null ? org.jooq.impl.DSL.trueCondition() : K_ID.greaterThan(bytes(cursor)));
        List<Course> fetched = dsl.select(COURSE_COLUMNS)
                .from(COURSE)
                .where(condition)
                .orderBy(K_ID)
                .limit(limit + 1)
                .fetch(this::mapCourse);
        return pageOf(fetched, limit, course -> course.id().value());
    }

    @Override
    public Optional<Course> courseById(PublicId id) {
        return dsl.select(COURSE_COLUMNS)
                .from(COURSE)
                .where(K_ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::mapCourse)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insertCourse(Course course) {
        Objects.requireNonNull(course, "course");
        try {
            courseInsert(course).execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_COURSE_CODE)) {
                // 同校课程代码已存在：调用方改为 updateCourse
                return false;
            }
            throw ErrorCode.CONFLICT.of("课程 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public boolean updateCourse(Course course, long expectedVersion) {
        Objects.requireNonNull(course, "course");
        requireNextVersion(course.version(), expectedVersion + 1, "Course", course.id());
        return dsl.update(COURSE)
                .set(K_NAME, course.name())
                .set(K_TEACHER, bytes(course.teacherId()))
                .set(K_CREDIT, course.credit())
                .set(K_VERSION, course.version())
                .where(K_ID.eq(bytes(course.id())))
                .and(K_TENANT.eq(course.tenantId()))
                .and(K_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    // ------------------------------------------------------------ teacher

    @Override
    public Optional<Teacher> teacherById(PublicId id) {
        return teacherRows(T_ID.eq(bytes(id)), 1).stream().findFirst();
    }

    @Override
    public Optional<Teacher> teacherByNaturalKey(long tenantId, String displayName, String department) {
        Condition condition = T_TENANT.eq(tenantId)
                .and(T_DISPLAY_NAME.eq(displayName))
                .and(department == null ? T_DEPARTMENT.isNull() : T_DEPARTMENT.eq(department));
        return teacherRows(condition, 1).stream().findFirst();
    }

    @Override
    public boolean insertTeacher(Teacher teacher) {
        Objects.requireNonNull(teacher, "teacher");
        // 自然键 (tenant_id, display_name, department) 没有唯一键：先查后插 + 导入端幂等批次兜底
        if (teacherByNaturalKey(teacher.tenantId(), teacher.displayName(), teacher.department()).isPresent()) {
            return false;
        }
        dsl.insertInto(TEACHER)
                .set(T_ID, bytes(teacher.id()))
                .set(T_TENANT, teacher.tenantId())
                .set(T_DISPLAY_NAME, teacher.displayName())
                .set(T_DEPARTMENT, teacher.department())
                .set(T_EXTERNAL_REF, encryptExternalRef(teacher.externalRef(),
                        "teacher:" + teacher.id().value() + ":external_ref"))
                .set(T_CREATED, utc(requireColumn(teacher.createdAt(), "created_at",
                        "Teacher", teacher.id())))
                .execute();
        return true;
    }

    // ------------------------------------------------------------ session

    @Override
    public Optional<CourseSession> sessionById(PublicId id) {
        return sessionRows(S_ID.eq(bytes(id)), 1).stream().findFirst();
    }

    @Override
    public List<CourseSession> activeSessions(long tenantId, String termCode) {
        return dsl.select(SESSION_COLUMNS)
                .from(SESSION)
                .where(S_TENANT.eq(tenantId))
                .and(S_TERM.eq(termCode))
                .and(S_SUPERSEDED_AT.isNull())
                .orderBy(S_ID)
                .fetch(this::mapSession);
    }

    @Override
    public List<CourseSession> historicalSessions(long tenantId, String termCode, int limit) {
        return sessionRows(S_TENANT.eq(tenantId)
                .and(S_TERM.eq(termCode))
                .and(S_SUPERSEDED_AT.isNotNull()), limit);
    }

    @Override
    public ReplaceOutcome replaceTerm(long tenantId, String termCode, String batchKey,
                                      List<CourseSession> incoming, java.time.Instant at) {
        Objects.requireNonNull(batchKey, "batchKey");
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(at, "at");
        Optional<String> activeBatch = activeBatchKey(tenantId, termCode);
        if (activeBatch.isPresent() && activeBatch.get().equals(batchKey)) {
            // 同一批次重放：不产生任何新行
            return ReplaceOutcome.replayed(batchKey, 0);
        }
        // 旧批次转历史（只标记不删除）；影响行数即被取代行数
        int superseded = dsl.update(SESSION)
                .set(S_SUPERSEDED_AT, utc(at))
                .where(S_TENANT.eq(tenantId))
                .and(S_TERM.eq(termCode))
                .and(S_SUPERSEDED_AT.isNull())
                .execute();
        int inserted = 0;
        for (CourseSession session : incoming) {
            insertSession(session, batchKey, at);
            inserted++;
        }
        return ReplaceOutcome.of(batchKey, inserted, superseded);
    }

    private void insertSession(CourseSession session, String batchKey, java.time.Instant at) {
        dsl.insertInto(SESSION)
                .set(S_ID, bytes(session.id()))
                .set(S_TENANT, session.tenantId())
                .set(S_COURSE, bytes(session.courseId()))
                .set(S_WEEKDAY, session.weekday())
                .set(S_START_SLOT, session.startSlot())
                .set(S_END_SLOT, session.endSlot())
                .set(S_WEEK_PARITY, session.weekParity().name())
                .set(S_CLASSROOM, session.classroom())
                .set(S_TERM, session.termCode())
                .set(S_SEMESTER_START, session.semesterStartDate())
                .set(S_BATCH_KEY, requireColumn(batchKey, "batch_key", "CourseSession", session.id()))
                .set(S_IMPORTED_AT, utc(at))
                .set(S_SUPERSEDED_AT, (LocalDateTime) null)
                .execute();
    }

    @Override
    public Optional<String> activeBatchKey(long tenantId, String termCode) {
        Record row = dsl.select(S_BATCH_KEY)
                .from(SESSION)
                .where(S_TENANT.eq(tenantId))
                .and(S_TERM.eq(termCode))
                .and(S_SUPERSEDED_AT.isNull())
                .limit(1)
                .fetchOne();
        return row == null ? Optional.empty() : Optional.ofNullable(row.get(S_BATCH_KEY));
    }

    // ------------------------------------------------------------ material

    @Override
    public boolean insertMaterial(CourseMaterial material) {
        Objects.requireNonNull(material, "material");
        dsl.insertInto(MATERIAL)
                .set(M_ID, bytes(material.id()))
                .set(M_TENANT, material.tenantId())
                .set(M_COURSE, bytes(material.courseId()))
                .set(M_MEDIA, bytes(material.mediaId()))
                .set(M_UPLOADER, bytes(material.uploaderId()))
                .set(M_TITLE, material.title())
                .set(M_CREATED, utc(requireColumn(material.createdAt(), "created_at",
                        "CourseMaterial", material.id())))
                .execute();
        return true;
    }

    @Override
    public List<CourseMaterial> materialsOf(PublicId courseId, int limit) {
        return dsl.select(MATERIAL_COLUMNS)
                .from(MATERIAL)
                .where(M_COURSE.eq(bytes(courseId)))
                .orderBy(M_CREATED)
                .limit(limit)
                .fetch(this::mapMaterial);
    }

    @Override
    public Optional<CourseMaterial> materialById(PublicId id) {
        return dsl.select(MATERIAL_COLUMNS)
                .from(MATERIAL)
                .where(M_ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::mapMaterial)
                .stream()
                .findFirst();
    }

    // ------------------------------------------------------------ mapping

    private org.jooq.InsertSetMoreStep<?> courseInsert(Course course) {
        return dsl.insertInto(COURSE)
                .set(K_ID, bytes(course.id()))
                .set(K_TENANT, course.tenantId())
                .set(K_CODE, course.code())
                .set(K_NAME, course.name())
                .set(K_TEACHER, bytes(course.teacherId()))
                .set(K_CREDIT, course.credit())
                .set(K_SOURCE, course.source())
                .set(K_EXTERNAL_REF, encryptExternalRef(course.externalRef(),
                        "course:" + course.id().value() + ":external_ref"))
                .set(K_VERSION, course.version())
                .set(K_CREATED, utc(requireColumn(course.createdAt(), "created_at",
                        "Course", course.id())));
    }

    private byte[] encryptExternalRef(String externalRef, String aad) {
        return externalRef == null ? null : cipher.encrypt(externalRef, aad);
    }

    private List<Teacher> teacherRows(Condition condition, int limit) {
        return dsl.select(TEACHER_COLUMNS)
                .from(TEACHER)
                .where(condition)
                .orderBy(T_ID)
                .limit(limit)
                .fetch(this::mapTeacher);
    }

    private List<CourseSession> sessionRows(Condition condition, int limit) {
        return dsl.select(SESSION_COLUMNS)
                .from(SESSION)
                .where(condition)
                .orderBy(S_ID)
                .limit(limit)
                .fetch(this::mapSession);
    }

    private Course mapCourse(Record row) {
        PublicId courseId = requireColumn(id(row.get(K_ID)), "id", "Course", null);
        byte[] externalRef = row.get(K_EXTERNAL_REF);
        return new Course(courseId,
                requireColumn(row.get(K_TENANT), "tenant_id", "Course", courseId),
                requireColumn(row.get(K_CODE), "code", "Course", courseId),
                requireColumn(row.get(K_NAME), "name", "Course", courseId),
                id(row.get(K_TEACHER)),
                row.get(K_CREDIT),
                requireColumn(row.get(K_SOURCE), "source", "Course", courseId),
                externalRef == null ? null
                        : new String(cipher.decrypt(externalRef,
                                "course:" + courseId.value() + ":external_ref"), StandardCharsets.UTF_8),
                requireColumn(row.get(K_VERSION), "version", "Course", courseId),
                requireInstant(row.get(K_CREATED), "created_at", "Course", courseId));
    }

    private Teacher mapTeacher(Record row) {
        PublicId teacherId = requireColumn(id(row.get(T_ID)), "id", "Teacher", null);
        byte[] externalRef = row.get(T_EXTERNAL_REF);
        return new Teacher(teacherId,
                requireColumn(row.get(T_TENANT), "tenant_id", "Teacher", teacherId),
                requireColumn(row.get(T_DISPLAY_NAME), "display_name", "Teacher", teacherId),
                row.get(T_DEPARTMENT),
                externalRef == null ? null
                        : new String(cipher.decrypt(externalRef,
                                "teacher:" + teacherId.value() + ":external_ref"), StandardCharsets.UTF_8),
                requireInstant(row.get(T_CREATED), "created_at", "Teacher", teacherId));
    }

    private CourseSession mapSession(Record row) {
        PublicId sessionId = requireColumn(id(row.get(S_ID)), "id", "CourseSession", null);
        try {
            return new CourseSession(sessionId,
                    requireColumn(row.get(S_TENANT), "tenant_id", "CourseSession", sessionId),
                    requireColumn(id(row.get(S_COURSE)), "course_id", "CourseSession", sessionId),
                    requireColumn(row.get(S_WEEKDAY), "weekday", "CourseSession", sessionId),
                    requireColumn(row.get(S_START_SLOT), "start_slot", "CourseSession", sessionId),
                    requireColumn(row.get(S_END_SLOT), "end_slot", "CourseSession", sessionId),
                    CourseSession.WeekParity.fromStorage(row.get(S_WEEK_PARITY)),
                    row.get(S_CLASSROOM),
                    requireColumn(row.get(S_TERM), "term_code", "CourseSession", sessionId),
                    requireColumn(row.get(S_SEMESTER_START), "semester_start_date",
                            "CourseSession", sessionId),
                    instant(row.get(S_IMPORTED_AT)));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("排课行 " + sessionId.value() + " 非法: " + ex.getMessage());
        }
    }

    private CourseMaterial mapMaterial(Record row) {
        PublicId materialId = requireColumn(id(row.get(M_ID)), "id", "CourseMaterial", null);
        return new CourseMaterial(materialId,
                requireColumn(row.get(M_TENANT), "tenant_id", "CourseMaterial", materialId),
                requireColumn(id(row.get(M_COURSE)), "course_id", "CourseMaterial", materialId),
                requireColumn(id(row.get(M_MEDIA)), "media_id", "CourseMaterial", materialId),
                requireColumn(id(row.get(M_UPLOADER)), "uploader_id", "CourseMaterial", materialId),
                requireColumn(row.get(M_TITLE), "title", "CourseMaterial", materialId),
                requireInstant(row.get(M_CREATED), "created_at", "CourseMaterial", materialId));
    }
}
