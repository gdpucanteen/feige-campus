/**
 * V2 私信会话列表用例：五态、未读角标（99+ 截断）、屏蔽会话标注、进入会话路由。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  contentApi: { listDmConversations: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)

function conversation(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    peerUserId: `peer-${id}`,
    peerHandle: '小明',
    lastMessagePreview: '在吗？',
    lastMessageAt: '2026-09-19T08:00:00Z',
    unreadCount: 1,
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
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

describe('v2 私信会话列表', () => {
  it('有会话 → success 渲染对方句柄与最后一条消息；点击进入会话详情', async () => {
    contentApi.listDmConversations.mockResolvedValue({
      items: [conversation('c-1')],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; openChat: (id: string) => void }
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('小明')
    expect(wrapper.text()).toContain('在吗？')

    vm.openChat('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-1' })
    wrapper.unmount()
  })

  it('空列表 → empty；失败 → error 与文案', async () => {
    contentApi.listDmConversations.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    empty.unmount()

    contentApi.listDmConversations.mockRejectedValueOnce(new NetworkError('断网'))
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()
  })

  it('未读角标：>99 截断 99+；blocked 会话如实标注屏蔽', async () => {
    contentApi.listDmConversations.mockResolvedValue({
      items: [conversation('c-hot', { unreadCount: 120 }), conversation('c-blocked', { blocked: true, unreadCount: 0 })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { unreadLabel: (count: number) => string }
    expect(vm.unreadLabel(120)).toBe('99+')
    expect(vm.unreadLabel(3)).toBe('3')
    expect(wrapper.text()).toContain('会话已屏蔽')
    wrapper.unmount()
  })

  it('契约信封错误（非信封网络响应）→ 保守兜底文案', async () => {
    contentApi.listDmConversations.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500,
      message: '', traceId: 't', retryable: false, details: {}, envelope: false,
    }))
    const wrapper = await mountPage()
    expect((wrapper.vm as unknown as { errorText: string }).errorText).toBe('会话加载失败')
    wrapper.unmount()
  })
})
