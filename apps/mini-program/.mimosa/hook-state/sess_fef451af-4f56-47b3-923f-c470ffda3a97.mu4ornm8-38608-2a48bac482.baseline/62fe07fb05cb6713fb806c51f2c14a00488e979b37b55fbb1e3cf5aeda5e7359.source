/** P1-6: 添加课程冲突检测（同一天同节次 + 周次重叠） */
import { describe, expect, it } from 'vitest'
import { describeConflict, findConflicts, type ExistingCourse } from './conflict'

const slot = (over: Partial<{ dayIndex: number; startPeriod: number; endPeriod: number; startWeek: string; endWeek: string }> = {}) => ({
  dayIndex: 2, // 周三
  startPeriod: 5,
  endPeriod: 6,
  startWeek: '1',
  endWeek: '16',
  ...over,
})

const math: ExistingCourse = {
  courseName: '高等数学',
  weekDay: 3,
  sectionStart: 5,
  sectionEnd: 6,
  startWeek: 1,
  endWeek: 16,
}

describe('findConflicts', () => {
  it('同天同节次 → 命中冲突', () => {
    const conflicts = findConflicts([math], [slot()])
    expect(conflicts).toHaveLength(1)
    expect(conflicts[0].course.courseName).toBe('高等数学')
    expect(conflicts[0].slotIndex).toBe(0)
  })

  it('节次部分重叠也算冲突', () => {
    expect(findConflicts([math], [slot({ startPeriod: 6, endPeriod: 7 })])).toHaveLength(1)
    expect(findConflicts([math], [slot({ startPeriod: 4, endPeriod: 5 })])).toHaveLength(1)
  })

  it('不同天 / 不同节次不冲突', () => {
    expect(findConflicts([math], [slot({ dayIndex: 1 })])).toHaveLength(0)
    expect(findConflicts([math], [slot({ startPeriod: 7, endPeriod: 8 })])).toHaveLength(0)
  })

  it('节次不重叠但周次不重叠 → 不冲突；周次重叠 → 冲突', () => {
    // 已存第 1-8 周，新增第 9-16 周: 节次相同但周次错开
    const first8 = { ...math, startWeek: 1, endWeek: 8 }
    expect(findConflicts([first8], [slot({ startWeek: '9', endWeek: '16' })])).toHaveLength(0)
    expect(findConflicts([first8], [slot({ startWeek: '8', endWeek: '12' })])).toHaveLength(1)
  })

  it('已存课程周次缺省（null/undefined）视为不限周次 → 必冲突；周次明确则按重叠判定', () => {
    expect(findConflicts([{ ...math, startWeek: null, endWeek: null }], [slot({ startWeek: '18', endWeek: '20' })])).toHaveLength(1)
    expect(findConflicts([{ ...math }], [slot({ startWeek: '18', endWeek: '20' })])).toHaveLength(0) // 已存1-16周，不重叠
    expect(findConflicts([{ ...math }], [slot({ startWeek: '16', endWeek: '20' })])).toHaveLength(1) // 边界重叠
  })

  it('新增周次非法（end<start）跳过判断', () => {
    expect(findConflicts([math], [slot({ startWeek: '16', endWeek: '1' })])).toHaveLength(0)
  })

  it('多个时间段独立判定；每个时间段只报第一个冲突课程', () => {
    const english: ExistingCourse = { courseName: '英语', weekDay: 3, sectionStart: 5, sectionEnd: 6, startWeek: null, endWeek: null }
    const conflicts = findConflicts([math, english], [slot(), slot({ dayIndex: 0 })])
    expect(conflicts).toHaveLength(1)
    expect(conflicts[0].course.courseName).toBe('高等数学') // 先命中列表靠前者
  })

  it('已存课程列表为空 → 无冲突', () => {
    expect(findConflicts([], [slot()])).toHaveLength(0)
  })

  it('已存课程节次倒置（end<start）按规范化区间判定', () => {
    const inverted: ExistingCourse = { ...math, sectionStart: 6, sectionEnd: 5 }
    expect(findConflicts([inverted], [slot({ startPeriod: 5, endPeriod: 5 })])).toHaveLength(1)
  })

  it('P1-7: excludeCourseId 排除自身 — 编辑时自己不再算冲突，他人冲突仍命中', () => {
    const self: ExistingCourse = { id: 'c1', courseName: '高等数学', weekDay: 3, sectionStart: 5, sectionEnd: 6, startWeek: 1, endWeek: 16 }
    const other: ExistingCourse = { id: 'c2', courseName: '英语', weekDay: 3, sectionStart: 5, sectionEnd: 6, startWeek: 1, endWeek: 16 }
    // 排除自身后仅剩他人课程冲突
    const conflicts = findConflicts([self, other], [slot()], [1, 2, 3, 4, 5, 6, 7], 'c1')
    expect(conflicts).toHaveLength(1)
    expect(conflicts[0].course.courseName).toBe('英语')
    // 只有自己时 → 无冲突
    expect(findConflicts([self], [slot()], [1, 2, 3, 4, 5, 6, 7], 'c1')).toHaveLength(0)
    // 不排除 → 自己也算冲突（旧行为）
    expect(findConflicts([self], [slot()])).toHaveLength(1)
    // excludeCourseId 与课程无 id / 不匹配时不误伤
    expect(findConflicts([math], [slot()], [1, 2, 3, 4, 5, 6, 7], 'c9')).toHaveLength(1)
  })
})

describe('describeConflict', () => {
  it('生成可读描述（星期/节次/课程名/周次）', () => {
    const conflicts = findConflicts([math], [slot()])
    expect(describeConflict(conflicts[0])).toBe('周三第5-6节 与《高等数学》冲突（第1-16周）')
  })

  it('缺省课程名与周次有兜底文案', () => {
    const item = { slotIndex: 0, slot: slot(), course: { weekDay: 3, sectionStart: 5, sectionEnd: 6 } }
    expect(describeConflict(item)).toBe('周三第5-6节 与《未命名课程》冲突（第1-16周）')
  })
})
