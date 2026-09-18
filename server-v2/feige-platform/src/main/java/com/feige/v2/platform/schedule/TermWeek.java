package com.feige.v2.platform.schedule;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 学期周推导：把"日期"翻译成"第几周 + 单双周"。
 *
 * <p>禁止运行期猜（V1 的课表在单双周交界处会错一整周）。规则固定为：
 * 学期第 1 周 = {@code semester_start_date} 起算的 7 天窗口，周序号从 1 递增，
 * 超{@link CourseSession#MAX_WEEKS_PER_TERM}周即视为跨学期、不再属于本学期。
 *
 * @param weekOfTerm 1 基周序号
 * @param parity     该周单双属性
 */
public record TermWeek(int weekOfTerm, CourseSession.WeekParity parity) {

    private static final int DAYS_PER_WEEK = 7;

    public TermWeek {
        if (weekOfTerm < 1) {
            throw new IllegalArgumentException("周序号从 1 开始: " + weekOfTerm);
        }
        Objects.requireNonNull(parity, "parity");
    }

    /**
     * @param maxWeeks 学期周数上限；越界返回空，调用方据此判定"当天不属于本学期"
     */
    public static Optional<TermWeek> weekOfTerm(LocalDate semesterStart, LocalDate date, int maxWeeks) {
        if (semesterStart == null || date == null) {
            return Optional.empty();
        }
        if (date.isBefore(semesterStart)) {
            return Optional.empty();
        }
        long dayIndex = java.time.temporal.ChronoUnit.DAYS.between(semesterStart, date);
        int week = Math.toIntExact(dayIndex / DAYS_PER_WEEK) + 1;
        if (week > maxWeeks) {
            return Optional.empty();
        }
        return Optional.of(new TermWeek(week,
                Math.floorMod(week, 2) == 1 ? CourseSession.WeekParity.ODD
                : CourseSession.WeekParity.EVEN));
    }

    public boolean oddWeek() {
        return Math.floorMod(weekOfTerm, 2) == 1;
    }

    public boolean evenWeek() {
        return !oddWeek();
    }

    /** 某天该上哪些课。 */
    public static List<ScheduledClass> classesOn(LocalDate semesterStart, LocalDate date,
                                                 List<CourseSession> sessions) {
        Optional<TermWeek> week = weekOfTerm(semesterStart, date, CourseSession.MAX_WEEKS_PER_TERM);
        if (week.isEmpty() || sessions == null) {
            return List.of();
        }
        int weekday = date.getDayOfWeek().getValue();
        return sessions.stream()
                .filter(session -> session.weekday() == weekday)
                .filter(session -> session.semesterStartDate().equals(semesterStart))
                .filter(session -> session.weekParity().appliesToWeek(week.get().weekOfTerm()))
                .map(session -> new ScheduledClass(session, week.get()))
                .toList();
    }

    /** 一次具体到日的课程实例：排课规则 + 生效周。 */
    public record ScheduledClass(CourseSession session, TermWeek week) {

        public ScheduledClass {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(week, "week");
        }
    }
}
