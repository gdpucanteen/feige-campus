import { describe, expect, it } from 'vitest'
import { clearCrashReport, crashReport, recordCrash } from './crash-buffer'

describe('crash-buffer（全局错误环形缓冲）', () => {
  it('记录 Error 与非 Error 值，带来源与时间戳', () => {
    clearCrashReport()
    recordCrash('vue.errorHandler', new TypeError('boom'))
    recordCrash('onUnhandledRejection', 'rejected reason')
    const report = crashReport()
    expect(report).toHaveLength(2)
    expect(report[0]).toContain('[vue.errorHandler] TypeError: boom')
    expect(report[1]).toContain('[onUnhandledRejection] rejected reason')
    expect(report[0]).toMatch(/^\d{4}-\d{2}-\d{2}T/)
  })

  it('超过 50 条丢弃最旧（环形）', () => {
    clearCrashReport()
    for (let index = 0; index < 55; index += 1) recordCrash('t', index)
    const report = crashReport()
    expect(report).toHaveLength(50)
    expect(report[0]).toContain('[t] 5')
    expect(report[49]).toContain('[t] 54')
  })
})
