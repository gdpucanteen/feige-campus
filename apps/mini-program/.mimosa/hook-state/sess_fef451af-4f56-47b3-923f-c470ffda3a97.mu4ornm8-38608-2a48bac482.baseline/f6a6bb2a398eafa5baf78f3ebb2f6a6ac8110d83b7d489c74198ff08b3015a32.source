import { describe, expect, it, vi, afterEach } from 'vitest'
import { createCountdownTicker, getCountdownText } from './countdown-ticker'

describe('createCountdownTicker', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('multiple targets share one interval and stop releases it', () => {
    vi.useFakeTimers()
    const now = new Date('2026-01-01T00:00:00.000Z').getTime()
    vi.setSystemTime(now)
    const targets = [
      { id: 'a', endTime: '2026-01-01T00:00:02.000Z' },
      { id: 'b', endTime: '2025-12-31T23:59:59.000Z' },
    ]
    const updates: Record<string, string> = {}
    const ticker = createCountdownTicker(
      () => targets,
      (id, value) => { updates[id] = value.text },
      () => Date.now(),
    )

    ticker.start()
    ticker.start()
    expect(vi.getTimerCount()).toBe(1)
    expect(updates).toEqual({ a: '00:00:02', b: '已结束' })

    vi.advanceTimersByTime(1000)
    expect(updates.a).toBe('00:00:01')
    ticker.stop()
    expect(vi.getTimerCount()).toBe(0)
  })

  it('renders the shared view model and keeps a stable placeholder when absent', () => {
    expect(getCountdownText({
      days: '00', hours: '00', minutes: '00', seconds: '07', text: '00:00:07',
    })).toBe('00:00:07')
    expect(getCountdownText(undefined)).toBe('00:00:00')
  })

  it('does not keep an interval alive when the page has no countdown blocks', () => {
    vi.useFakeTimers()
    const ticker = createCountdownTicker(() => [], () => undefined)
    ticker.start()
    expect(vi.getTimerCount()).toBe(0)
  })
})
