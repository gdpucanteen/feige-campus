package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.CourseMaterial;
import com.feige.v2.platform.schedule.CourseSession;
import com.feige.v2.platform.schedule.Teacher;

/**
 * 课表端口：对应 {@code course / course_session / teacher / course_material}（V7）。
 *
 * <p>教务导入的两条硬约束（附录B Task 11）：
 * <ul>
 *   <li><b>幂等</b>：{@link #replaceTerm} 以 {@code batchKey} 为幂等单位；同一批次重放返回
 *       {@link ReplaceOutcome#replayed()} 且不产生新行。课程与教师分别由
 *       {@code uk_course_code (tenant_id, code)} 与自然键兜底。</li>
 *   <li><b>按 term_code 整体替换，但保留历史事实</b>：旧批次转入历史而不是 DELETE ——
 *       "这学期本来是这样排的"是发生过的事实，重导入只能改变生效批次，不得抹掉历史。
 *       {@link #historicalSessions} 就是为此存在。</li>
 * </ul>
 *
 * <p>本端口不提供"按 id 单条改课表"的方法：课表的唯一变更方式是整学期替换，
 * 避免导入与手工编辑互相覆盖。
 */
public interface ScheduleRepository {

    Optional<Course> courseByCode(long tenantId, String code);

    Optional<Course> courseById(PublicId id);

    /**
     * 本校课程（游标分页，按 id 升序）。
     *
     * <p>课程行本身<b>没有"批次/历史"概念</b>——历史只存在于 {@code course_session}
     * （见 {@link #historicalSessions}）：导入是"按 code 插入或更新课程行 + 整批替换排课"，
     * 所以这里列的是当前全部课程事实，<b>不带 termCode</b>。学生端靠它取得 courseId
     * 再进入评价入口——没有这个列表，评价入口就是一个学生拿不到参数的空端点。
     */
    CursorPage<Course> coursesOf(long tenantId, PublicId cursor, int limit);

    /** @return false 表示 {@code (tenant_id, code)} 已存在，调用方改为 {@link #updateCourse} */
    boolean insertCourse(Course course);

    boolean updateCourse(Course course, long expectedVersion);

    Optional<Teacher> teacherById(PublicId id);

    /** 教师按"显示名 + 院系"稳定匹配，用于导入去重。 */
    Optional<Teacher> teacherByNaturalKey(long tenantId, String displayName, String department);

    boolean insertTeacher(Teacher teacher);

    Optional<CourseSession> sessionById(PublicId id);

    /** 当前生效批次下的排课。 */
    List<CourseSession> activeSessions(long tenantId, String termCode);

    /** 被替换掉的历史批次排课（只读，永不删除）。 */
    List<CourseSession> historicalSessions(long tenantId, String termCode, int limit);

    /** 整学期替换。 */
    ReplaceOutcome replaceTerm(long tenantId, String termCode, String batchKey, List<CourseSession> incoming,
                               Instant at);

    boolean insertMaterial(CourseMaterial material);

    List<CourseMaterial> materialsOf(PublicId courseId, int limit);

    Optional<CourseMaterial> materialById(PublicId id);

    /** 当前生效批次键；供重放判定与运维查询。 */
    Optional<String> activeBatchKey(long tenantId, String termCode);

    /**
     * 替换结果。
     *
     * @param replayed   true 表示该 batchKey 已应用过，本次未做任何变更
     * @param inserted   新写入行数
     * @param superseded 被转入历史的旧行数
     */
    record ReplaceOutcome(String batchKey, int inserted, int superseded, boolean replayed) {

        public static ReplaceOutcome of(String batchKey, int inserted, int superseded) {
            return new ReplaceOutcome(batchKey, inserted, superseded, false);
        }

        public static ReplaceOutcome replayed(String batchKey, int alreadyInserted) {
            return new ReplaceOutcome(batchKey, 0, 0, true);
        }
    }
}
