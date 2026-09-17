/**
 * 抽奖页 v7-r2 修复回归
 * - L-1: prizes() 失败独立降级（空列表+提示），不拖垮 Promise.all → 参与态/结果仍渲染
 * - L-2: deadline 截止窗口 — 已过截止禁用参与 + 点击提示"活动已截止"；未截止可正常参与
 * v8-r3 C 表 P0 分享补齐
 * - S-1: 开奖前分享"邀请参与"，path/query 带 lotteryId（落地页 useLoad 已接 lotteryId）
 * - S-2: 开奖后中奖者分享"我中了xx奖"——核销码（verifyCode）绝不进分享内容
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

// ============ Mock Taro ============
const mockTaro = {
  showToast: vi.fn(),
}
interface SharePayload { title: string; path?: string; query?: string }
const hooks: {
  load: Array<(opts?: Record<string, string>) => void>
  share: Array<() => SharePayload>
  timeline: Array<() => SharePayload>
} = { load: [], share: [], timeline: [] }
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useLoad: (cb: (opts?: Record<string, string>) => void) => { hooks.load.push(cb) },
  useShareAppMessage: (cb: () => SharePayload) => { hooks.share.push(cb) },
  useShareTimeline: (cb: () => SharePayload) => { hooks.timeline.push(cb) },
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const mockPrizes = vi.fn()
const mockCheckParticipated = vi.fn()
const mockMyResult = vi.fn()
const mockParticipate = vi.fn()
vi.mock('@/services/api', () => ({
  lotteryApi: {
    prizes: mockPrizes,
    checkParticipated: mockCheckParticipated,
    myResult: mockMyResult,
    participate: mockParticipate,
    winners: vi.fn(),
    verifyPrize: vi.fn(),
  },
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))

const RESULT_BASE = { lotteryId: 'L1', activityState: 0, participated: false, isWinner: false }

/** 挂载并触发 useLoad（options.lotteryId 路径，当前仓内唯一入口） */
const mountPage = async () => {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default)
  hooks.load.forEach((cb) => cb({ lotteryId: 'L1' }))
  await flushPromises()
  return wrapper
}

describe('lottery 页分享卡片（v8-r3 C 表 P0）', () => {
  beforeEach(() => {
    hooks.load = []
    hooks.share = []
    hooks.timeline = []
    mockPrizes.mockResolvedValue([{ prizeName: '一等奖', prizeImage: '' }])
    mockCheckParticipated.mockResolvedValue({ participated: false })
    mockMyResult.mockResolvedValue({ ...RESULT_BASE, deadline: '2999-01-01T00:00:00' })
    mockParticipate.mockResolvedValue(undefined)
  })

  it('S-1: 开奖前分享"邀请参与"，path/query 带 lotteryId', async () => {
    const w = await mountPage()

    expect(hooks.share).toHaveLength(1)
    expect(hooks.timeline).toHaveLength(1)
    const card = hooks.share[0]()
    expect(card.title).toContain('参与')
    expect(card.path).toBe('/package_misc/pages/lottery/index?lotteryId=L1')
    const timeline = hooks.timeline[0]()
    expect(timeline.title).toContain('参与')
    expect(timeline.query).toBe('lotteryId=L1')
    w.unmount()
  })

  it('S-2: 开奖后中奖者分享"我中了xx奖"，核销码绝不进分享内容', async () => {
    mockMyResult.mockResolvedValue({
      ...RESULT_BASE,
      activityState: 1,
      isWinner: true,
      prizeName: '一等奖',
      verifyCode: '123456',
      drawTime: '2026-01-02T00:00:00',
    })

    const w = await mountPage()

    const card = hooks.share[0]()
    expect(card.title).toContain('一等奖')
    expect(card.title).not.toContain('123456')
    expect(card.path).toBe('/package_misc/pages/lottery/index?lotteryId=L1')
    const timeline = hooks.timeline[0]()
    expect(timeline.title).toContain('一等奖')
    expect(timeline.title).not.toContain('123456')
    expect(timeline.query).toBe('lotteryId=L1')
    w.unmount()
  })

  it('S-2: 开奖后未中奖走邀请/中性文案，不泄露核销状态', async () => {
    mockMyResult.mockResolvedValue({
      ...RESULT_BASE,
      activityState: 1,
      isWinner: false,
      verifyCode: undefined,
    })

    const w = await mountPage()

    const card = hooks.share[0]()
    expect(card.title).not.toContain('我中了')
    expect(card.path).toBe('/package_misc/pages/lottery/index?lotteryId=L1')
    w.unmount()
  })
})

describe('lottery 页 v7-r2 修复', () => {
  beforeEach(() => {
    hooks.load = []
    mockPrizes.mockResolvedValue([{ prizeName: '一等奖', prizeImage: '' }])
    mockCheckParticipated.mockResolvedValue({ participated: false })
    mockMyResult.mockResolvedValue({ ...RESULT_BASE, deadline: '2999-01-01T00:00:00' })
    mockParticipate.mockResolvedValue(undefined)
  })

  it('L-1: prizes 失败降级为空列表+提示，不阻断参与态/结果渲染，仍可参与', async () => {
    mockPrizes.mockRejectedValue(new Error('网络错误'))

    const w = await mountPage()

    // 降级提示
    expect(mockTaro.showToast).toHaveBeenCalledWith({ title: '奖品列表加载失败', icon: 'none' })
    // 奖品列表为空（占位文案），但状态条（myResult）与参与入口照常渲染
    expect(w.text()).toContain('暂无奖品信息')
    expect(w.find('.lottery-page__status').exists()).toBe(true)
    expect(w.text()).toContain('点击参与抽奖')

    // 参与链路未被破坏
    await w.find('.lottery-page__pointer').trigger('tap')
    await flushPromises()
    expect(mockParticipate).toHaveBeenCalledWith('L1')
    w.unmount()
  })

  it('L-2: 已过截止（自动开奖未执行窗口）指针显示"已截止"，点击提示且不发参与请求', async () => {
    mockMyResult.mockResolvedValue({ ...RESULT_BASE, deadline: '2020-01-01T00:00:00' })

    const w = await mountPage()

    expect(w.find('.lottery-page__pointer-text').text()).toContain('已截止')
    expect(w.text()).toContain('活动已截止，等待开奖')

    mockTaro.showToast.mockClear()
    await w.find('.lottery-page__pointer').trigger('tap')
    await flushPromises()
    expect(mockTaro.showToast).toHaveBeenCalledWith({ title: '活动已截止', icon: 'none' })
    expect(mockParticipate).not.toHaveBeenCalled()
    w.unmount()
  })

  it('L-2: 未过截止可正常参与（禁用链路不误伤）', async () => {
    const w = await mountPage()

    expect(w.find('.lottery-page__pointer-text').text()).toContain('参与')
    await w.find('.lottery-page__pointer').trigger('tap')
    await flushPromises()
    expect(mockParticipate).toHaveBeenCalledTimes(1)
    expect(mockTaro.showToast).toHaveBeenCalledWith({ title: '参与成功', icon: 'success' })
    w.unmount()
  })

  it('L-2: 已开奖时即使 deadline 已过也不提示"已截止"（状态优先级正确）', async () => {
    mockMyResult.mockResolvedValue({
      ...RESULT_BASE,
      activityState: 1,
      deadline: '2020-01-01T00:00:00',
      drawTime: '2020-01-02T00:00:00',
    })

    const w = await mountPage()

    expect(w.find('.lottery-page__pointer-text').text()).toContain('已开奖')
    mockTaro.showToast.mockClear()
    await w.find('.lottery-page__pointer').trigger('tap')
    await flushPromises()
    expect(mockTaro.showToast).not.toHaveBeenCalled()
    expect(mockParticipate).not.toHaveBeenCalled()
    w.unmount()
  })
})
