import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: {
    myContentsPager: vi.fn(),
    submitMyContent: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/content', () => contentApi)

function item(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'c-1',
    kind: 'POST',
    status: 'DRAFT',
    title: '我的第一条帖子',
    summary: '正文摘要',
    rejectReason: '含违规词，请修改后重提',
    createdAt: '2026-10-30T08:00:00Z',
    revision: 2,
    canResubmit: true,
    ...overrides,
  }
}

function pager(items: Record<string, unknown>[], hasMore = false): { next: ReturnType<typeof vi.fn> } {
  return { next: vi.fn().mockResolvedValue({ items, hasMore }) }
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
  contentApi.myContentsPager.mockImplementation(() => pager([item()]))
  contentApi.submitMyContent.mockResolvedValue({ id: 'c-1', state: 'UNDER_REVIEW' })
})

describe('v2 我的帖子（作者中心）', () => {
  it('展示标题/状态/驳回原因，DRAFT 提供重新提交入口', async () => {
    const wrapper = await mountPage()

    expect(contentApi.myContentsPager).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.text()).toContain('我的帖子')
    expect(wrapper.text()).toContain('我的第一条帖子')
    expect(wrapper.text()).toContain('草稿')
    expect(wrapper.text()).toContain('帖子')
    expect(wrapper.text()).toContain('含违规词，请修改后重提')
    expect(wrapper.find('.v2-my-posts__btn--primary').exists()).toBe(true)
    wrapper.unmount()
  })

  it('内容类型按真实 MyContentKind 渲染中文标签，不显示英文原值', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-lf', kind: 'LOST_AND_FOUND', status: 'PUBLISHED', canResubmit: false }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('失物招领')
    expect(wrapper.text()).not.toContain('LOST_AND_FOUND')
    wrapper.unmount()
  })

  it('匿名角标（§3.4）：MyContent.anonymous=true 出「匿名」标；缺省（旧服务端）不渲染', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-anon', anonymous: true }),
      item({ id: 'c-norm' }),
    ]))
    const wrapper = await mountPage()
    const anonTags = wrapper.findAll('.v2-my-posts__kind--anon')
    expect(anonTags).toHaveLength(1)
    expect(anonTags[0].text()).toBe('匿名')
    wrapper.unmount()
  })

  it('重新提交：调用 submitMyContent，toast 后重载列表', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()

    expect(contentApi.submitMyContent).toHaveBeenCalledWith('c-1')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已提交审核' }))
    expect(contentApi.myContentsPager).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('空态：没有帖子时如实展示，不渲染卡片', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([]))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('还没有帖子')
    expect(wrapper.find('.v2-my-posts__card').exists()).toBe(false)
    wrapper.unmount()
  })

  it('已发布内容不显示重新提交按钮', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-2', status: 'PUBLISHED', rejectReason: null, canResubmit: false }),
    ]))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('已发布')
    expect(wrapper.find('.v2-my-posts__btn--primary').exists()).toBe(false)
    wrapper.unmount()
  })
})

describe('v2 我的帖子 · 分支补齐', () => {
  it('未知 kind/status 原样直出，不吞成空白', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-x', kind: 'MYSTERY', status: 'WEIRD' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('MYSTERY')
    expect(wrapper.text()).toContain('WEIRD')
    wrapper.unmount()
  })

  it('没有标题的帖子显示「无标题」，不留空行', async () => {
    contentApi.myContentsPager.mockImplementation(() => pager([
      item({ id: 'c-noTitle', title: '' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('无标题')
    wrapper.unmount()
  })

  it('还有下一页：footer 给「加载更多」，点击后追加并收敛到「没有更多了」', async () => {
    let call = 0
    contentApi.myContentsPager.mockImplementation(() => ({
      next: vi.fn(() => Promise.resolve(call++ === 0
        ? { items: [item({ id: 'c-p1' })], hasMore: true }
        : { items: [item({ id: 'c-p2', title: '第二条' })], hasMore: false })),
    }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('加载更多')
    await wrapper.find('.feige-more').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('第二条')
    expect(wrapper.text()).toContain('没有更多了')
    wrapper.unmount()
  })

  it('加载更多失败：显示「重试」，再点成功后追加', async () => {
    let call = 0
    contentApi.myContentsPager.mockImplementation(() => ({
      next: vi.fn(() => {
        call += 1
        if (call === 1) return Promise.resolve({ items: [item({ id: 'c-q1' })], hasMore: true })
        if (call === 2) return Promise.reject(new Error('flaky'))
        return Promise.resolve({ items: [item({ id: 'c-q2', title: '补上了' })], hasMore: false })
      }),
    }))
    const wrapper = await mountPage()
    await wrapper.find('.feige-more').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('补上了')
    wrapper.unmount()
  })

  it('重新提交失败：toast 如实说失败，不把失败当成功', async () => {
    contentApi.submitMyContent.mockRejectedValueOnce(new Error('审核服务不可用'))
    const wrapper = await mountPage()
    await wrapper.find('.v2-my-posts__btn--primary').trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '重新提交失败', icon: 'none' }))
    wrapper.unmount()
  })
})