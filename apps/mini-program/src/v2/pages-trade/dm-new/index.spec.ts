/**
 * V2 新消息发起页用例（Threads /messages/new 同型）：防抖搜索进 GET /users、
 * 空前缀回空态、选中即开会话（source=SEARCH）并 redirectTo 会话、准入拒绝如实报错。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    redirectTo: vi.fn(),
  },
  contentApi: {
    searchUsers: vi.fn(() => Promise.resolve({ items: [] as unknown[], hasMore: false, nextCursor: null })),
    createDmConversation: vi.fn(() => Promise.resolve({ id: 'conv-1' })),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
}))
vi.mock('../../services/api/content', () => contentApi)

function user(userId: string, handle: string) {
  return { userId, handle }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
})

describe('v2 新消息发起页', () => {
  it('搜索进 GET /users（query 前缀）；命中渲染昵称', async () => {
    contentApi.searchUsers.mockResolvedValueOnce({
      items: [user('u-1', 'yuki_12_13')],
      hasMore: false,
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      keyword: string
      search: () => Promise<void>
      state: string
    }
    vm.keyword = 'yuki'
    await vm.search()
    expect(contentApi.searchUsers).toHaveBeenCalledWith({ query: 'yuki', cursor: undefined, limit: 20 })
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('yuki_12_13')
    wrapper.unmount()
  })

  it('搜索失败：error 态展示服务端文案', async () => {
    contentApi.searchUsers.mockRejectedValueOnce(new V2ApiError({
      code: 'RATE_LIMITED', number: 70_001, httpStatus: 429,
      message: '请求过于频繁，请稍后重试', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { keyword: string; search: () => Promise<void>; state: string; errorText: string }
    vm.keyword = 'yuki'
    await vm.search()
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('请求过于频繁，请稍后重试')
    wrapper.unmount()
  })

  it('输入防抖：300ms 后自动搜索；清空前缀回空态并复位列表', async () => {
    vi.useFakeTimers()
    try {
      contentApi.searchUsers.mockResolvedValue({ items: [user('u-9', '同学乙')], hasMore: false, nextCursor: null })
      const wrapper = await mountPage()
      const vm = wrapper.vm as unknown as {
        keyword: string
        onKeywordInput: () => void
        state: string
        results: Array<{ userId: string; handle: string }>
      }
      vm.keyword = '同'
      vm.onKeywordInput()
      vi.advanceTimersByTime(300)
      await flushPromises()
      expect(contentApi.searchUsers).toHaveBeenCalledWith({ query: '同', cursor: undefined, limit: 20 })
      expect(vm.state).toBe('success')

      vm.keyword = '   '
      vm.onKeywordInput()
      vi.advanceTimersByTime(300)
      expect(vm.state).toBe('empty')
      expect(vm.results).toEqual([])
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('卸载时清理在途防抖定时器：卸载后快进超时不再触发搜索', async () => {
    vi.useFakeTimers()
    try {
      contentApi.searchUsers.mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
      const wrapper = await mountPage()
      const vm = wrapper.vm as unknown as { keyword: string; onKeywordInput: () => void }
      vm.keyword = '未发出'
      vm.onKeywordInput()
      expect(contentApi.searchUsers).not.toHaveBeenCalled()
      wrapper.unmount()
      vi.advanceTimersByTime(400)
    } finally {
      vi.useRealTimers()
    }
    await flushPromises()
    expect(contentApi.searchUsers).not.toHaveBeenCalled()
  })

  it('空前缀回空态不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { keyword: string; search: () => Promise<void>; state: string }
    const callsBefore = (contentApi.searchUsers as ReturnType<typeof vi.fn>).mock.calls.length
    vm.keyword = '   '
    await vm.search()
    expect((contentApi.searchUsers as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsBefore)
    expect(vm.state).toBe('empty')
    expect(wrapper.text()).toContain('输入名字，发起聊天')
    wrapper.unmount()
  })

  it('选中即开会话（source=SEARCH）并 redirectTo 会话；准入拒绝如实报错不跳转', async () => {
    contentApi.searchUsers.mockResolvedValueOnce({
      items: [user('u-1', '同学甲')],
      hasMore: false,
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openWith: (u: { userId: string; handle: string }) => Promise<void>
      openError: string
    }
    await vm.openWith(user('u-1', '同学甲'))
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'u-1', source: 'SEARCH' })
    expect(taro.redirectTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=conv-1' })

    contentApi.createDmConversation.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 30_001, httpStatus: 403,
      message: '对方设置了私信准入范围', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.openWith(user('u-1', '同学甲'))
    expect(vm.openError).toBe('对方设置了私信准入范围')
    wrapper.unmount()
  })
})
