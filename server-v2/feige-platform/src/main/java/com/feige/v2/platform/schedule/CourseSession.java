package com.feige.v2.platform.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code course_session} 行（V7）：一条"每周重复"的排课规则，不是一条具体日期的课。
 *
 * <p>列对应：{@code id / tenant_id / course_id / weekday INT / start_slot INT / end_slot INT /
 * week_parity(ALL/ODD/EVEN) / classroom / term_code / semester_start_date DATE}。
 *
 * <p>表注释即规则："单双周课表用 week_parity + semester_start_date 表达，不靠运行期猜"。
 * 因此 {@link #weekParity()} 与 {@link #semesterStartDate()} 都是必填 ——
 * 缺任一项就无法判定某天是否有课，也就没有"看起来对但偶尔错"的余地。
 */
public record CourseSession(
        PublicId id,
        long tenantId,
        PublicId courseId,
        int weekday,
        int startSlot,
        int endSlot,
        WeekParity weekParity,
        String classroom,
        String termCode,
        LocalDate semesterStartDate,
        Instant importedAt) {

    /** 单双周；对应 {@code week_parity} 值域。 */
    public enum WeekParity {
        ALL, ODD, EVEN;

        public static WeekParity fromStorage(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("week_parity 不得为空：缺少它就无法判定某周是否有课");
            }
            return valueOf(raw.trim().toUpperCase());
        }

        /** 第 n 周（从 1 开始）是否有这堂课。 */
        public boolean appliesToWeek(int weekOfTerm) {
            return switch (this) {
                case ALL -> true;
                case ODD -> Math.floorMod(weekOfTerm, 2) == 1;
                case EVEN -> weekOfTerm % 2 == 0;
            };
        }
    }

    public CourseSession {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(courseId, "courseId");
        Objects.requireNonNull(weekParity, "weekParity");
        Objects.requireNonNull(termCode, "termCode");
        Objects.requireNonNull(semesterStartDate, "semesterStartDate");
        if (weekday < 1 || weekday > 7) {
            throw new IllegalArgumentException("weekday 必须在 1(周一)~7(周日)，实际 " + weekday);
        }
        if (startSlot < 1 || endSlot < startSlot) {
            throw new IllegalArgumentException("节次区间非法: " + startSlot + "-" + endSlot);
        }
    }

    /** 学期总周数上限：超出即视为跨学期，不再属于本学期课表。 */
    public static final int MAX_WEEKS_PER_TERM = 20;

    public boolean inTerm(LocalDate date) {
        return TermWeek.weekOfTerm(semesterStartDate, date, MAX_WEEKS_PER_TERM).isPresent();
    }
}
