/**
 * V2 校园公告 · 活动页用例：三 Tab（公告/活动/板块）复用同一状态机、公告时间缺失回退创建时间、
 * 活动状态中文标签与免费/价格、板块 slug/描述缺省、游标加载更多、空/错态、切 Tab 竞态防护。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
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

const lowcodeMocks = vi.hoisted(() => ({
  useLowcodePage: vi.fn(),
}))
vi.mock('../../lowcode/render/use-lowcode-page', () => ({
  useLowcodePage: (...args: unknown[]) => lowcodeMocks.useLowcodePage(...args),
}))

const LowcodeNodeStub = {
  name: 'LowcodeNode',
  props: ['node', 'theme', 'resolveAsset'],
  emits: ['action', 'render-issue', 'form-field'],
  template: '<view class="lowcode-node-stub" />',
}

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
    global: {
      config: { warnHandler: () => undefined },
      stubs: { LowcodeNode: LowcodeNodeStub },
    },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  // 低代码壳默认未接管（regions 空）→ 既有用例全部走硬编码 fallback，行为零变化
  lowcodeMocks.useLowcodePage.mockReturnValue({
    status: ref('ready'),
    regions: ref([]),
    theme: ref({}),
    page: ref(null),
    refresh: vi.fn(),
    runAction: vi.fn(),
    reportRenderIssue: vi.fn(),
    formValues: ref({}),
    setFormField: vi.fn(),
    dataErrors: ref([]),
    renderIssues: ref([]),
    loadingData: ref(false),
    releaseId: ref(null),
  })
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

  it('低代码接管整页：regions 非空时渲染低代码分支；action/渲染问题/表单字段上抛给组合式', async () => {
    const runAction = vi.fn()
    const reportRenderIssue = vi.fn()
    const setFormField = vi.fn()
    lowcodeMocks.useLowcodePage.mockReturnValue({
      status: ref('ready'),
      regions: ref([
        {
          id: 'r-top',
          layout: { display: 'flex', flexDirection: 'column', gap: '12px' },
          nodes: [
            {
              node: { id: 'n-1', componentType: 'text', componentVersion: '1.0.0', props: { content: '低代码标题' }, style: {}, events: [], visibleWhen: null },
              view: { status: 'ok' },
            },
          ],
        },
      ]),
      theme: ref({ token: { colorPrimary: '#e8b64c' } }),
      page: ref({ id: 'p-1', title: '校园首页', schemaVersion: 1 }),
      refresh: vi.fn(),
      runAction,
      reportRenderIssue,
      formValues: ref({}),
      setFormField,
      dataErrors: ref([]),
      renderIssues: ref([]),
      loadingData: ref(false),
      releaseId: ref('rel-9'),
    })
    const wrapper = await mountPage()

    // 低代码分支接管整页：业务 Tab 布局不渲染
    expect(wrapper.find('.v2-campus--lowcode').exists()).toBe(true)
    expect(wrapper.find('.v2-campus__tabs').exists()).toBe(false)
    expect(wrapper.find('.v2-campus__lowcode-region').exists()).toBe(true)
    // 区域节点被逐个绑定给 LowcodeNode（stub 不渲染内容，验证 node/theme props 透传）
    const stub = wrapper.findComponent(LowcodeNodeStub)
    expect(stub.exists()).toBe(true)
    expect((stub.props('node') as { id: string }).id).toBe('n-1')
    expect(stub.props('theme')).toEqual({ token: { colorPrimary: '#e8b64c' } })

    // 事件转发：action → lowcode.runAction；渲染问题 → reportRenderIssue；表单字段 → setFormField
    stub.vm.$emit('action', { actionId: 'go-errand-form' })
    stub.vm.$emit('render-issue', { kind: 'schema-invalid', message: 'bad node' })
    stub.vm.$emit('form-field', { key: 'pickupPoint', value: '药科大学中山校区' })
    await flushPromises()
    expect(runAction).toHaveBeenCalledWith('go-errand-form')
    expect(reportRenderIssue).toHaveBeenCalledWith({ kind: 'schema-invalid', message: 'bad node' })
    expect(setFormField).toHaveBeenCalledWith('pickupPoint', '药科大学中山校区')
    wrapper.unmount()
  })

  it('低代码 fallback-stale：新版本校验未过时展示最近有效版本并如实提示', async () => {
    lowcodeMocks.useLowcodePage.mockReturnValue({
      status: ref('fallback-stale'),
      regions: ref([
        {
          id: 'r-stale',
          layout: {},
          nodes: [
            {
              node: { id: 'n-1', componentType: 'text', componentVersion: '1.0.0', props: { content: '旧版内容' }, style: {}, events: [], visibleWhen: null },
              view: { status: 'ok' },
            },
          ],
        },
      ]),
      theme: ref({}),
      page: ref(null),
      refresh: vi.fn(),
      runAction: vi.fn(),
      reportRenderIssue: vi.fn(),
      formValues: ref({}),
      setFormField: vi.fn(),
      dataErrors: ref([]),
      renderIssues: ref([]),
      loadingData: ref(false),
      releaseId: ref(null),
    })
    const wrapper = await mountPage()
    // fallback-stale：如实提示新版本校验未过，同时渲染最近有效版本（stub 验证节点绑定）
    expect(wrapper.find('.v2-campus__lowcode-stale').exists()).toBe(true)
    expect(wrapper.text()).toContain('新版本加载失败，当前展示最近一次有效版本')
    expect(wrapper.findComponent(LowcodeNodeStub).exists()).toBe(true)
    wrapper.unmount()
  })
})
