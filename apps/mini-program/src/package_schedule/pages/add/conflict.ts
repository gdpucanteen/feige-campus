/**
 * P1-6: 手动添加课程冲突检测（纯前端，提交前比对本地已存课程数据）
 * 冲突定义: 同一 weekDay + 周次区间重叠 + 节次区间重叠。
 * 周次缺省口径与提交逻辑一致: 新增 startWeek 默认 1 / endWeek 默认 16；
 * 已存课程 startWeek/endWeek 为 null/undefined 视为不限周次。
 */

export interface ExistingCourse {
  id?: string
  courseName?: string
  /** P1-7: 编辑回填所需的可选字段（后端 CourseTable 全量行返回） */
  teacherName?: string
  location?: string
  courseColor?: string
  weekDay: number
  sectionStart: number
  sectionEnd: number
  startWeek?: number | null
  endWeek?: number | null
}

/** 与 add/index.vue 的 schedules 项结构一致 */
export interface PendingSlot {
  dayIndex: number // 0~6（周一~周日）
  startPeriod: number
  endPeriod: number
  startWeek: string
  endWeek: string
}

export interface ConflictItem {
  slotIndex: number
  slot: PendingSlot
  course: ExistingCourse
}

export const WEEK_DAY_NAMES = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

const intervalOverlap = (aStart: number, aEnd: number, bStart: number, bEnd: number) =>
  aStart <= bEnd && aEnd >= bStart

/**
 * 找出每个新时间段命中的第一个已存课程冲突。
 * 非法周次（end < start）或节次为 0/负 的新时间段跳过判断（由提交校验兜底）。
 * P1-7: 编辑场景传 excludeCourseId 排除自身（自己与自己必然"冲突"）。
 */
export function findConflicts(
  existing: ExistingCourse[],
  pending: PendingSlot[],
  dayMap: readonly number[] = [1, 2, 3, 4, 5, 6, 7],
  excludeCourseId?: string,
): ConflictItem[] {
  const conflicts: ConflictItem[] = []
  if (!Array.isArray(existing) || existing.length === 0) return conflicts

  pending.forEach((slot, slotIndex) => {
    const weekDay = dayMap[slot.dayIndex]
    const newStartWeek = parseInt(slot.startWeek) || 1
    const newEndWeek = parseInt(slot.endWeek) || 16
    if (newEndWeek < newStartWeek) return
    const sStart = Math.min(slot.startPeriod, slot.endPeriod)
    const sEnd = Math.max(slot.startPeriod, slot.endPeriod)
    if (sEnd <= 0) return

    for (const course of existing) {
      if (!course || course.weekDay !== weekDay) continue
      if (excludeCourseId && course.id && course.id === excludeCourseId) continue
      const cStart = Math.min(course.sectionStart, course.sectionEnd)
      const cEnd = Math.max(course.sectionStart, course.sectionEnd)
      if (!intervalOverlap(sStart, sEnd, cStart, cEnd)) continue

      const cStartWeek = course.startWeek ?? null
      const cEndWeek = course.endWeek ?? null
      const weekOverlap =
        cStartWeek === null ||
        cEndWeek === null ||
        intervalOverlap(newStartWeek, newEndWeek, cStartWeek, cEndWeek)
      if (!weekOverlap) continue

      conflicts.push({ slotIndex, slot, course })
      break // 每个时间段只报第一个冲突
    }
  })
  return conflicts
}

/** 生成可读冲突描述，如: "周三第5-6节 与《高等数学》冲突（第1-16周）" */
export function describeConflict(item: ConflictItem): string {
  const day = WEEK_DAY_NAMES[item.slot.dayIndex] || `周${item.slot.dayIndex + 1}`
  const cStartWeek = item.course.startWeek ?? 1
  const cEndWeek = item.course.endWeek ?? 16
  return `${day}第${item.slot.startPeriod}-${item.slot.endPeriod}节 与《${item.course.courseName || '未命名课程'}》冲突（第${cStartWeek}-${cEndWeek}周）`
}
