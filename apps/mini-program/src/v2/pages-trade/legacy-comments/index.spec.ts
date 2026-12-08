import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { taro, api } = vi.hoisted(() => ({
  taro: { getCurrentInstance: vi.fn(), showModal: vi.fn(), showToast: vi.fn(), navigateTo: vi.fn() },
  api: { listMyLegacyAnonymousComments: vi.fn(), deleteListingComment: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => api)

async function mountPage() {
  const page = await import('./index.vue')
  const wrapper = mount(page.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.showModal.mockResolvedValue({ confirm: true })
  api.listMyLegacyAnonymousComments.mockResolvedValue({
    items: [{ id: 'comment-1', listingId: 'listing-1', body: '旧匿名留言', anonymous: true,
      author: { authorId: 'me' }, createdAt: '2026-01-01T00:00:00Z' }],
    nextCursor: 'comment-1', hasMore: false,
  })
  api.deleteListingComment.mockResolvedValue(undefined)
})

describe('历史匿名商品留言自助管理', () => {
  it('仅展示服务端返回的本人匿名历史，删除确认后调用本人软删并移除卡片', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('旧匿名留言')
    expect(wrapper.text()).toContain('仅本人可见')

    const vm = wrapper.vm as unknown as { openListing: (id: string) => void }
    vm.openListing('listing-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/secondhand-order/index?listingId=listing-1',
    })

    await wrapper.find('.v2-legacy-comments__delete').trigger('tap')
    await flushPromises()
    expect(taro.showModal).toHaveBeenCalled()
    expect(api.deleteListingComment).toHaveBeenCalledWith('comment-1')
    expect(wrapper.text()).not.toContain('旧匿名留言')
    wrapper.unmount()
  })

  it('保留游标加载更多并报告读取失败，不伪造空列表', async () => {
    api.listMyLegacyAnonymousComments.mockRejectedValueOnce(new Error('offline'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('历史留言加载失败，请重试')
    expect(wrapper.find('.v2-legacy-comments__empty').exists()).toBe(false)
    wrapper.unmount()
  })
})
