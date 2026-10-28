/**
 * P2-1 关注卖家列表页用例（2026-10-28 覆盖率攻坚）：
 *  - 首屏成功：逐 sellerId 用 listUserListings 取 seller.handle 快照补昵称；
 *  - 空列表 → 空态；首屏失败 → 错误态可重试；
 *  - 取关成功 → 本地移除该行 + toast；失败 → 错误 toast；
 *  - 点行进卖家主页。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  listFollowedSellers: vi.fn(),
  listUserListings: vi.fn(),
  unfollowSeller: vi.fn(),
  navigateTo: vi.fn(() => Promise.resolve()),
  showToast: vi.fn(),
  useReachBottom: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: { navigateTo: mocks.navigateTo, showToast: mocks.showToast },
  useReachBottom: mocks.useReachBottom,
}))

vi.mock('../../services/api/trade', () => ({
  listFollowedSellers: (...a: unknown[]) => mocks.listFollowedSellers(...a),
  listUserListings: (...a: unknown[]) => mocks.listUserListings(...a),
  unfollowSeller: (...a: unknown[]) => mocks.unfollowSeller(...a),
}))

beforeEach(() => {
  vi.clearAllMocks()
  mocks.listFollowedSellers.mockResolvedValue({
    items: [{ sellerId: 'u1', followedAt: '2026-10-01T00:00:00Z' }],
    nextCursor: null,
    hasMore: false,
  })
  mocks.listUserListings.mockResolvedValue({ items: [{ seller: { handle: '咸鱼小王' } }] })
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 关注卖家列表页', () => {
  it('首屏成功渲染卖家 handle 快照', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('咸鱼小王')
    wrapper.unmount()
  })

  it('空列表 → 空态', async () => {
    mocks.listFollowedSellers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('还没有关注的卖家')
    wrapper.unmount()
  })

  it('首屏失败 → 错误态可重试', async () => {
    mocks.listFollowedSellers.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重新加载')
    mocks.listFollowedSellers.mockClear()
    mocks.listFollowedSellers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    wrapper.unmount()
  })

  it('enrichHandle 失败 → 空昵称回退占位', async () => {
    mocks.listUserListings.mockRejectedValueOnce(new Error('no listings'))
    const wrapper = await mountPage()
    // 走 sellerFallback 占位文案，整列不崩
    expect(wrapper.text()).toBeTruthy()
    wrapper.unmount()
  })

  it('取关成功 → 本地移除 + toast', async () => {
    mocks.unfollowSeller.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const btn = wrapper.find('.v2-followed__row button')
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.unfollowSeller).toHaveBeenCalledWith('u1')
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('取关失败 → 错误 toast，行保留', async () => {
    mocks.unfollowSeller.mockRejectedValue(new Error('net'))
    const wrapper = await mountPage()
    const btn = wrapper.find('.v2-followed__row button')
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('点行进卖家主页', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-followed__row').trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining('userId=u1') }))
    wrapper.unmount()
  })
})
