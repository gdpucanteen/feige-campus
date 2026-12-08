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
    getStorageInfoSync: vi.fn(() => ({keys: [] as string[]})),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
    useRouter: vi.fn(() => ({ params: {} })),
    pageScrollTo: vi.fn(() => Promise.resolve()),
  },
  campusApi: {
    announcementsPager: vi.fn(),
    activitiesPager: vi.fn(),
    boardsPager: vi.fn(),
    coursesPager: vi.fn(),
    signUpForActivity: vi.fn(),
    getMyActivitySignup: vi.fn(),
    cancelMyActivitySignup: vi.fn(),
    listMyActivitySignups: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom, useRouter: taro.useRouter }))
vi.mock('../../services/api/campus', () => campusApi)

const paymentFlow = vi.hoisted(() => ({ runPaymentFlow: vi.fn(), signupPaymentScope: vi.fn(), preparePaidSignup: vi.fn(), recoverLatestPayment: vi.fn(), paymentOutcomeText: vi.fn() }))
vi.mock('../../payments/payment-flow', () => paymentFlow)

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
    signedUpCount: 0,
    ticketAmountMinor: 0,
    currency: 'CNY',
    startsAt: '2026-10-01T09:00:00Z',
    endsAt: '2026-10-01T12:00:00Z',
    ...overrides,
  }
}

/** V94 报名事实（ActivitySignupItem）。 */
function signup(id: string, activityId: string, state: string): Record<string, unknown> {
  return {
    id,
    activityId,
    accountId: 'acc-1',
    state,
    createdAt: '2026-09-30T09:00:00Z',
    updatedAt: '2026-09-30T09:00:00Z',
  }
}

/** V94 学生侧课程行（CourseBrowseItem）。 */
function course(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    tenantId: '101',
    code: `CS-${id}`,
    name: `课程 ${id}`,
    creditBps: 300,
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
  taro.useRouter.mockReturnValue({ params: {} })
  campusApi.listMyActivitySignups.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  paymentFlow.signupPaymentScope.mockResolvedValue({read:vi.fn(),bind:vi.fn(),prepare:paymentFlow.preparePaidSignup})
  paymentFlow.preparePaidSignup.mockImplementation(activityId => ({ activityId, key: 'stable-signup-key', remember: vi.fn() }))
  paymentFlow.runPaymentFlow.mockResolvedValue({ outcome: 'paid', paymentId: 'pay-1' })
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
    expect(wrapper.text()).toContain('0/100')
    // ticketAmountMinor 缺省不渲染价格，capacity 缺省不渲染名额
    expect(wrapper.text()).not.toContain('名额 undefined')
    wrapper.unmount()
  })

  it('活动报名：已报名显示状态与取消入口；报名满员回执进候补，取消后回到可报名', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [announcement('a-1')], hasMore: false }]))
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('ac-1'), activity('ac-2', { state: 'FULL', signedUpCount: 1, capacity: 1 })], hasMore: false },
    ]))
    campusApi.listMyActivitySignups.mockResolvedValue({
      items: [signup('s-1', 'ac-1', 'SIGNED_UP')], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchTab: (tab: 'activities') => Promise<void>
      activities: Array<Record<string, unknown>>
      mySignups: Record<string, Record<string, unknown>>
      signUp: (item: Record<string, unknown>) => Promise<void>
      cancelSignup: (item: Record<string, unknown>) => Promise<void>
    }
    await vm.switchTab('activities')
    await flushPromises()

    expect(wrapper.text()).toContain('已报名')
    expect(wrapper.text()).toContain('取消报名')
    expect(wrapper.text()).toContain('0/100')
    expect(wrapper.text()).toContain('1/1')

    // 满员活动报名 → 服务端回候补，页面如实显示候补中
    campusApi.signUpForActivity.mockResolvedValue({
      signup: signup('s-2', 'ac-2', 'WAITLISTED'),
      activity: activity('ac-2', { state: 'FULL', signedUpCount: 1, capacity: 1 }),
    })
    await vm.signUp(vm.activities[1])
    await flushPromises()
    expect(campusApi.signUpForActivity).toHaveBeenCalledWith('ac-2')
    expect(vm.mySignups['ac-2']?.state).toBe('WAITLISTED')
    expect(wrapper.text()).toContain('候补中')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '名额已满，已加入候补', icon: 'none' })

    campusApi.cancelMyActivitySignup.mockResolvedValue({
      signup: signup('s-2', 'ac-2', 'CANCELLED'),
      activity: activity('ac-2', { state: 'OPEN', signedUpCount: 0, capacity: 1 }),
    })
    await vm.cancelSignup(vm.activities[1])
    await flushPromises()
    expect(campusApi.cancelMyActivitySignup).toHaveBeenCalledWith('ac-2')
    expect(vm.mySignups['ac-2']?.state).toBe('CANCELLED')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已取消报名', icon: 'none' })
    wrapper.unmount()
  })

  it('付费活动：报名下发支付意图并调起收银台，确认后显示已报名', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('ac-paid', { ticketAmountMinor: 2000 })], hasMore: false },
    ]))
    campusApi.listMyActivitySignups.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    campusApi.signUpForActivity.mockResolvedValue({
      signup: signup('s-paid', 'ac-paid', 'PENDING_PAYMENT'),
      activity: activity('ac-paid', { ticketAmountMinor: 2000, signedUpCount: 1 }),
      payment: {
        id: 'pay-1', bizType: 'ACTIVITY', bizId: 's-paid', amountMinor: 2000, currency: 'CNY',
        channel: 'WECHAT', status: 'PAYING', createdAt: '2026-09-30T09:00:00Z',
      },
    })
    campusApi.getMyActivitySignup.mockResolvedValue(signup('s-paid', 'ac-paid', 'SIGNED_UP')).mockRejectedValueOnce(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 404, httpStatus: 404, message: 'Missing', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchTab: (tab: 'activities') => Promise<void>
      activities: Array<Record<string, unknown>>
      mySignups: Record<string, Record<string, unknown>>
      canSignUp: (item: Record<string, unknown>) => boolean
      isPaidActivity: (item: Record<string, unknown>) => boolean
      signUp: (item: Record<string, unknown>) => Promise<void>
    }
    await vm.switchTab('activities')
    await flushPromises()

    expect(vm.isPaidActivity(vm.activities[0])).toBe(true)
    expect(vm.canSignUp(vm.activities[0])).toBe(true)
    expect(wrapper.findAll('.feige-pill').length).toBeGreaterThan(0)

    await vm.signUp(vm.activities[0])
    await flushPromises()
    expect(campusApi.signUpForActivity).toHaveBeenCalledWith('ac-paid', { idempotencyKey: 'stable-signup-key', skipRetry: true })
    expect(paymentFlow.runPaymentFlow).toHaveBeenCalledWith(expect.objectContaining({ bizKey: 'activity:s-paid:pay-1' }))
    expect(vm.mySignups['ac-paid']?.state).toBe('SIGNED_UP')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '支付成功，报名已确认', icon: 'none' })
    wrapper.unmount()
  })

  it('付费活动待支付：显示待支付与继续支付；取消后提示退款受理中', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('ac-paid', { ticketAmountMinor: 2000 })], hasMore: false },
    ]))
    campusApi.listMyActivitySignups.mockResolvedValue({
      items: [signup('s-paid', 'ac-paid', 'PENDING_PAYMENT')], nextCursor: null, hasMore: false,
    })
    campusApi.cancelMyActivitySignup.mockResolvedValue({
      signup: signup('s-paid', 'ac-paid', 'CANCELLED'),
      activity: activity('ac-paid', { ticketAmountMinor: 2000, signedUpCount: 0 }),
      refund: { id: 'r-1', paymentId: 'pay-1', refundAmountMinor: 2000, currency: 'CNY', status: 'REQUESTED',
        createdAt: '2026-09-30T09:00:00Z', updatedAt: '2026-09-30T09:00:00Z' },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchTab: (tab: 'activities') => Promise<void>
      activities: Array<Record<string, unknown>>
      mySignups: Record<string, Record<string, unknown>>
      canContinuePayment: (item: Record<string, unknown>) => boolean
      signupCtaOf: (item: Record<string, unknown>) => string
      cancelSignup: (item: Record<string, unknown>) => Promise<void>
    }
    await vm.switchTab('activities')
    await flushPromises()

    expect(wrapper.text()).toContain('待支付')
    expect(vm.canContinuePayment(vm.activities[0])).toBe(true)
    expect(vm.signupCtaOf(vm.activities[0])).toBe('继续支付')
    expect(wrapper.text()).toContain('继续支付')

    await vm.cancelSignup(vm.activities[0])
    await flushPromises()
    expect(vm.mySignups['ac-paid']?.state).toBe('CANCELLED')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已取消，退款受理中', icon: 'none' })
    wrapper.unmount()
  })

  it('报名首响遗失且列表尚无报名时，查本人报名回链继续原付款', async () => {
    const item = activity('ac-lost', { ticketAmountMinor: 2000 })
    const pending = { ...signup('s-original', 'ac-lost', 'PENDING_PAYMENT'), paymentOrderId: 'pay-original' }
    campusApi.getMyActivitySignup.mockResolvedValueOnce(pending).mockResolvedValueOnce({ ...pending, state: 'SIGNED_UP' })
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }
    await vm.signUp(item)
    expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
    expect(paymentFlow.runPaymentFlow).toHaveBeenCalledTimes(1)
    expect(paymentFlow.runPaymentFlow).toHaveBeenCalledWith(expect.objectContaining({ knownPaymentId: 'pay-original', bizKey: 'activity:s-original:pay-original' }))
    expect(campusApi.getMyActivitySignup).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('课程 Tab：渲染名称/编码/学分，点击进课程详情页', async () => {
    campusApi.announcementsPager.mockReturnValue(makePager([{ items: [announcement('a-1')], hasMore: false }]))
    campusApi.coursesPager.mockReturnValue(makePager([
      { items: [course('c-1'), course('c-2', { creditBps: undefined })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchTab: (tab: 'courses') => Promise<void>
      courses: Array<Record<string, unknown>>
      openCourse: (item: Record<string, unknown>) => void
    }
    await vm.switchTab('courses')
    await flushPromises()

    expect(campusApi.coursesPager).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.text()).toContain('课程 c-1')
    expect(wrapper.text()).toContain('CS-c-1')
    expect(wrapper.text()).toContain('学分 3.0')

    vm.openCourse(vm.courses[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/course/index?id=c-1' })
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

  it('活动深链：切到活动 Tab、滚动并高亮目标卡（低代码壳不接管）', async () => {
    taro.useRouter.mockReturnValue({ params: { activityId: 'act-2' } })
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('act-1'), activity('act-2')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.find('.v2-campus__tabs').exists()).toBe(true)
    expect(wrapper.find('#activity-act-2').classes()).toContain('v2-campus__card--highlight')
    expect(taro.pageScrollTo).toHaveBeenCalledWith({ selector: '#activity-act-2', duration: 250 })
    expect(taro.showToast).not.toHaveBeenCalledWith(expect.objectContaining({ title: '未在列表中找到该活动' }))
    wrapper.unmount()
  })

  it('活动深链目标不在首屏：如实提示未找到，不伪造滚动定位', async () => {
    taro.useRouter.mockReturnValue({ params: { activityId: 'act-missing' } })
    campusApi.activitiesPager.mockReturnValue(makePager([
      { items: [activity('act-1')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await flushPromises()

    expect(taro.pageScrollTo).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '未在列表中找到该活动', icon: 'none' })
    wrapper.unmount()
  })
})
it('rechecks stale cancelled signup and never posts a second signup for its pending replacement', async () => {
  const item = activity('ac-revived', { ticketAmountMinor: 2000 })
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  campusApi.listMyActivitySignups.mockResolvedValue({items:[signup('old', 'ac-revived', 'CANCELLED')]})
  campusApi.getMyActivitySignup.mockResolvedValueOnce({...signup('revived', 'ac-revived', 'PENDING_PAYMENT'), paymentOrderId:'new-pay'})
    .mockResolvedValueOnce(signup('revived', 'ac-revived','SIGNED_UP'))
  const wrapper = await mountPage()
  const vm = wrapper.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }
  await vm.signUp(item)
  expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
  expect(paymentFlow.runPaymentFlow).toHaveBeenCalledWith(expect.objectContaining({knownPaymentId:'new-pay'}))
  wrapper.unmount()
})

it('clears signup identity on retained page before another account uses the same activity', async () => {
  const { createTaroTokenStore } = await import('../../services/api/client')
  const item = activity('ac-shared', {ticketAmountMinor: 100})
  campusApi.listMyActivitySignups.mockResolvedValue({items:[{...signup('a','ac-shared','PENDING_PAYMENT'), paymentOrderId:'a-pay'}]})
  campusApi.announcementsPager.mockReturnValue(makePager([{items:[],hasMore:false}]))
  const wrapper = await mountPage()
  const vm = wrapper.vm as unknown as {mySignups:Record<string,unknown>;signUp:(item:Record<string,unknown>)=>Promise<void>}
  expect(vm.mySignups['ac-shared']).toBeDefined()
  createTaroTokenStore().clear()
  expect(vm.mySignups['ac-shared']).toBeUndefined()
  campusApi.getMyActivitySignup.mockRejectedValueOnce(new V2ApiError({code:'RESOURCE_NOT_FOUND',number:404,httpStatus:404,message:'Missing',traceId:'t',retryable:false,details:{},envelope:true}))
  paymentFlow.preparePaidSignup.mockImplementationOnce(() => { throw new Error('storage full') })
  await vm.signUp(item)
  expect(paymentFlow.preparePaidSignup).toHaveBeenCalledTimes(1)
  expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
  expect(paymentFlow.runPaymentFlow).not.toHaveBeenCalled()
  wrapper.unmount()
})
vi.mock('../../services/api/identity', async original => ({
  ...await original<typeof import('../../services/api/identity')>(),
  me: async () => ({ userId: 'student', tenantId: 'school' }),
}))

it.each([404,503])('remount recovers the remembered signup alone, including a %i signup lookup', async status => {
  const actual=await vi.importActual<typeof import('../../payments/payment-flow')>('../../payments/payment-flow')
  const money=await import('../../services/api/money')
  const pay=vi.spyOn(money,'getPayment').mockResolvedValue({id:'p3',status:'SUCCEEDED'} as never)
  const rows=new Map<string,string>()
  taro.getStorageSync.mockImplementation(key=>rows.get(key))
  taro.setStorageSync.mockImplementation((key,value)=>rows.set(key,value))
  taro.getStorageInfoSync.mockImplementation(()=>({keys:[...rows.keys()]}))
  const first=await actual.preparePaidSignup('event')
  first.remember('signup1','p3')
  actual.resetPaymentFlowCache()
  paymentFlow.signupPaymentScope.mockImplementation(actual.signupPaymentScope)
  paymentFlow.recoverLatestPayment.mockImplementation(actual.recoverLatestPayment)
  paymentFlow.runPaymentFlow.mockImplementation(actual.runPaymentFlow)
  paymentFlow.paymentOutcomeText.mockImplementation(actual.paymentOutcomeText)
  campusApi.announcementsPager.mockReturnValue(makePager([{items:[],hasMore:false}]))
  const wrapper=await mountPage()
  expect(pay).toHaveBeenCalledWith('p3',{skipCache:true})
  campusApi.getMyActivitySignup.mockRejectedValueOnce(new V2ApiError({code:'RESOURCE_NOT_FOUND',number:status,httpStatus:status,message:'missing',traceId:'t',retryable:false,details:{},envelope:true}))
  await (wrapper.vm as unknown as {signUp:(i:Record<string,unknown>)=>Promise<void>}).signUp(activity('event',{ticketAmountMinor:100}))
  expect(pay).toHaveBeenCalledTimes(2)
  expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
  wrapper.unmount()
  pay.mockRestore()
})
it.each([[false,404],[false,503],[true,404],[true,503]])('retains discovered payment across restart, list=%s, subsequent signup GET=%s', async (fromList,status) => {
  const actual=await vi.importActual<typeof import('../../payments/payment-flow')>('../../payments/payment-flow')
  const money=await import('../../services/api/money')
  const pay=vi.spyOn(money,'getPayment').mockResolvedValue({id:'p3',status:'SUCCEEDED'} as never)
  const rows=new Map<string,string>()
  taro.getStorageSync.mockImplementation(key=>rows.get(key))
  taro.setStorageSync.mockImplementation((key,value)=>rows.set(key,value))
  taro.getStorageInfoSync.mockImplementation(()=>({keys:[...rows.keys()]}))
  paymentFlow.signupPaymentScope.mockImplementation(actual.signupPaymentScope)
  paymentFlow.preparePaidSignup.mockImplementation(actual.preparePaidSignup)
  paymentFlow.recoverLatestPayment.mockImplementation(actual.recoverLatestPayment)
  paymentFlow.runPaymentFlow.mockImplementation(actual.runPaymentFlow)
  campusApi.announcementsPager.mockReturnValue(makePager([{items:[],hasMore:false}]))
  const pending={...signup('signup1','event','PENDING_PAYMENT'), paymentOrderId:'p3'}
  const signed={...pending,state:'SIGNED_UP'}
  const error=(code:number)=>new V2ApiError({code:'RESOURCE_NOT_FOUND',number:code,httpStatus:code,message:'missing',traceId:'t',retryable:false,details:{},envelope:true})
  campusApi.listMyActivitySignups.mockResolvedValue({items:fromList ? [pending] : []})
  const click=async (wrapper:VueWrapper<unknown>)=>(wrapper.vm as unknown as {signUp:(i:Record<string,unknown>)=>Promise<void>}).signUp(activity('event',{ticketAmountMinor:100}))
  const first=await mountPage()
  if (!fromList) {
    campusApi.getMyActivitySignup.mockRejectedValueOnce(error(404))
    campusApi.signUpForActivity.mockRejectedValueOnce(new Error('first response lost'))
    await click(first)
    campusApi.getMyActivitySignup.mockResolvedValueOnce(pending).mockResolvedValueOnce(signed)
    await click(first)
  }
  first.unmount()
  actual.resetPaymentFlowCache()
  campusApi.listMyActivitySignups.mockResolvedValue({items:[]})
  const second=await mountPage()
  campusApi.getMyActivitySignup.mockRejectedValueOnce(error(status as number))
  const reads=pay.mock.calls.length
  await click(second)
  expect(campusApi.signUpForActivity).toHaveBeenCalledTimes(fromList?0:1)
  expect(pay.mock.calls.slice(reads)).toEqual([['p3',{skipCache:true}]])
  second.unmount()
  pay.mockRestore()
})

it.each([404, 503])('ignores a delayed old signup list and recovers the new payment after restart with GET %i', async status => {
  const actual = await vi.importActual<typeof import('../../payments/payment-flow')>('../../payments/payment-flow')
  const money = await import('../../services/api/money')
  const pay = vi.spyOn(money, 'getPayment').mockImplementation(async id => ({ id, status: 'SUCCEEDED' }) as never)
  const rows = new Map<string, string>()
  taro.getStorageSync.mockImplementation(key => rows.get(key))
  taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
  taro.getStorageInfoSync.mockImplementation(() => ({ keys: [...rows.keys()] }))
  paymentFlow.signupPaymentScope.mockImplementation(actual.signupPaymentScope)
  paymentFlow.preparePaidSignup.mockImplementation(actual.preparePaidSignup)
  paymentFlow.recoverLatestPayment.mockImplementation(actual.recoverLatestPayment)
  paymentFlow.runPaymentFlow.mockImplementation(actual.runPaymentFlow)
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const item = activity('event', { ticketAmountMinor: 100 })
  const old = { ...signup('signup-old', 'event', 'CANCELLED'), paymentOrderId: 'p-old' }
  const pending = { ...signup('signup-new', 'event', 'PENDING_PAYMENT'), paymentOrderId: 'p-new' }
  const signed = { ...pending, state: 'SIGNED_UP' }
  const initial = await actual.preparePaidSignup('event')
  initial.remember('signup-old', 'p-old')
  let finishList!: (value: unknown) => void
  campusApi.listMyActivitySignups.mockImplementationOnce(() => new Promise(resolve => { finishList = resolve }))
  const first = await mountPage()
  campusApi.getMyActivitySignup.mockResolvedValueOnce(old).mockResolvedValueOnce(signed)
  campusApi.signUpForActivity.mockResolvedValueOnce({ signup: pending, payment: { id: 'p-new' }, activity: item })
  await (first.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }).signUp(item)
  finishList({ items: [old] })
  await flushPromises()
  expect((first.vm as unknown as { mySignups: Record<string, unknown> }).mySignups.event).toMatchObject(signed)
  expect((await actual.signupPaymentScope()).read('event')).toMatchObject({ paymentId: 'p-new', signupId: 'signup-new' })
  first.unmount()
  actual.resetPaymentFlowCache()
  campusApi.listMyActivitySignups.mockResolvedValue({ items: [] })
  const second = await mountPage()
  campusApi.getMyActivitySignup.mockRejectedValueOnce(new V2ApiError({
    code: 'RESOURCE_NOT_FOUND', number: status, httpStatus: status, message: 'unavailable',
    traceId: 't', retryable: false, details: {}, envelope: true,
  }))
  const reads = pay.mock.calls.length
  await (second.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }).signUp(item)
  expect(pay.mock.calls.slice(reads)).toEqual([['p-new', { skipCache: true }]])
  expect(campusApi.signUpForActivity).toHaveBeenCalledTimes(1)
  second.unmount()
  pay.mockRestore()
})

it.each([404, 503])('keeps the original POST receipt after a second page reads the previous payment while commit is pending, GET %i', async status => {
  campusApi.getMyActivitySignup.mockReset()
  const actual = await vi.importActual<typeof import('../../payments/payment-flow')>('../../payments/payment-flow')
  const money = await import('../../services/api/money')
  const pay = vi.spyOn(money, 'getPayment').mockImplementation(async id => ({ id, status: 'SUCCEEDED' }) as never)
  const rows = new Map<string, string>()
  taro.getStorageSync.mockImplementation(key => rows.get(key))
  taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
  taro.getStorageInfoSync.mockImplementation(() => ({ keys: [...rows.keys()] }))
  paymentFlow.signupPaymentScope.mockImplementation(actual.signupPaymentScope)
  paymentFlow.preparePaidSignup.mockImplementation(actual.preparePaidSignup)
  paymentFlow.recoverLatestPayment.mockImplementation(actual.recoverLatestPayment)
  paymentFlow.runPaymentFlow.mockImplementation(actual.runPaymentFlow)
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const item = activity('event', { ticketAmountMinor: 100 })
  const old = { ...signup('same-signup', 'event', 'CANCELLED'), paymentOrderId: 'p-old' }
  const pending = { ...old, state: 'PENDING_PAYMENT', paymentOrderId: 'p-new' }
  campusApi.listMyActivitySignups.mockResolvedValue({ items: [old] })
  const first = await mountPage()
  campusApi.getMyActivitySignup.mockResolvedValueOnce(old).mockResolvedValueOnce({ ...pending, state: 'SIGNED_UP' })
  let finishPost!: (value: unknown) => void
  campusApi.signUpForActivity.mockImplementationOnce(() => new Promise(resolve => { finishPost = resolve }))
  const click = (page: VueWrapper<unknown>) => (page.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }).signUp(item)
  const submitting = click(first)
  await vi.waitFor(() => expect(campusApi.signUpForActivity).toHaveBeenCalledTimes(1))
  const otherPage = await mountPage()
  finishPost({ signup: pending, payment: { id: 'p-new' }, activity: item })
  await submitting
  await flushPromises()
  expect((await actual.signupPaymentScope()).read('event')).toMatchObject({ paymentId: 'p-new' })
  expect(pay).toHaveBeenCalledWith('p-new', { skipCache: true })
  first.unmount()
  otherPage.unmount()
  actual.resetPaymentFlowCache()
  campusApi.listMyActivitySignups.mockResolvedValue({ items: [] })
  const restarted = await mountPage()
  campusApi.getMyActivitySignup.mockRejectedValueOnce(new V2ApiError({
    code: 'RESOURCE_NOT_FOUND', number: status, httpStatus: status, message: 'unavailable',
    traceId: 't', retryable: false, details: {}, envelope: true,
  }))
  const reads = pay.mock.calls.length
  await click(restarted)
  expect(pay.mock.calls.slice(reads)).toEqual([['p-new', { skipCache: true }]])
  expect(campusApi.signUpForActivity).toHaveBeenCalledTimes(1)
  restarted.unmount()
  pay.mockRestore()
})

it.each([true, false])('retries an interrupted replacement with its saved key only after explicit confirmation=%s', async confirm => {
  campusApi.getMyActivitySignup.mockReset()
  const actual = await vi.importActual<typeof import('../../payments/payment-flow')>('../../payments/payment-flow')
  const money = await import('../../services/api/money')
  const pay = vi.spyOn(money, 'getPayment').mockResolvedValue({ id: 'p-new', status: 'SUCCEEDED' } as never)
  const rows = new Map<string, string>()
  taro.getStorageSync.mockImplementation(key => rows.get(key))
  taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
  taro.getStorageInfoSync.mockImplementation(() => ({ keys: [...rows.keys()] }))
  taro.showModal.mockResolvedValue({ confirm })
  paymentFlow.signupPaymentScope.mockImplementation(actual.signupPaymentScope)
  paymentFlow.preparePaidSignup.mockImplementation(actual.preparePaidSignup)
  paymentFlow.recoverLatestPayment.mockImplementation(actual.recoverLatestPayment)
  paymentFlow.runPaymentFlow.mockImplementation(actual.runPaymentFlow)
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const scope = await actual.signupPaymentScope()
  scope.prepare('event').remember('same-signup', 'p-old')
  const original = scope.prepare('event', 'CANCELLED')
  actual.resetPaymentFlowCache()
  const old = { ...signup('same-signup', 'event', 'CANCELLED'), paymentOrderId: 'p-old' }
  const pending = { ...old, state: 'PENDING_PAYMENT', paymentOrderId: 'p-new' }
  campusApi.listMyActivitySignups.mockResolvedValue({ items: [old] })
  campusApi.getMyActivitySignup.mockResolvedValueOnce(old).mockResolvedValueOnce({ ...pending, state: 'SIGNED_UP' })
  campusApi.signUpForActivity.mockResolvedValue({ signup: pending, payment: { id: 'p-new' }, activity: activity('event') })
  const wrapper = await mountPage()
  await (wrapper.vm as unknown as { signUp: (item: Record<string, unknown>) => Promise<void> }).signUp(activity('event', { ticketAmountMinor: 100 }))
  expect(taro.showModal).toHaveBeenCalledTimes(1)
  if (confirm) {
    expect(campusApi.signUpForActivity).toHaveBeenCalledExactlyOnceWith('event', { idempotencyKey: original.key, skipRetry: true })
    expect(pay).toHaveBeenCalledWith('p-new', { skipCache: true })
  } else {
    expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
    expect((await actual.signupPaymentScope()).read('event')).toMatchObject({ key: original.key })
  }
  wrapper.unmount()
  pay.mockRestore()
})

it.each([
  ['refunded', '已全额退款'], ['partial-refunded', '部分退款'], ['closed', '已关闭'], ['cancelled', '支付已取消，可在锁座有效期内继续支付'],
])('shows the real %s payment outcome without declaring a successful signup', async (outcome, message) => {
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const wrapper = await mountPage()
  await (wrapper.vm as unknown as { settlePayment: (item: Record<string, unknown>, outcome: string) => Promise<void> }).settlePayment(activity('event'), outcome)
  expect(taro.showToast).toHaveBeenCalledWith({ title: message, icon: 'none' })
  expect(campusApi.getMyActivitySignup).not.toHaveBeenCalled()
  expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
  wrapper.unmount()
})

it.each([['paid', false], ['pending', true]])('keeps signup unconfirmed after %s when callbacks or signup reads remain unavailable', async (outcome, readFails) => {
  campusApi.getMyActivitySignup.mockReset()
  if (readFails) campusApi.getMyActivitySignup.mockRejectedValue(new Error('unavailable'))
  else campusApi.getMyActivitySignup.mockResolvedValue(signup('same-signup', 'event', 'PENDING_PAYMENT'))
  campusApi.announcementsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const wrapper = await mountPage()
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  try {
    const settling = (wrapper.vm as unknown as { settlePayment: (item: Record<string, unknown>, outcome: string) => Promise<void> }).settlePayment(activity('event'), outcome as string)
    await vi.advanceTimersByTimeAsync(8000)
    await settling
    expect(campusApi.getMyActivitySignup).toHaveBeenCalledTimes(9)
    expect(campusApi.signUpForActivity).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenLastCalledWith({
      title: outcome === 'paid' ? '支付成功，报名确认中' : '支付结果确认中，请稍后刷新', icon: 'none',
    })
  } finally {
    vi.useRealTimers()
    wrapper.unmount()
  }
})
