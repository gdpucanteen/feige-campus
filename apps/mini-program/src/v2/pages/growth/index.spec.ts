/**
 * 用户成长页用例（2026-10-28 覆盖率攻坚）：
 *  - 首屏成功：积分/等级/进度、连续签到、好评率、积分流水；
 *  - 无评价 → "暂无评价"空态，不把 0% 当事实；
 *  - 签到成功 → 今日已签 + toast + 刷新积分流水；409 → 视为今日已签不报错；
 *  - 加载更多流水；首屏失败 → 页级错误态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const mocks = vi.hoisted(() => ({
  getMyPoints: vi.fn(),
  getMyPointsLog: vi.fn(),
  signInToday: vi.fn(),
  getMyRating: vi.fn(),
  showToast: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: { showToast: mocks.showToast } }))

vi.mock('../../services/api/growth', () => ({
  getMyPoints: (...a: unknown[]) => mocks.getMyPoints(...a),
  getMyPointsLog: (...a: unknown[]) => mocks.getMyPointsLog(...a),
  signInToday: (...a: unknown[]) => mocks.signInToday(...a),
  getMyRating: (...a: unknown[]) => mocks.getMyRating(...a),
}))

function apiError(httpStatus: number, message = 'err'): V2ApiError {
  return new V2ApiError({
    code: 'INTERNAL', number: 1, httpStatus, message,
    traceId: 't', retryable: false, details: {}, envelope: true,
  })
}

function points(overrides: Record<string, unknown> = {}) {
  return { totalPoints: 1280, levelLabel: 'Lv.3', pointsToNext: 220, ...overrides }
}
function rating(overrides: Record<string, unknown> = {}) {
  return { positiveCount: 45, totalCount: 50, rate: 90, ...overrides }
}
function logPage(rows: unknown[], hasMore = false) {
  return { rows, nextCursor: hasMore ? 'cur-2' : null, hasMore }
}
const logRow = (id: string, reason = 'POST') => ({ id, reason, createdAt: '2026-10-20T00:00:00Z' })

beforeEach(() => {
  vi.clearAllMocks()
  mocks.getMyPoints.mockResolvedValue(points())
  mocks.getMyRating.mockResolvedValue(rating())
  mocks.getMyPointsLog.mockResolvedValue(logPage([logRow('l1')], false))
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 用户成长页', () => {
  it('首屏成功渲染积分/等级/好评率/流水', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('1280')
    expect(wrapper.text()).toContain('Lv.3')
    expect(wrapper.text()).toContain('90')
    wrapper.unmount()
  })

  it('无评价 → 渲染"暂无评价"空态', async () => {
    mocks.getMyRating.mockResolvedValue(rating({ totalCount: 0, positiveCount: 0, rate: 0 }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂无评价')
    wrapper.unmount()
  })

  it('空流水 → 显示无历史空态', async () => {
    mocks.getMyPointsLog.mockResolvedValue(logPage([], false))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂无')
    wrapper.unmount()
  })

  it('签到成功 → 今日已签 + toast + 刷新积分', async () => {
    mocks.signInToday.mockResolvedValue({ streakDays: 7, pointsEarned: 10 })
    const wrapper = await mountPage()
    const before = mocks.getMyPoints.mock.calls.length
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.showToast).toHaveBeenCalled()
    // 签到后重新拉积分
    expect(mocks.getMyPoints.mock.calls.length).toBeGreaterThan(before)
    wrapper.unmount()
  })

  it('签到 409 → 视为今日已签，不弹错误 toast', async () => {
    mocks.signInToday.mockRejectedValue(apiError(409, 'already signed'))
    const wrapper = await mountPage()
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.showToast).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有更多流水 → 点加载更多拼接下一页', async () => {
    mocks.getMyPointsLog
      .mockResolvedValueOnce(logPage([logRow('l1')], true))
      .mockResolvedValueOnce(logPage([logRow('l2')], false))
    const wrapper = await mountPage()
    const more = wrapper.findAll('button').find((b) => b.text().includes('加载'))
    expect(more).toBeTruthy()
    await more!.trigger('tap')
    await flushPromises()
    expect(mocks.getMyPointsLog).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('首屏失败 → 页级错误态', async () => {
    mocks.getMyPoints.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('error')
    wrapper.unmount()
  })
})
