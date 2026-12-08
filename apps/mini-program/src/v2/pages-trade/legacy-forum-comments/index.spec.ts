import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { taro, api } = vi.hoisted(() => ({
  taro: { showModal: vi.fn(), showToast: vi.fn(), navigateTo: vi.fn(), getStorageSync: vi.fn(), setStorageSync: vi.fn() },
  api: { listMyLegacyAnonymousComments: vi.fn(), deleteComment: vi.fn(), republishLegacyAnonymousComment: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => api)

async function mountPage() {
  const page = await import('./index.vue')
  const wrapper = mount(page.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.showModal.mockResolvedValue({ confirm: true })
  taro.getStorageSync.mockReturnValue('repost-key-12345678')
  api.listMyLegacyAnonymousComments.mockResolvedValue({ items: [{ id: 'comment-1', contentId: 'content-1',
    rootId: 'comment-1', body: '历史匿名回复', status: 'VISIBLE', createdAt: '2026-01-01T00:00:00Z' }],
  nextCursor: null, hasMore: false })
  api.deleteComment.mockResolvedValue(undefined)
  api.republishLegacyAnonymousComment.mockResolvedValue({ id: 'comment-public-1' })
})

describe('论坛历史匿名评论作者自助处置', () => {
  it('展示本人记录，链接到承载帖子，并在确认后删除', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('历史匿名回复')
    expect(wrapper.text()).toContain('仅本人可见')

    const vm = wrapper.vm as unknown as { openContent: (id: string) => void }
    vm.openContent('content-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=content-1' })

    await wrapper.find('.v2-legacy-forum-comments__card button:last-child').trigger('tap')
    await flushPromises()
    expect(api.deleteComment).toHaveBeenCalledWith('comment-1')
    expect(wrapper.text()).not.toContain('历史匿名回复')
    wrapper.unmount()
  })

  it('读取失败显示错误和重试状态，不伪装为空列表', async () => {
    api.listMyLegacyAnonymousComments.mockRejectedValueOnce(new Error('offline'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('历史评论加载失败，请重试')
    expect(wrapper.find('.v2-legacy-forum-comments__empty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('作者明确确认后把历史匿名回复作为新的实名主评论发布', async () => {
    const wrapper = await mountPage()
    const buttons = wrapper.findAll('.v2-legacy-forum-comments__card button')
    const repost = buttons.find(button => button.text().includes('实名发布'))
    expect(repost).toBeDefined()
    await repost!.trigger('tap')
    await flushPromises()

    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      content: expect.stringContaining('新的实名主评论'),
    }))
    expect(api.republishLegacyAnonymousComment).toHaveBeenCalledWith('comment-1',
      { idempotencyKey: 'repost-key-12345678' })
    expect(wrapper.text()).toContain('历史匿名回复')
    wrapper.unmount()
  })

  it('平台隐藏的历史评论不提供实名重发入口', async () => {
    api.listMyLegacyAnonymousComments.mockResolvedValueOnce({ items: [{ id: 'comment-2', contentId: 'content-1',
      rootId: 'comment-2', body: '被平台隐藏', status: 'POLICY_HIDDEN', createdAt: '2026-01-01T00:00:00Z' }],
    nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('被平台隐藏')
    expect(wrapper.findAll('.v2-legacy-forum-comments__card button').some(button => button.text().includes('实名发布'))).toBe(false)
    wrapper.unmount()
  })
})
