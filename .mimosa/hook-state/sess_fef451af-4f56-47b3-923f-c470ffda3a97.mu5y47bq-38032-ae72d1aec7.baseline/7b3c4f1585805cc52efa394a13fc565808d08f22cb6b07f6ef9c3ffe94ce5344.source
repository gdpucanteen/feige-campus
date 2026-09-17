/**
 * 课表"今日"信息推算（P1-4: 今日列/当前节次高亮）
 * 节次时间来源: 设置页（settings/index.vue）用户级本地存储 feige-time-schedule:<uid> 的
 * periods 字段（morning/afternoon/evening 三段）；无配置或损坏时回退与设置页一致的默认 8 节。
 */

/** 单节时间（与设置页 periodsMap 结构对齐） */
export interface PeriodTime {
  slot: string
  period: number
  startTime: string
  endTime: string
}

/** 默认节次（同 settings 页内置默认，8 节） */
export const DEFAULT_PERIODS: PeriodTime[] = [
  { slot: 'morning', period: 1, startTime: '08:20', endTime: '09:05' },
  { slot: 'morning', period: 2, startTime: '09:10', endTime: '09:55' },
  { slot: 'morning', period: 3, startTime: '10:15', endTime: '11:00' },
  { slot: 'morning', period: 4, startTime: '11:05', endTime: '11:50' },
  { slot: 'afternoon', period: 5, startTime: '13:30', endTime: '14:15' },
  { slot: 'afternoon', period: 6, startTime: '14:20', endTime: '15:05' },
  { slot: 'evening', period: 7, startTime: '18:30', endTime: '19:15' },
  { slot: 'evening', period: 8, startTime: '19:20', endTime: '20:05' },
]

/** 今日星期（周一=1 … 周日=7，与课表 weekDay 1~7 口径一致） */
export function todayWeekDay(d: Date = new Date()): number {
  const day = d.getDay()
  return day === 0 ? 7 : day
}

/** "HH:mm" → 当日分钟数；非法输入返回 NaN（调用方据其跳过该节） */
export function minutesOf(hhmm: string): number {
  const m = /^(\d{1,2}):(\d{2})$/.exec(String(hhmm || '').trim())
  if (!m) return NaN
  return Number(m[1]) * 60 + Number(m[2])
}

/**
 * 从本地存储的时间表设置解析节次时间列表（按节次升序）。
 * raw 可为对象或 JSON 字符串；缺段/单项字段缺失时逐项容错。
 */
export function parsePeriods(raw: unknown): PeriodTime[] {
  let saved: { periods?: Record<string, unknown> } | null = null
  if (typeof raw === 'string' && raw.trim()) {
    try { saved = JSON.parse(raw) as { periods?: Record<string, unknown> } } catch { saved = null }
  } else if (raw && typeof raw === 'object') {
    saved = raw as { periods?: Record<string, unknown> }
  }
  const buckets = saved?.periods
  if (!buckets || typeof buckets !== 'object') return DEFAULT_PERIODS.map((p) => ({ ...p }))

  const out: PeriodTime[] = []
  for (const slot of Object.keys(buckets)) {
    const list = buckets[slot]
    if (!Array.isArray(list)) continue
    for (const item of list) {
      const it = item as { slot?: string; period?: unknown; startTime?: unknown; endTime?: unknown }
      const period = Number(it?.period)
      if (!Number.isInteger(period) || period <= 0) continue
      if (Number.isNaN(minutesOf(String(it?.startTime))) || Number.isNaN(minutesOf(String(it?.endTime)))) continue
      out.push({
        slot: String(it?.slot || slot),
        period,
        startTime: String(it?.startTime),
        endTime: String(it?.endTime),
      })
    }
  }
  if (out.length === 0) return DEFAULT_PERIODS.map((p) => ({ ...p }))
  return out.sort((a, b) => a.period - b.period)
}

/** 当前正在进行的节次序号；此刻不在任何节次时间段内返回 null */
export function findCurrentPeriod(periods: PeriodTime[], nowMinutes: number): number | null {
  if (Number.isNaN(nowMinutes)) return null
  for (const p of periods) {
    const start = minutesOf(p.startTime)
    const end = minutesOf(p.endTime)
    if (Number.isNaN(start) || Number.isNaN(end)) continue
    if (nowMinutes >= start && nowMinutes <= end) return p.period
  }
  return null
}

/** "HH:mm" 当前时刻的分钟数便捷封装 */
export function nowMinutesOf(d: Date = new Date()): number {
  return d.getHours() * 60 + d.getMinutes()
}
