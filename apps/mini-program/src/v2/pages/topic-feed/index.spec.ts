/**
 * V2 话题内容流用例：路由参数解析、成功/空/错误三态、访问策略占位、点击进详情、加载更多、首图解析。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    usePullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: { topicContentsPager: vi.fn(), getMediaDownloadUrl: vi.fn() },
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

function content(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'POST',
    state: 'PUBLISHED',
    visibility: 'SCHOOL',
    author: { authorId: 'u-1', handle: 'alice', verification: 'VERIFIED' },
    body: `话题正文 ${id}`,
    accessGranted: true,
    stats: { commentCount: 2, reactionCount: 5 },
    createdAt: '2026-10-01T08:00:00Z',
    ...overrides,
  }
}

function mockRouter(params: Record<string, string>): void {
  taro.getCurrentInstance.mockReturnValue({ router: { params } })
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
  mockRouter({ id: 't-1', name: encodeURIComponent('校园树洞') })
  contentApi.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.com/m-1.jpg' })
})

describe('v2 话题内容流', () => {
  it('路由参数：id 驱动请求，name 解码渲染到标题', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      { items: [content('c-1', { excerpt: '话题内第一条' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; topicName: string }
    expect(contentApi.topicContentsPager).toHaveBeenCalledWith('t-1', { limit: 20 })
    expect(vm.topicName).toBe('校园树洞')
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('#校园树洞')
    expect(wrapper.text()).toContain('话题内第一条')
    expect(wrapper.text()).toContain('alice')
    wrapper.unmount()
  })

  it('缺 id 参数 → error 提示，不发请求', async () => {
    mockRouter({})
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toContain('缺少话题参数')
    expect(contentApi.topicContentsPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('accessGranted=false 渲染认证占位而非正文', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      { items: [content('c-guard', { accessGranted: false, excerpt: '机密正文' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('完成学生认证后可查看')
    expect(wrapper.text()).not.toContain('机密正文')
    wrapper.unmount()
  })

  it('点击卡片进详情；首图经 getMediaDownloadUrl 解析', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openDetail: (id: string) => void }
    vm.openDetail('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')
    expect(wrapper.find('.v2-topic-feed__cover').exists()).toBe(true)
    wrapper.unmount()
  })

  it('加载更多：拼接第二页；空话题 → empty', async () => {
    const pager = makePager([
      { items: [content('c-1')], hasMore: true },
      { items: [content('c-2')], hasMore: false },
    ])
    contentApi.topicContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; loadMore: () => Promise<void>; state: string }
    expect(vm.state).toBe('success')
    await vm.loadMore()
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    wrapper.unmount()

    contentApi.topicContentsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    expect(empty.text()).toContain('这个话题还很安静')
    empty.unmount()
  })
})
