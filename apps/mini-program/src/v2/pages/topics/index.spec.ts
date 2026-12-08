/**
 * V2 话题广场用例：成功渲染话题行、空话题页、错误态、点击行带 id+name 进话题流、加载更多。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { t } from '../../i18n'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    usePullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: { topicsPager: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  usePullDownRefresh: taro.usePullDownRefresh,
  useReachBottom: taro.useReachBottom,
}))
vi.mock('../../services/api/content', () => contentApi)

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): { next: ReturnType<typeof vi.fn> } {
  let call = 0
  return {
    next: vi.fn(() => {
      const page = pages[Math.min(call, pages.length - 1)]
      call += 1
      return Promise.resolve(page)
    }),
  }
}

function topic(id: string, name: string, count = 3): Record<string, unknown> {
  return { id, name, contentCount: count }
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
})

describe('v2 话题广场', () => {
  it('成功：渲染话题行（# 名称 + 条数），点击行带 id 与 name 进话题流', async () => {
    const pager = makePager([{ items: [topic('t-1', '校园树洞'), topic('t-2', '二手好物', 12)], hasMore: false }])
    contentApi.topicsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; items: Array<{ id: string; name: string }>; openTopic: (t: { id: string; name: string }) => void }
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('校园树洞')
    expect(wrapper.text()).toContain('12 条内容')
    expect(contentApi.topicsPager).toHaveBeenCalledWith({ limit: 20 }, undefined)

    vm.openTopic(vm.items[1])
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/topic-feed/index?id=t-2&name=' + encodeURIComponent('二手好物'),
    })
    wrapper.unmount()
  })

  it('空话题页 → empty 与运营维护文案（不当作错误）', async () => {
    contentApi.topicsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    expect((wrapper.vm as unknown as { state: string }).state).toBe('empty')
    expect(wrapper.text()).toContain('还没有话题')
    wrapper.unmount()
  })

  it('失败 → error 展示服务端 message，可重试', async () => {
    contentApi.topicsPager.mockReturnValue(makePager([]))
    contentApi.topicsPager.mockImplementation(() => ({
      next: () => Promise.reject(new V2ApiError({
        code: 'VALIDATION_FAILED', number: 10_001, httpStatus: 400,
        message: '页大小超限', traceId: 't', retryable: false, details: {}, envelope: true,
      })),
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('页大小超限')
    wrapper.unmount()
  })

  it('403 无服务端文案 → forbidden 档：kind 与专属兜底文案同源（不被通用失败文案替换）', async () => {
    contentApi.topicsPager.mockImplementation(() => ({
      next: () => Promise.reject(new V2ApiError({
        code: 'ACCESS_DENIED', number: 10_403, httpStatus: 403,
        message: '', traceId: 't', retryable: false, details: {}, envelope: true,
      })),
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string; errorKind: string }
    expect(vm.state).toBe('error')
    expect(vm.errorKind).toBe('forbidden')
    expect(vm.errorText).toBe(t('mini.shared.forbiddenCopy'))
    wrapper.unmount()
  })

  it('加载更多：hasMore 时拼接第二页并去游标尽头', async () => {
    const pager = makePager([
      { items: [topic('t-1', '校园树洞')], hasMore: true },
      { items: [topic('t-2', '二手好物')], hasMore: false },
    ])
    contentApi.topicsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; loadMore: () => Promise<void>; state: string }
    expect(vm.state).toBe('success')
    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    expect(vm.items.map((item) => item.id)).toEqual(['t-1', 't-2'])
    wrapper.unmount()
  })

  it('返回键：点页头返回键走 navigateBack，无上一页时回退 feed tab（switchTab 兜底）', async () => {
    contentApi.topicsPager.mockReturnValue(makePager([{ items: [topic('t-1', '校园树洞')], hasMore: false }]))
    taro.navigateBack.mockRejectedValue(new Error('no page'))
    const wrapper = await mountPage()
    await wrapper.find('.feige-topbar__back').trigger('tap')
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalled()
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    wrapper.unmount()
  })

  it('加载更多失败 → moreError 呈现且保留已加载数据，可点击重试', async () => {
    let calls = 0
    const pager = {
      next: vi.fn(() => {
        calls += 1
        if (calls === 1) return Promise.resolve({ items: [topic('t-1', '校园树洞')], hasMore: true })
        return Promise.reject(new V2ApiError({
          code: 'VALIDATION_FAILED', number: 10_001, httpStatus: 400,
          message: '分页续拉被拒', traceId: 't', retryable: false, details: {}, envelope: true,
        }))
      }),
    }
    contentApi.topicsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; loadMore: () => Promise<void>; moreError: string; loadingMore: boolean }
    await vm.loadMore()
    expect(vm.moreError).toBe('分页续拉被拒')
    expect(vm.loadingMore).toBe(false)
    expect(vm.items.map((item) => item.id)).toEqual(['t-1'])
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('下拉刷新：重拉首页并收起刷新态', async () => {
    const pager = makePager([{ items: [topic('t-1', '校园树洞')], hasMore: false }])
    contentApi.topicsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const refresh = taro.usePullDownRefresh.mock.calls[0][0] as () => Promise<void>
    await refresh()
    expect(taro.stopPullDownRefresh).toHaveBeenCalled()
    expect(pager.next).toHaveBeenCalledTimes(2)
    // P2-8：下拉刷新这一次必须显式要求回源，否则首页命中 5 秒读缓存＝假刷新
    expect(contentApi.topicsPager).toHaveBeenLastCalledWith({ limit: 20 }, { skipCache: true })
    expect((wrapper.vm as unknown as { state: string }).state).toBe('success')
    wrapper.unmount()
  })
})
