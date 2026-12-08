/**
 * 用户成长页用例（2026-10-28 覆盖率攻坚）：
 *  - 首屏成功：积分/等级/进度、连续签到、好评率、积分流水；
 *  - 无评价 → "暂无评价"空态，不把 0% 当事实；
 *  - 签到成功 → 今日已签 + toast + 刷新积分流水；409 → 视为今日已签不报错；
 *  - 加载更多流水；首屏失败 → 页级错误态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const mocks = vi.hoisted(() => ({
  getMyPoints: vi.fn(),
  getMyPointsLog: vi.fn(),
  signInToday: vi.fn(),
  getMyRating: vi.fn(),
  showToast: vi.fn(),
  navigateTo: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: { showToast: mocks.showToast, navigateTo: mocks.navigateTo } }))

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
  return { totalPoints: 1280, levelLabel: 'Lv.3', pointsToNext: 220, levelProgressPercent: 42, ...overrides }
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

  /**
   * 7.补.80：流水行必须带增减值。
   *
   * 契约 PointsLogEntry.delta 是有符号整数，页面原先只画了「原因 + 日期」，
   * 用户看不出这一条是加分还是扣分（数据态实拍发现）。断言三件事：
   * 正数带 `+`、负数用 U+2212 真减号、两条各挂对应的文本档（success / danger）。
   */
  it('流水行显示带符号的增减值，并区分加/扣两档颜色', async () => {
    mocks.getMyPointsLog.mockResolvedValue(
      logPage([
        { id: 'l1', reason: 'POST', delta: 10, createdAt: '2026-10-20T00:00:00Z' },
        { id: 'l2', reason: 'REDEEM', delta: -300, createdAt: '2026-10-20T00:00:00Z' },
      ]),
    )
    const wrapper = await mountPage()
    const deltas = wrapper.findAll('.v2-growth__log-delta')
    expect(deltas).toHaveLength(2)
    expect(deltas[0].text()).toBe('+10')
    expect(deltas[0].classes()).toContain('v2-growth__log-delta--plus')
    expect(deltas[1].text()).toBe('\u2212300')
    expect(deltas[1].classes()).toContain('v2-growth__log-delta--minus')
    wrapper.unmount()
  })

  it('等级进度来自服务端 levelProgressPercent，不再使用硬编码 35%', async () => {    mocks.getMyPoints.mockResolvedValue(points({ levelProgressPercent: 73 }))
    const wrapper = await mountPage()
    const fill = wrapper.find('.v2-growth__progress-fill')
    expect(fill.exists()).toBe(true)
    expect(String(fill.attributes('style'))).toContain('73%')
    expect(String(fill.attributes('style'))).not.toContain('35%')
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
    const more = wrapper.findAll('.feige-more').find((b) => b.text().includes('加载'))
    expect(more).toBeTruthy()
    await more!.trigger('tap')
    await flushPromises()
    expect(mocks.getMyPointsLog).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('积分商城入口（V135）：卡片有文案，点了真的跳到兑换页', async () => {
    const wrapper = await mountPage()
    const entry = wrapper.findAll('.v2-growth__tasks-entry')
      .find((card) => card.text().includes('去兑换'))
    expect(entry, '成长页没有积分商城入口').toBeTruthy()
    expect(entry!.text()).toContain('到店报核销码')
    await entry!.trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/rewards/index' })
    wrapper.unmount()
  })

  it('积分流水的兑换原因出中文，不裸奔枚举', async () => {
    mocks.getMyPointsLog.mockResolvedValue(logPage([
      logRow('r1', 'REDEEM'),
      logRow('r2', 'REDEEM_REFUND'),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('积分兑换')
    expect(wrapper.text()).toContain('兑换撤销退回')
    expect(wrapper.text()).not.toContain('REDEEM_REFUND')
    wrapper.unmount()
  })

  it('未登记原因直出原枚举，不误标成"平台调整"', async () => {
    mocks.getMyPointsLog.mockResolvedValue(logPage([logRow('r-x', 'FUTURE_REASON')], false))
    const wrapper = await mountPage()
    const labels = wrapper.findAll('.v2-growth__log-reason').map((node) => node.text())
    expect(labels).toEqual(['FUTURE_REASON'])
    expect(wrapper.text()).not.toContain('平台调整')
    wrapper.unmount()
  })

  /**
   * 词表钉：分母直接取自契约的 PointsLogEntry.reason 枚举，不在测试里手抄一份。
   * 后端新增一档而页面标签表没跟上时，reasonLabel 直出原 reason 枚举、不再兜底成"平台调整"；
   * 这条判据把"看起来正常"的撞标签当场抓出来（V134 的 TASK_REWARD 就是这么漏的）。
   */
  it('契约里每一档积分原因都渲染出各自标签，既不兜底也不撞车', async () => {
    const yaml = readFileSync(`${process.cwd()}/../../packages/api-contract/openapi.yaml`, 'utf8')
    const match = yaml.match(/reason:\s*\n\s*type: string\s*\n\s*enum: \[([^\]]+)\]/)
    expect(match, '契约里找不到 PointsLogEntry.reason 的枚举行（格式变了要同步这条判据）').toBeTruthy()
    const reasons = (match?.[1] ?? '').split(',').map((value) => value.trim()).filter(Boolean)
    expect(reasons.length).toBeGreaterThanOrEqual(13)

    mocks.getMyPointsLog.mockResolvedValue(logPage(reasons.map((reason, index) => logRow(`r-${index}`, reason))))
    const wrapper = await mountPage()
    const labels = wrapper.findAll('.v2-growth__log-reason').map((node) => node.text())

    expect(labels).toHaveLength(reasons.length)
    reasons.forEach((reason, index) => {
      if (reason === 'ADMIN_ADJUST') return
      expect(labels[index], `${reason} 落到了兜底标签`).not.toBe('平台调整')
    })
    // 两条原因共用一个标签同样是漏配（兜底值就是这样撞上的）
    expect(new Set(labels).size, `标签彼此撞车：${labels.join(' / ')}`).toBe(labels.length)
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
