/**
 * V2 校园公告 · 活动页用例：三 Tab（公告/活动/板块）复用同一状态机、公告时间缺失回退创建时间、
 * 活动状态中文标签与免费/价格、板块 slug/描述缺省、游标加载更多、空/错态、切 Tab 竞态防护。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { formatDateTime } from '../../pages/shared/page-utils'

const { taro, campusApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  campusApi: {
    announcementsPager: vi.fn(),
    activitiesPager: vi.fn(),
    boardsPager: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/campus', () => campusApi)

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

function announcement(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    title: `公告 ${id}`,
    body: `公告正文 ${id}`,
    state: 'PUBLISHED',
    publishedAt: '2026-09-27T10:00:00Z',
    createdAt: '2026-09-26T09:00:00Z',
    ...overrides,
  }
}

function activity(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    title: `活动 ${id}`,
    description: `活动说明 ${id}`,
    state: 'OPEN',
    capacity: 100,
    ticketAmountMinor: 0,
    currency: 'CNY',
    startsAt: '2026-10-01T09:00:00Z',
    endsAt: '2026-10-01T12:00:00Z',
    ...overrides,
  }
}

function board(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    name: `板块 ${id}`,
    slug: `board-${id}`,
    description: `板块 ${id} 的描述`,
    requiresVerification: false,
    sortIndex: 1,
    state: 'ACTIVE',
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

describe('v2 校园公告 · 活动', () => {
  it('默认公告 Tab：渲染标题/正文/发布时间；publishedAt 缺失时如实显示创建时间并标注', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([
      { items: [announcement('a-1'), announcement('a-2', { publishedAt: undefined, body: undefined })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; activeTab: string; announcements: Array<{ id: string }>; announcementTimeOf: (item: { publishedAt?: string; createdAt: string }) => string }
    expect(vm.state).toBe('success')
    expect(vm.activeTab).toBe('announcements')
    expect(wrapper.text()).toContain('公告 a-1')
    expect(wrapper.text()).toContain('公告正文 a-1')
    expect(wrapper.text()).toContain(`发布于 ${formatDateTime('2026-09-27T10:00:00Z')}`)
    // publishedAt 缺失：回退创建时间并如实标注，不伪装成发布时间
    expect(vm.announcementTimeOf({ publishedAt: undefined, createdAt: '2026-09-26T09:00:00Z' })).toBe('创建于 2026-09-26 09:00（无发布时间）')
    expect(campusApi.announcementsPager).toHaveBeenCalledWith({ limit: 20 })
    expect(campusApi.activitiesPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('切到活动 Tab：重建游标；渲染状态中文标签/起止时间/免费与价格/名额', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [announcement('a-1')], hasMore: false }]))
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('ac-1'), activity('ac-2', { state: 'FULL', ticketAmountMinor: 990, capacity: undefined })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchTab: (tab: 'activities') => Promise<void>; state: string }
    await vm.switchTab('activities')
    await flushPromises()
    expect(campusApi.activitiesPager).toHaveBeenCalledWith({ limit: 20 })
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('活动 ac-1')
    expect(wrapper.text()).toContain('报名中')
    expect(wrapper.text()).toContain('已满员')
    expect(wrapper.text()).toContain(`活动时间：${formatDateTime('2026-10-01T09:00:00Z')} ~ ${formatDateTime('2026-10-01T12:00:00Z')}`)
    expect(wrapper.text()).toContain('免费')
    expect(wrapper.text()).toContain('¥9.90')
    expect(wrapper.text()).toContain('名额 100')
    // ticketAmountMinor 缺省不渲染价格，capacity 缺省不渲染名额
    expect(wrapper.text()).not.toContain('名额 undefined')
    wrapper.unmount()
  })

  it('切到板块 Tab：渲染名称/slug；description 与 requiresVerification 按字段事实渲染', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [announcement('a-1')], hasMore: false }]))
    campusApi.boardsPager.mockReturnValue(makePager([
      { items: [board('b-1', { description: '二手交易讨论' }), board('b-2', { description: undefined, requiresVerification: true })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchTab: (tab: 'boards') => Promise<void>; state: string }
    await vm.switchTab('boards')
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('板块 b-1')
    expect(wrapper.text()).toContain('# board-b-1')
    expect(wrapper.text()).toContain('二手交易讨论')
    expect(wrapper.text()).toContain('需学生认证')
    // 契约注明 description 当前不在响应里：缺失就不渲染，不留空壳（b-2 的 slug 仍在，description 缺失）
    expect(wrapper.text()).not.toContain('板块 b-2 的描述')
    wrapper.unmount()
  })

  it('空态与错误态：三个 Tab 复用同一状态机，空文案随 Tab 变化', async () => {
    campusApi.announcementsPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    expect(empty.text()).toContain('本校暂无公告')
    empty.unmount()

    campusApi.announcementsPager.mockReturnValueOnce(makePager([{ items: [announcement('a-1')], hasMore: false }]))
    campusApi.activitiesPager.mockReturnValueOnce({ next: vi.fn(() => Promise.reject(new NetworkError('断网'))) })
    const failed = await mountPage()
    const vm = failed.vm as unknown as { switchTab: (tab: 'activities') => Promise<void>; state: string; errorText: string }
    await vm.switchTab('activities')
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()

    campusApi.announcementsPager.mockReturnValueOnce({ next: vi.fn(() => Promise.reject(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_401, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))) })
    const rejected = await mountPage()
    expect((rejected.vm as unknown as { errorText: string }).errorText).toBe('登录已过期')
    rejected.unmount()
  })

  it('游标加载更多：追加第二页后 exhausted；到底不再请求', async () => {
    const pager = makePager([
      { items: [announcement('a-1')], hasMore: true },
      { items: [announcement('a-2')], hasMore: false },
    ])
    campusApi.announcementsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { announcements: Array<{ id: string }>; exhausted: boolean; loadMore: () => Promise<void> }
    expect(vm.exhausted).toBe(false)

    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    expect(vm.announcements.map((item) => item.id)).toEqual(['a-1', 'a-2'])
    expect(vm.exhausted).toBe(true)

    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('竞态防护：切 Tab 后旧 Tab 的慢响应不得覆盖新 Tab 列表', async () => {
    let resolveOld: (page: { items: unknown[]; hasMore: boolean }) => void = () => undefined
    const oldPager = { next: vi.fn(() => new Promise<{ items: unknown[]; hasMore: boolean }>((resolve) => { resolveOld = resolve })) }
    campusApi.announcementsPager.mockReturnValueOnce(oldPager)
    campusApi.activitiesPager.mockReturnValueOnce(makePager([{ items: [activity('ac-new')], hasMore: false }]))

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activities: Array<{ id: string }>; switchTab: (tab: 'activities') => Promise<void>; state: string }

    const switchPromise = vm.switchTab('activities')
    await flushPromises()
    expect(vm.activities.map((item) => item.id)).toEqual(['ac-new'])

    resolveOld({ items: [announcement('a-stale')], hasMore: false })
    await flushPromises()
    await switchPromise
    expect(vm.state).toBe('success')
    expect((wrapper.vm as unknown as { announcements: Array<{ id: string }> }).announcements).toEqual([])
    wrapper.unmount()
  })
})
