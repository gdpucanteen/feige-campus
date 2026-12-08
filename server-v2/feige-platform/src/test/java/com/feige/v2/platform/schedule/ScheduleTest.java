package com.feige.v2.platform.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.TestDoubles;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaPolicy;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.ScheduleRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import com.feige.v2.platform.port.VirusScanGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 11 验收：单双周推导（含跨学期边界）与教务导入幂等。
 */
@DisplayName("课表：周推导与导入幂等")
class ScheduleTest {

    private static final Instant T0 = Instant.parse("2026-09-01T00:00:00Z");
    private static final LocalDate SEMESTER_START = LocalDate.of(2026, 9, 7); // 周一开学
    private static final String TERM = "2026-2027-1";

    private FakeSchedule schedule;
    private MediaApplicationService media;
    private ScheduleApplicationService service;
    private ActiveTenant tenant;

    @BeforeEach
    void setUp() {
        schedule = new FakeSchedule();
        media = new MediaApplicationService(new InMemoryMediaRepository(), new InMemoryBlob(),
                new FixedScanner(), new V2PlatformTestFakes.FakeModerationQueue(),
                new TestDoubles.InMemoryJobs(), new V2PlatformTestFakes.FakeAccessGateway(),
                MediaPolicy.defaults(), TimeProvider.fixed(T0), new V2PlatformTestFakes.FakeMediaIdempotencyLog());
        service = new ScheduleApplicationService(schedule, media, TimeProvider.fixed(T0),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        tenant = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    private ScheduleApplicationService.ImportRow row(String courseCode, String name, String teacher,
                                                     int weekday, int start, int end,
                                                     CourseSession.WeekParity parity) {
        return new ScheduleApplicationService.ImportRow(courseCode, name, teacher, "计算机学院",
                new BigDecimal("3.00"), weekday, start, end, parity, "A101", "EXT-" + courseCode);
    }

    private ScheduleApplicationService.TermImportCommand importOf(String batchKey,
                                                                  ScheduleApplicationService.ImportRow... rows) {
        return new ScheduleApplicationService.TermImportCommand(TERM, SEMESTER_START, batchKey, List.of(rows),
                false, false);
    }

    // ------------------------------------------------------------------ 单双周

    @Test
    @DisplayName("开学首周是第 1 周（单周）：单周课有、双周课无")
    void firstWeekIsOdd() {
        service.importTerm(tenant, importOf("batch-odd-01",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ODD),
                row("CS102", "操作系统", "李老师", 1, 3, 4, CourseSession.WeekParity.EVEN),
                row("CS103", "体育", "赵老师", 1, 5, 6, CourseSession.WeekParity.ALL)));

        var oddDay = service.timetableOn(tenant, TERM, SEMESTER_START);
        assertThat(oddDay).extracting(item -> item.session().courseId()).hasSize(2);
        assertThat(oddDay).allSatisfy(item -> assertThat(item.week().weekOfTerm()).isEqualTo(1));

        var secondWeek = service.timetableOn(tenant, TERM, SEMESTER_START.plusDays(7));
        assertThat(secondWeek).as("第 2 周：双周 + 全周").hasSize(2);
        assertThat(secondWeek).allSatisfy(item -> assertThat(item.week().oddWeek()).isFalse());
    }

    @Test
    @DisplayName("周序号按 semester_start_date 推导，跨零点的自然周不影响")
    void weekNumberIsDerivedFromSemesterStart() {
        assertThat(TermWeek.weekOfTerm(SEMESTER_START, SEMESTER_START, 20)).get()
                .extracting(TermWeek::weekOfTerm, TermWeek::parity).containsExactly(1,
                        CourseSession.WeekParity.ODD);
        assertThat(TermWeek.weekOfTerm(SEMESTER_START, SEMESTER_START.plusDays(6), 20)).get()
                .extracting(TermWeek::weekOfTerm).isEqualTo(1);
        assertThat(TermWeek.weekOfTerm(SEMESTER_START, SEMESTER_START.plusDays(7), 20)).get()
                .extracting(TermWeek::weekOfTerm, TermWeek::parity).containsExactly(2,
                        CourseSession.WeekParity.EVEN);
        assertThat(TermWeek.weekOfTerm(SEMESTER_START, SEMESTER_START.plusDays(6 + 7 * 3), 20)).get()
                .extracting(TermWeek::weekOfTerm).isEqualTo(4);
    }

    @Test
    @DisplayName("跨学期边界：开学前与学期结束后都推导为无课")
    void crossSemesterBoundaryHasNoClasses() {
        service.importTerm(tenant, importOf("batch-bounds",
                row("CS101", "编译原理", "王老师", 3, 1, 2, CourseSession.WeekParity.ALL)));

        assertThat(service.timetableOn(tenant, TERM, SEMESTER_START.minusDays(1)))
                .as("开学前一天不属于本学期").isEmpty();
        assertThat(service.timetableOn(tenant, TERM,
                SEMESTER_START.plusDays(7L * CourseSession.MAX_WEEKS_PER_TERM)))
                .as("超出学期周数 -> 下一学期，本学期无课").isEmpty();
        // 第 20 周的星期三：仍在学期内
        assertThat(service.timetableOn(tenant, TERM, SEMESTER_START.plusDays(7L * 19 + 2)))
                .as("最后一周仍有课").hasSize(1);
        // 另一学期的同一星期几不会串台
        assertThat(service.timetableOn(tenant, "2026-2027-2", SEMESTER_START)).isEmpty();
    }

    @Test
    @DisplayName("缺少学期起始日期时拒绝导入，而不是运行期猜")
    void semesterStartDateIsRequired() {
        assertThatThrownBy(() -> service.importTerm(tenant,
                new ScheduleApplicationService.TermImportCommand(TERM, null, "batch-no-start",
                        List.of(row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)),
                        false, false)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("周视图按周展开，双周课不出现在单周")
    void weekViewExpandsParity() {
        service.importTerm(tenant, importOf("batch-weekview",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ODD),
                row("CS102", "操作系统", "李老师", 1, 3, 4, CourseSession.WeekParity.EVEN)));

        var week1 = service.weekView(tenant, TERM, 1);
        var week2 = service.weekView(tenant, TERM, 2);
        assertThat(week1).hasSize(1);
        assertThat(week2).hasSize(1);
        assertThat(week1.get(0).session().courseId()).isNotEqualTo(week2.get(0).session().courseId());
        assertThatThrownBy(() -> service.weekView(tenant, TERM, 21)).isInstanceOf(V2Exception.class);
    }

    // ------------------------------------------------------------------ 导入幂等

    @Test
    @DisplayName("同一批次重放：零新增行")
    void sameBatchIsIdempotent() {
        var command = importOf("batch-replay-1",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL));
        var first = service.importTerm(tenant, command);
        var replay = service.importTerm(tenant, command);

        assertThat(first.replayed()).isFalse();
        assertThat(first.sessionsInserted()).isEqualTo(1);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.sessionsInserted()).isZero();
        assertThat(schedule.active).hasSize(1);
        assertThat(schedule.courses).hasSize(1);
        assertThat(schedule.teachers).hasSize(1);
    }

    @Test
    @DisplayName("新批次整体替换：旧批次转历史而不是被删除")
    void newBatchSupersedesOldButKeepsHistory() {
        service.importTerm(tenant, importOf("batch-v1",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL),
                row("CS102", "操作系统", "李老师", 3, 1, 2, CourseSession.WeekParity.ALL)));
        var second = service.importTerm(tenant, importOf("batch-v2",
                row("CS101", "编译原理", "王老师", 2, 1, 2, CourseSession.WeekParity.ALL)));

        assertThat(second.sessionsSuperseded()).isEqualTo(2);
        assertThat(second.sessionsInserted()).isEqualTo(1);
        assertThat(schedule.activeBatchKey(V2PlatformTestFakes.SCHOOL_A, TERM)).contains("batch-v2");
        // 生效课表只剩新批次
        assertThat(service.timetableOn(tenant, TERM, SEMESTER_START.plusDays(1))).hasSize(1);
        // 历史事实仍可回查
        var history = service.historicalSessions(tenant, TERM, 50);
        assertThat(history).as("旧批次排课不得被删除").hasSize(2);
        assertThat(history).allMatch(session -> session.classroom().equals("A101"));
    }

    @Test
    @DisplayName("课程列表只出本校：租户只信令牌，不接受入参租户")
    void coursesOfAreTenantScoped() {
        schedule.courses.put("CS101", new Course(PublicId.random(), V2PlatformTestFakes.SCHOOL_A, "CS101",
                "编译原理", null, new BigDecimal("4.00"), Course.SOURCE_MANUAL, null, 1L, T0));
        schedule.courses.put("CS102", new Course(PublicId.random(), V2PlatformTestFakes.SCHOOL_B, "CS102",
                "他校课程", null, new BigDecimal("3.00"), Course.SOURCE_MANUAL, null, 1L, T0));

        var page = service.coursesOf(tenant, null, 10);

        assertThat(page.items()).extracting(Course::code).containsExactly("CS101");
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    @DisplayName("课程列表游标分页：hasMore 与 nextCursor 同时给出")
    void coursesOfPaginates() {
        for (int i = 0; i < 3; i++) {
            schedule.courses.put("C" + i, new Course(PublicId.random(), V2PlatformTestFakes.SCHOOL_A, "C" + i,
                    "课程" + i, null, null, Course.SOURCE_MANUAL, null, 1L, T0));
        }

        var page = service.coursesOf(tenant, null, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isNotBlank();
    }

    @Test
    @DisplayName("跨校课程 id 一律 TENANT_MISMATCH：端口 courseById 不带租户，校验必须落在这一层")
    void courseOfRejectsOtherSchoolCourse() {
        PublicId otherId = PublicId.random();
        schedule.courses.put("CS102", new Course(otherId, V2PlatformTestFakes.SCHOOL_B, "CS102",
                "他校课程", null, new BigDecimal("3.00"), Course.SOURCE_MANUAL, null, 1L, T0));

        assertThatThrownBy(() -> service.courseOf(tenant, otherId))
                .as("端口只按 id 取，若不在这里补租户校验，跨校课程会被当成“存在且可读”")
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("课程表按 (tenant, code) 唯一；人工维护的课程名默认不被导入覆盖")
    void manualCourseNameIsProtected() {
        schedule.courses.put("CS101", new Course(PublicId.random(), V2PlatformTestFakes.SCHOOL_A, "CS101",
                "编译原理（人工修订名）", null, new BigDecimal("4.00"), Course.SOURCE_MANUAL, null, 1L, T0));
        PublicId manualId = schedule.courses.get("CS101").id();

        service.importTerm(tenant, importOf("batch-manual-",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)));

        assertThat(schedule.courses.get("CS101").name()).isEqualTo("编译原理（人工修订名）");
        assertThat(schedule.courses.get("CS101").credit()).isEqualTo(new BigDecimal("4.00"));
        assertThat(schedule.courses.get("CS101").id()).isEqualTo(manualId);

        service.importTerm(tenant, new ScheduleApplicationService.TermImportCommand(TERM, SEMESTER_START,
                "batch-force-1",
                List.of(row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)), true, false));
        assertThat(schedule.courses.get("CS101").name()).isEqualTo("编译原理");
    }

    @Test
    @DisplayName("确定性 ID：同一批次同一行永远得到同一个 ID")
    void sessionIdIsDeterministic() {
        var command = importOf("batch-det-id", row("CS101", "编译原理", null, 1, 1, 2,
                CourseSession.WeekParity.ODD));
        PublicId first = ScheduleApplicationService.deterministicId(command, command.rows().get(0));
        PublicId again = ScheduleApplicationService.deterministicId(command, command.rows().get(0));
        assertThat(first).isEqualTo(again);
        assertThat(PublicId.isValid(first.value())).isTrue();

        var otherBatch = importOf("batch-det-id-B", command.rows().get(0));
        assertThat(ScheduleApplicationService.deterministicId(otherBatch, command.rows().get(0)))
                .isNotEqualTo(first);
    }

    @Test
    @DisplayName("导入非法行被整体拒绝（宁可不写也不写坏课表）")
    void rejectsInvalidRows() {
        assertThatThrownBy(() -> service.importTerm(tenant, importOf("batch-bad-001",
                row("CS101", "编译原理", "王老师", 8, 1, 2, CourseSession.WeekParity.ALL))))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("weekday");
        assertThatThrownBy(() -> service.importTerm(tenant, importOf("batch-bad-002",
                row("CS101", "编译原理", "王老师", 1, 5, 3, CourseSession.WeekParity.ALL))))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("节次区间");
        assertThat(schedule.active).isEmpty();
    }

    @Test
    @DisplayName("演练模式不落任何行")
    void dryRunWritesNothing() {
        var summary = service.importTerm(tenant, new ScheduleApplicationService.TermImportCommand(TERM,
                SEMESTER_START, "batch-dry-001",
                List.of(row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)), false, true));
        assertThat(summary.dryRun()).isTrue();
        assertThat(schedule.courses).isEmpty();
        assertThat(schedule.active).isEmpty();
    }

    // ------------------------------------------------------------------ 教师与资料

    @Test
    @DisplayName("课程资料只引用媒体：未过审媒体不得挂载，过审后可挂载并读取")
    void materialRequiresApprovedMedia() {
        service.importTerm(tenant, importOf("batch-material",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)));
        PublicId courseId = schedule.courses.get("CS101").id();
        PublicId uploader = V2PlatformTestFakes.id();
        var receipt = media.upload(new ActiveTenant(uploader, V2PlatformTestFakes.SCHOOL_A,
                        V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of()),
                new MediaApplicationService.MediaUploadCommand(uploader, "handout.pdf", "application/pdf",
                        pdfBytes(), "t"));

        assertThatThrownBy(() -> service.attachMaterial(tenant, courseId, receipt.mediaId(), "讲义"))
                .as("审核未完成不得挂进课程")
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);

        media.applyModerationResult(receipt.mediaId(), true);
        CourseMaterial material = service.attachMaterial(tenant, courseId, receipt.mediaId(), "第 1 讲讲义");
        assertThat(material.mediaId()).isEqualTo(receipt.mediaId());
        assertThat(service.materialsOf(tenant, courseId, 10)).hasSize(1);

        assertThatThrownBy(() -> service.attachMaterial(tenant, courseId, receipt.mediaId(),
                "x".repeat(201)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("资料挂载的租户边界：他校课程不可挂载")
    void materialListingAndTenantCheck() {
        service.importTerm(tenant, importOf("batch-material2",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL)));
        PublicId courseId = schedule.courses.get("CS101").id();

        ActiveTenant other = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.attachMaterial(other, courseId, PublicId.random(), "讲义"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("教师按显示名+院系去重，教师不是账号")
    void teachersAreDedupedByNaturalKey() {
        service.importTerm(tenant, importOf("batch-t1",
                row("CS101", "编译原理", "王老师", 1, 1, 2, CourseSession.WeekParity.ALL),
                row("CS102", "操作系统", "王老师", 3, 1, 2, CourseSession.WeekParity.ALL)));
        assertThat(schedule.teachers).hasSize(1);
        service.importTerm(tenant, importOf("batch-t2",
                row("CS103", "计网", "王老师", 4, 1, 2, CourseSession.WeekParity.ALL)));
        assertThat(schedule.teachers).as("跨批次也按自然键复用").hasSize(1);
    }

    private static byte[] pdfBytes() {
        byte[] payload = new byte[64];
        System.arraycopy("%PDF-1.7".getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, payload, 0, 8);
        return payload;
    }

    // ------------------------------------------------------------------ 替身

    private static final class FakeSchedule implements ScheduleRepository {

        final Map<String, Course> courses = new LinkedHashMap<>();
        final Map<String, Teacher> teachers = new LinkedHashMap<>();
        final Map<PublicId, CourseSession> active = new LinkedHashMap<>();
        final List<CourseSession> history = new ArrayList<>();
        final Map<PublicId, List<CourseMaterial>> materials = new LinkedHashMap<>();
        final Map<String, String> batchByTerm = new LinkedHashMap<>();
        final java.util.Set<String> appliedBatches = new java.util.LinkedHashSet<>();

        @Override
        public Optional<Course> courseByCode(long tenantId, String code) {
            Course course = courses.get(code);
            return course == null || course.tenantId() != tenantId ? Optional.empty() : Optional.of(course);
        }

        @Override
        public Optional<Course> courseById(PublicId id) {
            return courses.values().stream().filter(course -> course.id().equals(id)).findFirst();
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Course> coursesOf(long tenantId, PublicId cursor,
                                                                          int limit) {
            List<Course> items = courses.values().stream()
                    .filter(course -> course.tenantId() == tenantId)
                    .sorted(java.util.Comparator.comparing(course -> course.id().value()))
                    .toList();
            boolean hasMore = items.size() > limit;
            List<Course> pageItems = hasMore ? items.subList(0, limit) : items;
            String next = hasMore ? pageItems.get(pageItems.size() - 1).id().value() : null;
            return new com.feige.v2.kernel.pagination.CursorPage<>(List.copyOf(pageItems), next, hasMore);
        }

        @Override
        public boolean insertCourse(Course course) {
            return courses.putIfAbsent(course.code(), course) == null;
        }

        @Override
        public boolean updateCourse(Course course, long expectedVersion) {
            Course current = courses.get(course.code());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            courses.put(course.code(), course);
            return true;
        }

        @Override
        public Optional<Teacher> teacherById(PublicId id) {
            return teachers.values().stream().filter(teacher -> teacher.id().equals(id)).findFirst();
        }

        @Override
        public Optional<Teacher> teacherByNaturalKey(long tenantId, String displayName, String department) {
            return Optional.ofNullable(teachers.get(displayName + "|" + department));
        }

        @Override
        public boolean insertTeacher(Teacher teacher) {
            return teachers.putIfAbsent(teacher.displayName() + "|" + teacher.department(), teacher) == null;
        }

        @Override
        public Optional<CourseSession> sessionById(PublicId id) {
            return Optional.ofNullable(active.get(id));
        }

        @Override
        public List<CourseSession> activeSessions(long tenantId, String termCode) {
            return List.copyOf(active.values());
        }

        @Override
        public List<CourseSession> historicalSessions(long tenantId, String termCode, int limit) {
            return history.stream().limit(limit).toList();
        }

        @Override
        public ReplaceOutcome replaceTerm(long tenantId, String termCode, String batchKey,
                                         List<CourseSession> incoming, Instant at) {
            if (!appliedBatches.add(batchKey)) {
                return ReplaceOutcome.replayed(batchKey, incoming.size());
            }
            int superseded = active.size();
            history.addAll(active.values());
            active.clear();
            incoming.forEach(session -> active.put(session.id(), session));
            batchByTerm.put(termCode, batchKey);
            return ReplaceOutcome.of(batchKey, incoming.size(), superseded);
        }

        @Override
        public boolean insertMaterial(CourseMaterial material) {
            materials.computeIfAbsent(material.courseId(), key -> new ArrayList<>()).add(material);
            return true;
        }

        @Override
        public List<CourseMaterial> materialsOf(PublicId courseId, int limit) {
            return materials.getOrDefault(courseId, List.of()).stream().limit(limit).toList();
        }

        @Override
        public Optional<CourseMaterial> materialById(PublicId id) {
            return materials.values().stream().flatMap(List::stream).filter(row -> row.id().equals(id)).findFirst();
        }

        @Override
        public Optional<String> activeBatchKey(long tenantId, String termCode) {
            return Optional.ofNullable(batchByTerm.get(termCode));
        }
    }

    /** 可用的内存媒体仓储：让课表侧的"必须已过审"判定走真实代码路径。 */
    private static final class InMemoryMediaRepository implements MediaObjectRepository {

        final Map<PublicId, com.feige.v2.platform.media.MediaObject> rows = new LinkedHashMap<>();

        @Override
        public boolean insert(com.feige.v2.platform.media.MediaObject object) {
            boolean duplicate = rows.values().stream()
                    .anyMatch(row -> com.feige.v2.platform.media.MediaObject.logicalKeyOf(row.objectKey())
                            .equals(com.feige.v2.platform.media.MediaObject.logicalKeyOf(object.objectKey())));
            if (duplicate) {
                return false;
            }
            rows.put(object.id(), object);
            return true;
        }

        @Override
        public Optional<com.feige.v2.platform.media.MediaObject> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<com.feige.v2.platform.media.MediaObject> findByIdForUpdate(PublicId id) {
            return findById(id);
        }

        @Override
        public Optional<com.feige.v2.platform.media.MediaObject> findByObjectKey(String objectKey) {
            return rows.values().stream().filter(row -> row.objectKey().equals(objectKey)).findFirst();
        }

        @Override
        public Optional<com.feige.v2.platform.media.MediaObject> findByLogicalKey(String logicalKey) {
            return rows.values().stream()
                    .filter(row -> com.feige.v2.platform.media.MediaObject.logicalKeyOf(row.objectKey()).equals(logicalKey))
                    .findFirst();
        }

        @Override
        public boolean update(com.feige.v2.platform.media.MediaObject object, long expectedVersion) {
            com.feige.v2.platform.media.MediaObject current = rows.get(object.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(object.id(), object);
            return true;
        }

        @Override
        public boolean rekeyAfterCleanup(com.feige.v2.platform.media.MediaObject object, String newObjectKey,
                                         long newByteSize, String newSha256) {
            com.feige.v2.platform.media.MediaObject current = rows.get(object.id());
            if (current == null || current.version() != object.version()) {
                return false;
            }
            rows.put(object.id(), current.rekeyedAfterCleanup(newObjectKey, newByteSize, newSha256));
            return true;
        }

        @Override
        public long usedBytesByOwner(long tenantId, PublicId ownerId) {
            return rows.values().stream().filter(row -> !row.deleted())
                    .mapToLong(com.feige.v2.platform.media.MediaObject::byteSize).sum();
        }

        @Override
        public long usedBytesByTenant(long tenantId) {
            return usedBytesByOwner(tenantId, null);
        }

        @Override
        public CursorPage<com.feige.v2.platform.media.MediaObject> listByOwner(long tenantId, PublicId ownerId,
                                                                              PublicId cursor, int limit) {
            return CursorPage.empty();
        }

        @Override
        public CursorPage<com.feige.v2.platform.media.MediaObject> pageApprovedWithinTenant(long tenantId,
                                                                                            PublicId cursor, int limit) {
            return CursorPage.empty();
        }

        @Override
        public List<PublicId> linkedContentIds(PublicId mediaId) {
            return List.of();
        }

        @Override
        public boolean hasLiveReferences(PublicId mediaId, PublicId excludedContentId) {
            return false;
        }

        @Override
        public List<com.feige.v2.platform.media.MediaObject> findReclaimable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public int purge(PublicId id, Instant notBefore) {
            return rows.remove(id) == null ? 0 : 1;
        }

        @Override
        public List<com.feige.v2.platform.media.MediaObject> findOrphaned(Instant olderThan, int limit) {
            return List.of();
        }
    }

    private static final class InMemoryBlob implements BlobStorageGateway {

        final Map<String, byte[]> blobs = new LinkedHashMap<>();

        @Override
        public void put(String objectKey, byte[] payload) {
            blobs.put(objectKey, payload.clone());
        }

        @Override
        public byte[] readPrefix(String objectKey, int maxBytes) {
            return blobs.getOrDefault(objectKey, new byte[0]);
        }

        @Override
        public boolean exists(String objectKey) {
            return blobs.containsKey(objectKey);
        }

        @Override
        public void delete(String objectKey) {
            blobs.remove(objectKey);
        }

        @Override
        public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
            return new SignedUrl("https://cdn/" + objectKey, expiresAt, aclVersion, "sig");
        }

        @Override
        public Optional<MediaMetadata> stat(String objectKey) {
            return Optional.empty();
        }
    }

    private static final class FixedScanner implements VirusScanGateway {

        @Override
        public Verdict scan(PublicId mediaId, byte[] payload) {
            return Verdict.CLEAN;
        }
    }
}
