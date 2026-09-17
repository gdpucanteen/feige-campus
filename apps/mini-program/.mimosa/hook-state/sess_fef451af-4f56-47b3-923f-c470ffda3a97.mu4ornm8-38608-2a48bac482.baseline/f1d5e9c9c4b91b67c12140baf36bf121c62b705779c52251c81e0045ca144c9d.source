/**
 * 跑腿详情页 v7-r2 M-1 修复回归
 * 双向评价在 errand-rate 页提交后仅 navigateBack，本页须在 useDidShow 时重拉详情+评价列表，
 * 避免 hasRated/评价区块陈旧；首次进入的 show 与 useLoad 重叠时不重复请求（loading 守卫）。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

const mockTaro = {
  showToast: vi.fn(),
  showModal: vi.fn(),
  navigateTo: vi.fn(),
  navigateBack: vi.fn(),
  previewImage: vi.fn(),
  chooseImage: vi.fn(),
  showLoading: vi.fn(),
  hideLoading: vi.fn(),
}
const hooks: { load: Array<(opts?: Record<string, string>) => void>; show: Array<() => void> } = {
  load: [],
  show: [],
}
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useLoad: (cb: (opts?: Record<string, string>) => void) => { hooks.load.push(cb) },
  useDidShow: (cb: () => void) => { hooks.show.push(cb) },
  useShareAppMessage: () => undefined,
  useShareTimeline: () => undefined,
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const mockDetail = vi.fn()
const mockRatings = vi.fn()
vi.mock('@/services/api', () => ({
  errandApi: {
    detail: mockDetail,
    ratings: mockRatings,
    accept: vi.fn(),
    finish: vi.fn(),
    uploadEvidence: vi.fn(),
    cancel: vi.fn(),
    appeal: vi.fn(),
    myOrders: vi.fn(),
  },
  ossApi: { uploadImage: vi.fn() },
}))

const authState = { schoolId: 1, user: { id: 'u1' } }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => authState,
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))
vi.mock('@/components/ShareButton.vue', () => ({
  default: { template: '<button class="share-stub" />' },
}))

/** 当前用户 u1 = 骑手（applicantId），发布者为 pub */
const DETAIL = {
  id: 'o1',
  publisherId: 'pub',
  applicantId: 'u1',
  orderTitle: '代取快递',
  orderCost: 5,
  orderState: 5,
  orderContent: '帮忙取件',
  orderStartPlace: 'A',
  orderEndPlace: 'B',
  orderContact: '微信',
  orderDeadline: '2026-01-01T00:00:00',
}

/** 挂载并触发 useLoad；真机时序 onShow 紧跟 onLoad 同步触发（此时首个请求尚未返回） */
const mountPage = async () => {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default)
  hooks.load.forEach((cb) => cb({ id: 'o1' }))
  hooks.show.forEach((cb) => cb())
  await flushPromises()
  return wrapper
}

describe('errand-detail 评价返回刷新（v7-r2 M-1）', () => {
  beforeEach(() => {
    hooks.load = []
    hooks.show = []
    mockDetail.mockResolvedValue(DETAIL)
    mockRatings.mockResolvedValue([])
  })

  it('首次进入: useLoad 加载详情+评价，重叠的首次 show 因 loading 守卫不重复请求', async () => {
    const w = await mountPage()

    expect(mockDetail).toHaveBeenCalledTimes(1)
    expect(mockRatings).toHaveBeenCalledTimes(1)
    // 骑手视角、未评价 → "评价发布者"入口可见
    expect(w.findAll('button.detail__btn').map((b) => b.text())).toContain('评价发布者')
    w.unmount()
  })

  it('评价页返回（再次 show）: 重拉详情与评价，已评价后入口隐藏且评价区块展示', async () => {
    const w = await mountPage()
    expect(mockDetail).toHaveBeenCalledTimes(1)
    expect(w.findAll('button.detail__btn').map((b) => b.text())).toContain('评价发布者')

    // 模拟: 用户在 errand-rate 提交成功 → navigateBack → 本页 onShow
    mockRatings.mockResolvedValueOnce([{ id: 'r1', orderId: 'o1', raterId: 'u1', rateeId: 'pub', score: 5 }])
    hooks.show.forEach((cb) => cb())
    await flushPromises()

    expect(mockDetail).toHaveBeenCalledTimes(2)
    expect(mockRatings).toHaveBeenCalledTimes(2)
    expect(w.findAll('button.detail__btn').map((b) => b.text())).not.toContain('评价发布者')
    expect(w.text()).toContain('订单评价')
    w.unmount()
  })
})
