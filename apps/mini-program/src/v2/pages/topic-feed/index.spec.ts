/**
 * V2 话题内容流用例：路由参数解析、成功/空/错误三态、访问策略占位、点击进详情、加载更多、首图解析，
 * 以及 F4 §6.2 的分享与停用态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { t } from '../../i18n'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    // 显式声明入参，mock.calls[0][0] 才是有类型的实参而不是 undefined
    setClipboardData: vi.fn((_options: { data: string }) => Promise.resolve()),
    showToast: vi.fn((_options: { title: string; icon?: string }) => undefined),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    usePullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: { topicContentsPager: vi.fn(), getMediaDownloadUrl: vi.fn(), getMediaDownloadUrls: vi.fn() },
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
  // 用例可能 stub 过 location（分享链接不可用分支），逐个用例还原，避免污染
  vi.unstubAllGlobals()
  mockRouter({ id: 't-1', name: encodeURIComponent('校园树洞') })
  // P2-7：默认批量取链返回空结果；逐条端点同样留空，让「没走到取链」的用例保持安静。
  contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: {}, rejected: [] })
})

describe('v2 话题内容流', () => {
  it('非公开内容带状态标签（F3 §5.1 第 8 条）：与 feed/详情/个人主页同一枚工具', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      {
        items: [content('c-pub'), content('c-pending', { state: 'PENDING_REVIEW' })],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    expect(wrapper.findAll('.feige-post-card__state-tag').map((tag) => tag.text())).toEqual(['审核中'])
    wrapper.unmount()
  })

  it('匿名帖同 feed 口径（§3.4/§4.6）：persona 昵称 + 「匿名」角标 + 卡通头像，不落真实 handle', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      {
        items: [
          content('c-anon', {
            author: { authorId: 'alias-1', handle: '真实姓名', anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'fox' },
          }),
          content('c-real'),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('秋天的木')
    expect(wrapper.text()).not.toContain('真实姓名')
    expect(wrapper.find('.v2-topic-feed__anon-tag').exists()).toBe(true)
    // persona 卡通头像 + 实名帖仍是字母头像（一个 image、一个首字母）
    expect(wrapper.find('.v2-topic-feed__card-head .feige-avatar__img').exists()).toBe(true)
    expect(wrapper.text()).toContain('alice')
    wrapper.unmount()
  })

  it('路由参数：id 驱动请求，name 解码渲染到标题', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      { items: [content('c-1', { excerpt: '话题内第一条' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; topicName: string }
    expect(contentApi.topicContentsPager).toHaveBeenCalledWith('t-1', { limit: 20 }, undefined)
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

  it('点击卡片进详情；首图经批量取链解析', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { url: 'https://cdn.example.com/m-1.jpg', expiresAt: '2026-09-20T09:00:00Z' } },
      rejected: [],
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openDetail: (id: string) => void }
    vm.openDetail('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    await flushPromises()
    // P2-7：话题流与 feed 同构，首图也走批量端点一次取链。
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['m-1'], expect.objectContaining({ onImage: expect.any(Function) }))
    expect(wrapper.find('.feige-post-card__cover').exists()).toBe(true)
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

  it('加载更多失败 → moreError 呈现且保留已加载数据', async () => {
    let calls = 0
    const pager = {
      next: vi.fn(() => {
        calls += 1
        if (calls === 1) return Promise.resolve({ items: [content('c-1')], hasMore: true })
        return Promise.reject(new V2ApiError({
          code: 'VALIDATION_FAILED', number: 10_001, httpStatus: 400,
          message: '话题续拉被拒', traceId: 't', retryable: false, details: {}, envelope: true,
        }))
      }),
    }
    contentApi.topicContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; loadMore: () => Promise<void>; moreError: string; loadingMore: boolean }
    await vm.loadMore()
    expect(vm.moreError).toBe('话题续拉被拒')
    expect(vm.loadingMore).toBe(false)
    expect(vm.items.map((item) => item.id)).toEqual(['c-1'])
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('返回键：点页头返回键走 navigateBack，无上一页时回退话题列表（switchTab 兜底）', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    taro.navigateBack.mockRejectedValue(new Error('no page'))
    const wrapper = await mountPage()
    await wrapper.find('.feige-topbar__back').trigger('tap')
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalled()
    // 话题内容流由话题列表进入，回退目标是列表页而不是首页信息流
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/topics/index' })
    wrapper.unmount()
  })

  it('下拉刷新：重拉当前话题并收起刷新态', async () => {
    const pager = makePager([{ items: [content('c-1')], hasMore: false }])
    contentApi.topicContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const refresh = taro.usePullDownRefresh.mock.calls[0][0] as () => Promise<void>
    await refresh()
    expect(taro.stopPullDownRefresh).toHaveBeenCalled()
    expect(pager.next).toHaveBeenCalledTimes(2)
    // P2-8：下拉刷新这一次必须显式要求回源，否则首页命中 5 秒读缓存＝假刷新
    expect(contentApi.topicContentsPager).toHaveBeenLastCalledWith('t-1', { limit: 20 }, { skipCache: true })
    expect((wrapper.vm as unknown as { state: string }).state).toBe('success')
    wrapper.unmount()
  })

  // ---------- F4 §6.2：分享 ----------

  it('分享：复制的是带本话题 id/name 的 H5 链接，name 重新编码', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { shareable: boolean; shareTopic: () => Promise<void> }
    expect(vm.shareable).toBe(true)
    expect(wrapper.find('.v2-topic-feed__share').exists()).toBe(true)

    await vm.shareTopic()

    expect(taro.setClipboardData).toHaveBeenCalledTimes(1)
    const { data } = taro.setClipboardData.mock.calls[0][0] as { data: string }
    // 必须指向本页话题（写错变量会把上一个话题分享出去），且 name 以编码形态回填 URL
    expect(data).toContain(`#/v2/pages/topic-feed/index?id=t-1&name=${encodeURIComponent('校园树洞')}`)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '话题链接已复制', icon: 'none' })
    wrapper.unmount()
  })

  it('分享：产不出链接时明说暂不可用，不复制死链', async () => {
    contentApi.topicContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    // 复刻 weapp 且未注入 TARO_APP_H5_ORIGIN：originForShareLink 取不到 origin → 返回 null
    vi.stubGlobal('location', { origin: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { shareTopic: () => Promise<void> }

    await vm.shareTopic()

    expect(taro.setClipboardData).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '分享链接暂不可用', icon: 'none' })
    wrapper.unmount()
  })

  // ---------- F4 §6.2：停用态 ----------

  it('停用态：话题 404 → 独立终态，不给重试也不给分享', async () => {
    contentApi.topicContentsPager.mockReturnValue({
      next: vi.fn(() => Promise.reject(new V2ApiError({
        code: 'RESOURCE_NOT_FOUND', number: 10_002, httpStatus: 404,
        message: '话题不存在或已停用', traceId: 't', retryable: false, details: {}, envelope: true,
      }))),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { disabled: boolean; shareable: boolean }

    expect(vm.disabled).toBe(true)
    expect(vm.shareable).toBe(false)
    expect(wrapper.text()).toContain('该话题已停用或不存在')
    // 停用是终态：重试必然同样 404，故不渲染错误页的「重新加载」；分享入口也一并收起
    expect(wrapper.find('.feige-error-phase__action').exists()).toBe(false)
    expect(wrapper.find('.v2-topic-feed__share').exists()).toBe(false)
    wrapper.unmount()
  })

  it('停用态只认 404：其它错误仍走可重试错误页', async () => {
    contentApi.topicContentsPager.mockReturnValue({ next: vi.fn(() => Promise.reject(new Error('boom'))) })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { disabled: boolean; state: string }

    expect(vm.disabled).toBe(false)
    expect(vm.state).toBe('error')
    expect(wrapper.text()).toContain('请求失败，请稍后重试')
    expect(wrapper.find('.feige-error-phase__action').exists()).toBe(true)
    wrapper.unmount()
  })

  it('403 无服务端文案 → forbidden 档：kind 与专属兜底文案同源（不被通用失败文案替换）', async () => {
    contentApi.topicContentsPager.mockReturnValue({
      next: vi.fn(() => Promise.reject(new V2ApiError({
        code: 'ACCESS_DENIED', number: 10_403, httpStatus: 403,
        message: '', traceId: 't', retryable: false, details: {}, envelope: true,
      }))),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { disabled: boolean; state: string; errorText: string; errorKind: string }

    expect(vm.disabled).toBe(false)
    expect(vm.state).toBe('error')
    expect(vm.errorKind).toBe('forbidden')
    expect(vm.errorText).toBe(t('mini.shared.forbiddenCopy'))
    wrapper.unmount()
  })
})
