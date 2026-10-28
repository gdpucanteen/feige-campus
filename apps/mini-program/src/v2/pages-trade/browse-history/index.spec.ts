/**
 * P2-2 浏览足迹页用例（2026-10-28 覆盖率攻坚）：
 *  - 首屏成功：逐 id getListing 回查商品卡（标题/价/封面）渲染；
 *  - 空列表 → 空态；首屏失败 → 错误态可重试；
 *  - getListing 失败的 id → 占位行，不拖垮整列；
 *  - 清空：二次确认后本地清空 + toast；取消则不动；
 *  - 点行进商品详情。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  listBrowseHistory: vi.fn(),
  clearBrowseHistory: vi.fn(),
  getListing: vi.fn(),
  navigateTo: vi.fn(() => Promise.resolve()),
  showModal: vi.fn(() => Promise.resolve({ confirm: true, cancel: false })),
  showToast: vi.fn(),
  useReachBottom: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: { navigateTo: mocks.navigateTo, showModal: mocks.showModal, showToast: mocks.showToast },
  useReachBottom: mocks.useReachBottom,
}))

vi.mock('../../services/api/trade', () => ({
  listBrowseHistory: (...a: unknown[]) => mocks.listBrowseHistory(...a),
  clearBrowseHistory: (...a: unknown[]) => mocks.clearBrowseHistory(...a),
  getListing: (...a: unknown[]) => mocks.getListing(...a),
}))

function listing(id: string, overrides: Record<string, unknown> = {}) {
  return { id, title: `二手${id}`, priceAmountMinor: 5200, mediaIds: ['media-1'], ...overrides }
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.listBrowseHistory.mockResolvedValue({
    items: [{ listingId: 'l1', lastAt: '2026-10-28T01:00:00Z' }],
    nextCursor: null,
    hasMore: false,
  })
  mocks.getListing.mockImplementation((id: string) => Promise.resolve(listing(id)))
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 浏览足迹页', () => {
  it('首屏成功渲染商品卡（标题/价）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('二手l1')
    expect(wrapper.text()).toContain('¥52.00')
    wrapper.unmount()
  })

  it('空列表 → 空态', async () => {
    mocks.listBrowseHistory.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('还没有浏览记录')
    wrapper.unmount()
  })

  it('首屏失败 → 错误态可重试', async () => {
    mocks.listBrowseHistory.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重新加载')
    mocks.listBrowseHistory.mockClear()
    mocks.listBrowseHistory.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    wrapper.unmount()
  })

  it('getListing 失败的 id → 占位行，整列不崩', async () => {
    mocks.getListing.mockRejectedValueOnce(new Error('deleted'))
    const wrapper = await mountPage()
    // 占位行仍渲染（用 listingId 兜底标题）
    expect(wrapper.text()).toContain('l1')
    wrapper.unmount()
  })

  it('确认清空 → 调 clearBrowseHistory + 本地清空 + toast', async () => {
    mocks.clearBrowseHistory.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const clearBtn = wrapper.findAll('button').find((b) => b.text().includes('清空'))
    await clearBtn!.trigger('tap')
    await flushPromises()
    expect(mocks.clearBrowseHistory).toHaveBeenCalled()
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('取消清空 → 不调 clearBrowseHistory', async () => {
    mocks.showModal.mockResolvedValueOnce({ confirm: false, cancel: true })
    const wrapper = await mountPage()
    const clearBtn = wrapper.findAll('button').find((b) => b.text().includes('清空'))
    await clearBtn!.trigger('tap')
    await flushPromises()
    expect(mocks.clearBrowseHistory).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('点行进商品详情', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-history__row').trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining('listingId=l1') }))
    wrapper.unmount()
  })
})
