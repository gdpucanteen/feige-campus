/**
 * 我的订单页 v7-r2 M-1 修复回归
 * 骑手在 errand-rate 页提交"评价发布者"后仅 navigateBack，本页此前仅下拉刷新可救；
 * 修复后 useDidShow 重拉当前 tab 第一页；首次进入的 show 与 useLoad 重叠时不重复请求（loading 守卫）。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

const mockTaro = {
  showToast: vi.fn(),
  stopPullDownRefresh: vi.fn(),
  navigateTo: vi.fn(),
  showModal: vi.fn(),
}
const hooks: {
  load: Array<(opts?: Record<string, string>) => void>
  show: Array<() => void>
  pull: Array<() => void>
} = { load: [], show: [], pull: [] }
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useLoad: (cb: (opts?: Record<string, string>) => void) => { hooks.load.push(cb) },
  useDidShow: (cb: () => void) => { hooks.show.push(cb) },
  usePullDownRefresh: (cb: () => void) => { hooks.pull.push(cb) },
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const mockMyOrders = vi.fn()
vi.mock('@/services/api', () => ({
  errandApi: {
    myOrders: mockMyOrders,
    cancel: vi.fn(),
    finish: vi.fn(),
    appeal: vi.fn(),
    detail: vi.fn(),
    ratings: vi.fn(),
    accept: vi.fn(),
    uploadEvidence: vi.fn(),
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

/** tab=1（我的接取）下的已完成单 → "评价发布者"入口 */
const ORDER = { id: 'o1', orderState: 5, orderTitle: '代取快递', orderCost: 5 }

/** 挂载并触发 useLoad(tab=1)；真机时序 onShow 紧跟 onLoad 同步触发（首个请求尚未返回） */
const mountPage = async () => {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { stubs: { 'scroll-view': { template: '<div><slot /></div>' } } },
  })
  hooks.load.forEach((cb) => cb({ tab: '1' }))
  hooks.show.forEach((cb) => cb())
  await flushPromises()
  return wrapper
}

describe('my-orders 评价返回刷新（v7-r2 M-1）', () => {
  beforeEach(() => {
    hooks.load = []
    hooks.show = []
    hooks.pull = []
    mockMyOrders.mockResolvedValue({ list: [ORDER] })
  })

  it('首次进入: useLoad 加载列表，重叠的首次 show 因 loading 守卫不重复请求', async () => {
    const w = await mountPage()

    expect(mockMyOrders).toHaveBeenCalledTimes(1)
    expect(mockMyOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 1, page: 1 }))
    expect(w.text()).toContain('评价发布者')
    w.unmount()
  })

  it('评价页返回（再次 show）: 重拉当前 tab 第一页，列表与入口不陈旧', async () => {
    const w = await mountPage()
    expect(mockMyOrders).toHaveBeenCalledTimes(1)

    hooks.show.forEach((cb) => cb())
    await flushPromises()

    expect(mockMyOrders).toHaveBeenCalledTimes(2)
    expect(mockMyOrders).toHaveBeenLastCalledWith(expect.objectContaining({ role: 1, page: 1 }))
    expect(w.text()).toContain('代取快递')
    expect(w.text()).toContain('评价发布者')
    w.unmount()
  })

  it('useDidShow 与下拉刷新并存且互不干扰（守卫去重）', async () => {
    const w = await mountPage()

    hooks.pull.forEach((cb) => cb())
    await flushPromises()
    // 下拉刷新走自己的 loadData(1) + stopPullDownRefresh，show 已被守卫去重
    expect(mockTaro.stopPullDownRefresh).toHaveBeenCalled()
    expect(mockMyOrders).toHaveBeenCalledTimes(2)
    w.unmount()
  })
})
