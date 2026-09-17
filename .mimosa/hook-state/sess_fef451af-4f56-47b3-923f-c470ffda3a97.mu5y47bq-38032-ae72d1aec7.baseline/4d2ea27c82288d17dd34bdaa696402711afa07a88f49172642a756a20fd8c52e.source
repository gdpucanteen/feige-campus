/** P1-4: 课表"今日"信息推算（今日星期 / 当前节次） */
import { describe, expect, it } from 'vitest'
import { DEFAULT_PERIODS, findCurrentPeriod, minutesOf, nowMinutesOf, parsePeriods, todayWeekDay } from './today-info'

describe('todayWeekDay', () => {
  it('周一=1 … 周日=7（与课表 weekDay 口径一致）', () => {
    expect(todayWeekDay(new Date(2026, 8, 7))).toBe(1) // 2026-09-07 周一
    expect(todayWeekDay(new Date(2026, 8, 12))).toBe(6) // 周六
    expect(todayWeekDay(new Date(2026, 8, 13))).toBe(7) // 周日
  })
})

describe('minutesOf / nowMinutesOf', () => {
  it('"HH:mm" 转当日分钟数', () => {
    expect(minutesOf('08:20')).toBe(500)
    expect(minutesOf('19:20')).toBe(1160)
    expect(nowMinutesOf(new Date(2026, 8, 10, 14, 5))).toBe(14 * 60 + 5)
  })

  it('非法输入返回 NaN', () => {
    expect(Number.isNaN(minutesOf('abc'))).toBe(true)
    expect(Number.isNaN(minutesOf(''))).toBe(true)
    expect(Number.isNaN(minutesOf('8点20'))).toBe(true)
  })
})

describe('parsePeriods', () => {
  it('无配置/损坏 JSON 回退默认 8 节', () => {
    expect(parsePeriods(null)).toHaveLength(8)
    expect(parsePeriods('')).toHaveLength(8)
    expect(parsePeriods('not-json')).toEqual(DEFAULT_PERIODS)
    expect(parsePeriods({})).toHaveLength(8)
    expect(parsePeriods({ periods: { morning: 'bad' } })).toEqual(DEFAULT_PERIODS)
  })

  it('解析设置页存储结构并按节次升序合并三段', () => {
    const raw = JSON.stringify({
      periods: {
        afternoon: [{ slot: 'afternoon', period: 6, startTime: '14:20', endTime: '15:05' }, { slot: 'afternoon', period: 5, startTime: '13:30', endTime: '14:15' }],
        morning: [{ slot: 'morning', period: 1, startTime: '08:00', endTime: '08:45' }],
      },
    })
    const periods = parsePeriods(raw)
    expect(periods.map((p) => p.period)).toEqual([1, 5, 6])
    expect(periods[0]).toMatchObject({ startTime: '08:00', endTime: '08:45' })
  })

  it('逐项容错: 跳过缺时间/非法节次的项', () => {
    const raw = JSON.stringify({
      periods: {
        morning: [
          { period: 1, startTime: '08:00', endTime: '08:45' },
          { period: 2, startTime: 'bad', endTime: '09:00' },
          { period: -1, startTime: '09:00', endTime: '09:45' },
        ],
      },
    })
    expect(parsePeriods(raw)).toHaveLength(1)
  })
})

describe('findCurrentPeriod', () => {
  const periods = DEFAULT_PERIODS
  it('正好落在某节起止之间（含边界）返回该节次', () => {
    expect(findCurrentPeriod(periods, minutesOf('08:20'))).toBe(1)
    expect(findCurrentPeriod(periods, minutesOf('08:45'))).toBe(1)
    expect(findCurrentPeriod(periods, minutesOf('13:45'))).toBe(5)
    expect(findCurrentPeriod(periods, minutesOf('20:05'))).toBe(8)
  })

  it('课间/午休/未开始/已结束返回 null', () => {
    expect(findCurrentPeriod(periods, minutesOf('10:05'))).toBeNull() // 课间
    expect(findCurrentPeriod(periods, minutesOf('12:00'))).toBeNull() // 午休
    expect(findCurrentPeriod(periods, minutesOf('07:00'))).toBeNull() // 未开始
    expect(findCurrentPeriod(periods, minutesOf('23:00'))).toBeNull() // 已结束
  })

  it('自定义节次（用户改过时间）同样生效', () => {
    const custom = parsePeriods(JSON.stringify({
      periods: { morning: [{ period: 1, startTime: '08:00', endTime: '08:45' }] },
    }))
    expect(findCurrentPeriod(custom, minutesOf('08:10'))).toBe(1)
    expect(findCurrentPeriod(custom, minutesOf('08:46'))).toBeNull()
  })
})
