package com.feige.v2.platform.schedule;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.ScheduleRepository;

/**
 * 课表应用服务：教务导入、某日课表推导、教师实体、课程资料引用。
 *
 * <p>规则来源（附录B Task 11 "课程导入、评价和题库迁移为独立 application use case"）：
 * <ol>
 *   <li><b>导入幂等</b>：整学期替换以 {@code batchKey} 为幂等单位；同一批次重放不产生新行，
 *       课程/教师按唯一键与自然键去重。</li>
 *   <li><b>整体替换但保留历史事实</b>：旧批次转入历史而非删除，
 *       {@link #historicalSessions} 可查"上学期原本怎么排"。</li>
 *   <li><b>单双周由数据推导，不靠运行期猜</b>：{@link TermWeek} 只用
 *       {@code week_parity + semester_start_date} 计算周序号，跨学期边界返回"本学期无课"。</li>
 *   <li><b>资料只引用媒体</b>：挂载前必须通过媒体侧审核（{@code assertAttachable}），
 *       未过审资料不能出现在课程里。</li>
 * </ol>
 */
public final class ScheduleApplicationService {

    /** 一次导入最多允许的行数：超出说明教务导出异常，宁可拒绝也不写坏课表。 */
    public static final int MAX_IMPORT_ROWS = 20_000;
    public static final int MAX_SLOT = 14;

    private final ScheduleRepository schedule;
    private final MediaApplicationService media;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ScheduleApplicationService(ScheduleRepository schedule, MediaApplicationService media,
                                     TimeProvider time, UnitOfWork unitOfWork) {
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.media = Objects.requireNonNull(media, "media");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 教务导入：整学期替换。
     *
     * @param batchKey 本次导入的稳定批次键（例如 {@code 教务系统导出文件 sha256}）
     */
    public ImportSummary importTerm(ActiveTenant tenant, TermImportCommand command) {
        Objects.requireNonNull(tenant, "tenant");
        validate(command);
        long tenantId = tenant.tenantId();
        Instant now = time.now();

        List<CourseSession> sessions = new ArrayList<>(command.rows().size());
        int coursesCreated = 0;
        int coursesUpdated = 0;
        int teachersCreated = 0;
        for (ImportRow row : command.rows()) {
            CourseRef courseRef = upsertCourse(tenantId, row, now, command.overwriteManual(), command.dryRun());
            if (courseRef.created()) {
                coursesCreated++;
            } else if (courseRef.updated()) {
                coursesUpdated++;
            }
            TeacherRef teacherRef = resolveTeacher(tenantId, row, now, command.dryRun());
            if (teacherRef.created()) {
                teachersCreated++;
            }
            Course course = courseRef.course();
            PublicId teacherId = teacherRef.id() != null ? teacherRef.id() : course.teacherId();
            if (!command.dryRun() && teacherId != null && !Objects.equals(course.teacherId(), teacherId)) {
                schedule.updateCourse(new Course(course.id(), course.tenantId(), course.code(), course.name(),
                        teacherId, course.credit(), course.source(), course.externalRef(),
                        course.version() + 1, course.createdAt()), course.version());
            }
            if (command.dryRun()) {
                continue;
            }
            sessions.add(new CourseSession(deterministicId(command, row), tenantId, course.id(),
                    row.weekday(), row.startSlot(), row.endSlot(), row.weekParity(), row.classroom(),
                    command.termCode(), command.semesterStartDate(), now));
        }
        if (command.dryRun()) {
            return new ImportSummary(command.batchKey(), command.termCode(), coursesCreated, coursesUpdated,
                    teachersCreated, 0, 0, command.rows().size(), false, true);
        }
        ScheduleRepository.ReplaceOutcome replaced = schedule.replaceTerm(tenantId, command.termCode(),
                command.batchKey(), sessions, now);
        return new ImportSummary(command.batchKey(), command.termCode(), coursesCreated, coursesUpdated,
                teachersCreated, replaced.inserted(), replaced.superseded(), command.rows().size(),
                replaced.replayed(), false);
    }

    /**
     * 某日课表。
     *
     * <p>{@code semesterStartDate} 由调用方按学期传入（课表行自带）；本方法只做推导，
     * 不含任何"今天大概是第几周"的猜测。
     */
    public List<TermWeek.ScheduledClass> timetableOn(ActiveTenant tenant, String termCode, LocalDate date) {
        Objects.requireNonNull(tenant, "tenant");
        require(date != null, ErrorCode.VALIDATION_FAILED, "查询日期缺失");
        require(termCode != null && !termCode.isBlank(), ErrorCode.VALIDATION_FAILED, "学期编码缺失");
        List<CourseSession> sessions = schedule.activeSessions(tenant.tenantId(), termCode);
        if (sessions.isEmpty()) {
            return List.of();
        }
        LocalDate semesterStart = sessions.get(0).semesterStartDate();
        Optional<TermWeek> week = TermWeek.weekOfTerm(semesterStart, date, CourseSession.MAX_WEEKS_PER_TERM);
        if (week.isEmpty()) {
            // 学期外（含跨学期边界）：明确返回无课，而不是回退到"按当前周算"
            return List.of();
        }
        return TermWeek.classesOn(semesterStart, date, sessions).stream()
                .sorted(Comparator.comparingInt(item -> item.session().startSlot()))
                .toList();
    }

    /** 整学期课表视图：按周展开，用于客户端一次拉取。 */
    public List<WeekRow> weekView(ActiveTenant tenant, String termCode, int weekOfTerm) {
        Objects.requireNonNull(tenant, "tenant");
        require(weekOfTerm >= 1 && weekOfTerm <= CourseSession.MAX_WEEKS_PER_TERM, ErrorCode.VALIDATION_FAILED,
                "周序号必须在 1~" + CourseSession.MAX_WEEKS_PER_TERM);
        List<CourseSession> sessions = schedule.activeSessions(tenant.tenantId(), termCode);
        List<WeekRow> rows = new ArrayList<>();
        for (CourseSession session : sessions) {
            if (!session.weekParity().appliesToWeek(weekOfTerm)) {
                continue;
            }
            rows.add(new WeekRow(weekOfTerm, session));
        }
        rows.sort(Comparator.comparingInt((WeekRow row) -> row.session().weekday())
                .thenComparingInt(row -> row.session().startSlot()));
        return List.copyOf(rows);
    }

    /** 历史批次排课（重导入后仍可回查）。 */
    public List<CourseSession> historicalSessions(ActiveTenant tenant, String termCode, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        require(limit > 0 && limit <= 500, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~500");
        return schedule.historicalSessions(tenant.tenantId(), termCode, limit);
    }

    public Optional<String> activeBatch(ActiveTenant tenant, String termCode) {
        Objects.requireNonNull(tenant, "tenant");
        return schedule.activeBatchKey(tenant.tenantId(), termCode);
    }

    /**
     * 本校课程列表（学生端取 courseId 的入口）。
     *
     * <p><b>为什么评价入口必须带上它</b>：课程只由教务导入产生，用户端此前没有任何课程出口，
     * 学生拿不到 courseId——只补"提交评价"端点等于给一个没有参数来源的空端点，是假闭环。
     *
     * <p>租户只信令牌（{@code tenant.tenantId()}），不接受入参租户；课程行没有"历史批次"
     * 概念，所以这里不带 termCode，列的就是当前全部课程事实。
     */
    public CursorPage<Course> coursesOf(ActiveTenant tenant, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        require(limit > 0 && limit <= 100, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~100");
        return schedule.coursesOf(tenant.tenantId(), cursor, limit);
    }

    /**
     * 单个课程（限本校）：不存在 404，跨校 id 一律 {@code TENANT_MISMATCH}。
     *
     * <p>端口的 {@code courseById} 不带租户入参，所以租户校验必须落在这一层——
     * 否则跨校课程 id 会被当成"存在且可读"。
     */
    public Course courseOf(ActiveTenant tenant, PublicId courseId) {
        Objects.requireNonNull(tenant, "tenant");
        Course course = schedule.courseById(courseId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("课程不存在: " + courseId));
        tenant.requireSameTenant(course.tenantId());
        return course;
    }

    /** 挂课程资料：媒体必须先过审。 */
    public CourseMaterial attachMaterial(ActiveTenant tenant, PublicId courseId, PublicId mediaId, String title) {
        return unitOfWork.inTransaction(() -> attachMaterialInTransaction(tenant, courseId, mediaId, title));
    }

    private CourseMaterial attachMaterialInTransaction(ActiveTenant tenant, PublicId courseId,
                                                       PublicId mediaId, String title) {
        Objects.requireNonNull(tenant, "tenant");
        Course course = schedule.courseById(courseId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("课程不存在: " + courseId));
        tenant.requireSameTenant(course.tenantId());
        require(title != null && !title.isBlank() && title.length() <= 200, ErrorCode.VALIDATION_FAILED,
                "资料标题缺失或超过 200 字符");
        media.assertAttachable(tenant, mediaId);
        CourseMaterial material = new CourseMaterial(PublicId.random(), tenant.tenantId(), courseId, mediaId,
                tenant.actorId(), title.trim(), time.now());
        if (!schedule.insertMaterial(material)) {
            throw ErrorCode.CONFLICT.of("课程资料写入失败");
        }
        return material;
    }

    public List<CourseMaterial> materialsOf(ActiveTenant tenant, PublicId courseId, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        Course course = schedule.courseById(courseId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("课程不存在: " + courseId));
        tenant.requireSameTenant(course.tenantId());
        require(limit > 0 && limit <= 200, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~200");
        return schedule.materialsOf(courseId, limit);
    }

    // ------------------------------------------------------------------ 内部

    private CourseRef upsertCourse(long tenantId, ImportRow row, Instant now, boolean overwriteManual,
                                   boolean dryRun) {
        Optional<Course> existing = schedule.courseByCode(tenantId, row.courseCode());
        if (existing.isEmpty()) {
            Course created = Course.imported(PublicId.random(), tenantId, row.courseCode(), row.courseName(),
                    null, row.credit(), row.externalRef(), now);
            if (!dryRun) {
                schedule.insertCourse(created);
            }
            return new CourseRef(created, true, false);
        }
        Course current = existing.get();
        Course merged = current.mergedFromImport(row.courseName(), null, row.credit(), overwriteManual);
        boolean changed = merged.version() != current.version();
        if (changed && !dryRun) {
            schedule.updateCourse(merged, current.version());
        }
        return new CourseRef(merged, false, changed);
    }

    private TeacherRef resolveTeacher(long tenantId, ImportRow row, Instant now, boolean dryRun) {
        if (row.teacherName() == null || row.teacherName().isBlank()) {
            return new TeacherRef(null, false);
        }
        Optional<Teacher> existing = schedule.teacherByNaturalKey(tenantId, row.teacherName(), row.department());
        if (existing.isPresent()) {
            return new TeacherRef(existing.get().id(), false);
        }
        if (dryRun) {
            return new TeacherRef(null, true);
        }
        Teacher created = Teacher.of(PublicId.random(), tenantId, row.teacherName(), row.department(),
                row.externalRef(), now);
        schedule.insertTeacher(created);
        return new TeacherRef(created.id(), true);
    }

    /**
     * 排课行的确定性 ID：{@code batchKey + 课程 + 星期 + 节次 + 单双周} 的 FNV-1a 散列。
     *
     * <p>ID 可以由导入内容重放推导，所以"同一批次导入两次"在 {@code PRIMARY KEY (id)} 上直接收敛，
     * 不依赖应用层判断，也不引入自增序列。时间基线取学期起始日，保证跨进程稳定。
     */
    static PublicId deterministicId(TermImportCommand command, ImportRow row) {
        String natural = command.batchKey() + '|' + row.courseCode() + '|' + row.weekday() + '|'
                + row.startSlot() + '|' + row.endSlot() + '|' + row.weekParity().name();
        long millis = command.semesterStartDate().toEpochDay() * 86_400_000L;
        long msb = ((millis & 0x0000_FFFF_FFFF_FFFFL) << 16) | 0x7000L | (fnv64(natural) & 0xFFFL);
        long lsb = 0x8000_0000_0000_0000L | (fnv64(natural + "#rand-b") & 0x3FFF_FFFF_FFFF_FFFFL);
        return PublicId.of(new java.util.UUID(msb, lsb));
    }

    /** FNV-1a 64：允许自然溢出（溢出即散列的一部分，不能用 multiplyExact）。 */
    private static long fnv64(String text) {
        long hash = 0xCBF2_9CE4_8422_2325L;
        for (int i = 0; i < text.length(); i++) {
            hash ^= text.charAt(i);
            hash *= 0x0000_0100_0000_0193L;
        }
        return hash;
    }

    private static void validate(TermImportCommand command) {
        require(command != null, ErrorCode.VALIDATION_FAILED, "导入命令缺失");
        require(command.termCode() != null && !command.termCode().isBlank()
                        && command.termCode().length() <= 32,
                ErrorCode.VALIDATION_FAILED, "学期编码缺失或超过 32 字符");
        require(command.semesterStartDate() != null, ErrorCode.VALIDATION_FAILED,
                "缺少学期起始日期：没有它无法判定单双周");
        require(command.batchKey() != null && !command.batchKey().isBlank(),
                ErrorCode.VALIDATION_FAILED, "缺少导入批次键");
        require(command.rows() != null, ErrorCode.VALIDATION_FAILED, "导入数据缺失");
        require(command.rows().size() <= MAX_IMPORT_ROWS, ErrorCode.VALIDATION_FAILED,
                "单批导入不得超过 " + MAX_IMPORT_ROWS + " 行");
        for (ImportRow row : command.rows()) {
            require(row.courseCode() != null && !row.courseCode().isBlank() && row.courseCode().length() <= 48,
                    ErrorCode.VALIDATION_FAILED, "课程编码缺失或超过 48 字符");
            require(row.courseName() != null && !row.courseName().isBlank() && row.courseName().length() <= 160,
                    ErrorCode.VALIDATION_FAILED, "课程名缺失或超过 160 字符");
            require(row.weekday() >= 1 && row.weekday() <= 7, ErrorCode.VALIDATION_FAILED,
                    "weekday 必须在 1~7: " + row.weekday());
            require(row.startSlot() >= 1 && row.endSlot() <= MAX_SLOT && row.endSlot() >= row.startSlot(),
                    ErrorCode.VALIDATION_FAILED, "节次区间非法: " + row.startSlot() + "-" + row.endSlot());
            require(row.weekParity() != null, ErrorCode.VALIDATION_FAILED, "缺少 week_parity");
            if (row.credit() != null) {
                require(row.credit().compareTo(new BigDecimal("99.99")) <= 0, ErrorCode.VALIDATION_FAILED,
                        "学分离精度过大: " + row.credit());
            }
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /**
     * 学期导入命令。
     *
     * @param overwriteManual 是否允许覆盖人工维护的课程名（默认 false，保护人工修正）
     */
    public record TermImportCommand(String termCode, LocalDate semesterStartDate, String batchKey,
                                    List<ImportRow> rows, boolean overwriteManual, boolean dryRun) {

        public TermImportCommand {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    /** 一行教务导出记录。 */
    public record ImportRow(String courseCode, String courseName, String teacherName, String department,
                            BigDecimal credit, int weekday, int startSlot, int endSlot,
                            CourseSession.WeekParity weekParity, String classroom, String externalRef) {

        public ImportRow {
            weekParity = weekParity == null ? CourseSession.WeekParity.ALL : weekParity;
        }
    }

    /** 导入结果摘要。 */
    public record ImportSummary(String batchKey, String termCode, int coursesCreated, int coursesUpdated,
                                int teachersCreated, int sessionsInserted, int sessionsSuperseded,
                                int rowsSeen, boolean replayed, boolean dryRun) {

        /** 同一批次重放不产生任何新行，即为幂等。 */
        public boolean idempotent() {
            return replayed || dryRun;
        }
    }

    /** 课程 upsert 结果。 */
    private record CourseRef(Course course, boolean created, boolean updated) {
    }

    /** 教师解析结果。 */
    private record TeacherRef(PublicId id, boolean created) {
    }

    /** 周视图行。 */
    public record WeekRow(int weekOfTerm, CourseSession session) {
    }
}
