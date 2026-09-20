/**
 * V2 首页瀑布流用例：三 Tab 切换、游标加载更多、访问策略占位（accessGranted=false）、五态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: {
    feedPager: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/content', () => contentApi)

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): {
  next: ReturnType<typeof vi.fn>
} {
  let call = 0
  return {
    next: vi.fn(() => {
      const page = pages[Math.min(call, pages.length - 1)]
      call += 1
      return Promise.resolve(page)
    }),
  }
}

function content(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'TEXT',
    state: 'PUBLISHED',
    visibility: 'SCHOOL',
    boardName: '闲置',
    author: { authorId: 'u-1', handle: 'alice', verification: 'VERIFIED' },
    body: `正文 ${id}`,
    accessGranted: true,
    stats: { viewCount: 3, commentCount: 2, reactionCount: 1 },
    createdAt: '2026-09-19T08:00:00Z',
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

describe('v2 首页瀑布流', () => {
  it('首屏成功 → success；accessGranted=false 渲染认证引导而不是正文', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1'), content('c-2', { accessGranted: false, body: '机密' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; items: unknown[]; bodyOf: (item: { body?: string; excerpt?: string; accessGranted?: boolean }) => string }
    expect(vm.state).toBe('success')
    expect(vm.items).toHaveLength(2)
    expect(vm.bodyOf({ accessGranted: false, body: '机密' })).toBe('完成学生认证后可查看')
    expect(wrapper.text()).not.toContain('机密')
    wrapper.unmount()
  })

  it('空结果 → empty；网络中断 → error 与网络文案', async () => {
    contentApi.feedPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    empty.unmount()

    const failingPager = { next: vi.fn(() => Promise.reject(new NetworkError('断网'))) }
    contentApi.feedPager.mockReturnValueOnce(failingPager)
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()
  })

  it('加载更多：hasMore=true 时追加成功；翻页失败只提示不丢已有列表', async () => {
    const pager = makePager([
      { items: [content('c-1')], hasMore: true },
      { items: [content('c-2')], hasMore: false },
    ])
    contentApi.feedPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      exhausted: boolean
      loadingMore: boolean
      loadMore: () => Promise<void>
    }
    expect(vm.exhausted).toBe(false)

    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    expect(vm.exhausted).toBe(true)

    // exhausted 后不再发请求
    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()

    const errorPager = { next: vi.fn().mockResolvedValueOnce({ items: [content('c-1')], hasMore: true }).mockRejectedValueOnce(new NetworkError('断网')) }
    contentApi.feedPager.mockReturnValue(errorPager)
    const failing = await mountPage()
    const failingVm = failing.vm as unknown as { moreError: string; items: Array<{ id: string }>; loadMore: () => Promise<void> }
    await failingVm.loadMore()
    expect(failingVm.moreError).toBe('网络不稳定，请检查网络后重试')
    expect(failingVm.items.map((item) => item.id)).toEqual(['c-1'])
    failing.unmount()
  })

  it('切 Tab 重建游标：feedPager 收到新 tab，列表回到新 Tab 的第一页', async () => {
    const recommendPager = makePager([{ items: [content('c-r')], hasMore: false }])
    const schoolPager = makePager([{ items: [content('c-s')], hasMore: false }])
    contentApi.feedPager.mockReturnValueOnce(recommendPager).mockReturnValueOnce(schoolPager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activeTab: string; items: Array<{ id: string }>; switchTab: (tab: 'SCHOOL') => Promise<void> }

    await vm.switchTab('SCHOOL')
    expect(contentApi.feedPager).toHaveBeenCalledTimes(2)
    expect(contentApi.feedPager.mock.calls[1][0]).toMatchObject({ tab: 'SCHOOL' })
    expect(vm.items.map((item) => item.id)).toEqual(['c-s'])
    wrapper.unmount()
  })
})
