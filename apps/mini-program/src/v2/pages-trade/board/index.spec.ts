/**
 * V2 板块内容流（2026-11-12 覆盖率补强：此前该页零用例）。
 *
 * 关心：缺 boardId 直接空态不发请求、卡片三种作者名（匿名取匿名名/昵称/回退）、
 * 错误态可重试、触底加载更多失败留在原地并可再点。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const hoisted = vi.hoisted(() => ({
  params: { boardId: 'b-1', name: '校园杂谈', desc: '随便聊' } as Record<string, string>,
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(() => Promise.resolve()),
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ language: 'zh-CN' })),
    useReachBottom: vi.fn(),
    getCurrentInstance: vi.fn(() => ({ router: { params: hoisted.params } })),
  },
  content: { listContents: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({
  default: hoisted.taro,
  useReachBottom: hoisted.taro.useReachBottom,
  getCurrentInstance: hoisted.taro.getCurrentInstance,
}))
vi.mock('../../services/api/content', () => hoisted.content)

function post(id: string, overrides: Record<string, unknown> = {}) {
  return {
    id,
    title: '标题一',
    excerpt: '摘要一',
    createdAt: '2026-11-01T02:03:00',
    author: { handle: '小明' },
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  hoisted.params = { boardId: 'b-1', name: '校园杂谈', desc: '随便聊' }
  hoisted.content.listContents.mockResolvedValue({ items: [post('c1')], nextCursor: null })
})

describe('v2 板块内容流', () => {
  it('板块名/简介从路由透传；卡片渲染标题/摘要/作者/时间', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('校园杂谈')
    expect(wrapper.text()).toContain('随便聊')
    expect(wrapper.text()).toContain('标题一')
    expect(wrapper.text()).toContain('摘要一')
    expect(wrapper.text()).toContain('小明')
    expect(hoisted.content.listContents).toHaveBeenCalledWith({ boardId: 'b-1', limit: 20 })
  })

  it('卡片渲染契约下发的互动数；计数为 0 时不显示"0 次浏览"占位', async () => {
    hoisted.content.listContents.mockResolvedValue({
      items: [
        post('p-1', { stats: { viewCount: 128, commentCount: 7 } }),
        post('p-2', { stats: { viewCount: 0, commentCount: 0 } }),
        post('p-3'),
      ],
      hasMore: false,
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('128 次浏览')
    expect(text).toContain('7 条评论')
    // 第二、三张卡要么 stats 全 0、要么根本没有 stats：都不该出现计数文案
    expect(text).not.toContain('0 次浏览')
    expect(text).not.toContain('0 条评论')
  })

  it('匿名帖取匿名名；匿名帖没授权匿名名时回退固定文案，不暴露 handle', async () => {
    hoisted.content.listContents.mockResolvedValue({
      items: [
        post('c2', { anonymous: true, author: { handle: '真名', anonymousName: '路过的同学' } }),
        post('c3', { anonymous: true, author: { handle: '真名二' } }),
      ],
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('路过的同学')
    expect(text).not.toContain('真名')
    // 第二张卡走回退文案（同一句在语言包里）
    expect(text).toContain('匿名')
  })

  it('没有 boardId：走缺参档，不发请求，也不谎称"板块是空的"', async () => {
    hoisted.params = {}
    const wrapper = await mountPage()
    expect(hoisted.content.listContents).not.toHaveBeenCalled()
    // 缺参数 ≠ 接口回了空列表：说"这个板块还没有帖子"是把链接问题说成业务状态，
    // 用户会以为是没人发帖。这里只陈述事实（链接缺 boardId），且不给注定失败的重试键。
    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
    expect(wrapper.text()).toContain('缺少板块编号')
    expect(wrapper.text()).not.toContain('这个板块还没有帖子')
    expect(wrapper.find('.feige-error-phase__action').exists()).toBe(false)
  })

  it('加载失败 → 错误态；点重新加载后渲染列表', async () => {
    hoisted.content.listContents.mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce({ items: [post('c4')], nextCursor: null })
    const wrapper = await mountPage()
    await vi.waitFor(() => expect(wrapper.find('.feige-phase--error').exists()).toBe(true))
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('标题一')
  })

  it('触底加载更多：失败显示"点击重试"，再点成功后追加', async () => {
    hoisted.content.listContents
      .mockResolvedValueOnce({ items: [post('c5')], nextCursor: 'cur' })
      .mockRejectedValueOnce(new Error('boom2'))
      .mockResolvedValueOnce({ items: [post('c6')], nextCursor: null })
    const wrapper = await mountPage()
    const reach = hoisted.taro.useReachBottom.mock.calls.at(-1)?.[0] as () => void
    reach()
    await vi.waitFor(() => expect(wrapper.text()).toContain('点击重试'))
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-board__card')).toHaveLength(2)
    expect(wrapper.text()).toContain('已经到底了')
  })

  it('点卡片进帖子详情', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-board__card').trigger('tap')
    expect(hoisted.taro.navigateTo).toHaveBeenCalled()
    const firstCall = (hoisted.taro.navigateTo.mock.calls as unknown[][])[0]?.[0] as { url?: string } | undefined
    expect(String(firstCall?.url)).toContain('c1')
  })
})
