/**
 * 运营概况页（V2）交互测试。
 *
 * 重点钉住三件诚实性事实：
 * 1. 各待办队列的查询参数必须与契约一致（reviewOnly/status/state 都是真实服务端参数）；
 * 2. 举报没有服务端状态筛选，PENDING 是本地筛的，note 必须跟着出现；
 * 3. 队列之间用 allSettled 隔离——一个队列失败不能拖垮整页。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']

const mockAdminApi = {
  statsOverview: vi.fn(),
  listAdminContents: vi.fn(),
  listAdminReports: vi.fn(),
  listAdminVerifications: vi.fn(),
  listSecondhandReviewQueue: vi.fn(),
  listFeedback: vi.fn(),
  listErrandRescueQueue: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function statsBody(): Schemas['AdminStatsOverview'] {
  return {
    tenantId: '101',
    scope: 'CURRENT_TENANT',
    rangeDays: 30,
    generatedAt: '2026-10-08T03:00:00Z',
    truncated: false,
    totals: {
      publishedContentCount: 120,
      newContentCount: 33,
      activeUserCount: 456,
      newVerificationCount: 7,
      orderCount: 88,
      gmvAmountMinor: 1234500,
      currency: 'CNY',
    },
    tenants: [],
  }
}

function contentRow(overrides: Partial<Schemas['AdminContentRecord']> = {}): Schemas['AdminContentRecord'] {
  return {
    contentId: ID,
    tenantId: '101',
    kind: 'POST',
    state: 'UNDER_REVIEW',
    pinned: false,
    collapsed: false,
    title: '待审帖子标题',
    submittedAt: '2026-10-07T12:00:00Z',
    ...overrides,
  }
}

function reportRow(overrides: Partial<Schemas['AdminReport']> = {}): Schemas['AdminReport'] {
  return {
    id: ID,
    targetType: 'CONTENT',
    targetId: ID,
    reporterId: ID,
    reason: 'SPAM',
    status: 'PENDING',
    createdAt: '2026-10-07T09:00:00Z',
    ...overrides,
  }
}

function page<T>(items: T[]): { items: T[]; nextCursor: null; hasMore: boolean } {
  return { items, nextCursor: null, hasMore: false }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAuthApi.me.mockResolvedValue({ nickname: '张运营' })
  mockAdminApi.statsOverview.mockResolvedValue(statsBody())
  mockAdminApi.listAdminContents.mockResolvedValue(page([contentRow()]))
  mockAdminApi.listAdminReports.mockResolvedValue(page([reportRow(), reportRow({ id: ID + '2', status: 'UPHELD' })]))
  mockAdminApi.listAdminVerifications.mockResolvedValue(page<Schemas['StudentVerification']>([
    {
      id: ID,
      status: 'PENDING',
      verificationType: 'STUDENT_CARD',
      studentNumberMasked: '2022****01',
      submittedAt: '2026-10-07T08:00:00Z',
    },
  ]))
  mockAdminApi.listSecondhandReviewQueue.mockResolvedValue(page<Schemas['SecondhandListing']>([
    {
      id: ID,
      seller: { authorId: ID, handle: '卖家甲', verification: 'VERIFIED' },
      title: '九成新自行车',
      priceAmountMinor: 19900,
      currency: 'CNY',
      state: 'REVIEWING',
      createdAt: '2026-10-07T07:00:00Z',
    },
  ]))
  mockAdminApi.listFeedback.mockResolvedValue(page<Schemas['Feedback']>([
    { id: ID, state: 'OPEN', category: 'BUG', content: '支付页白屏', createdAt: '2026-10-07T06:00:00Z' },
  ]))
  mockAdminApi.listErrandRescueQueue.mockResolvedValue(page<Schemas['AdminErrandOrderRow']>([
    {
      id: ID,
      orderNo: 'ER20261008001',
      state: 'DELIVERED_AWAITING_CONFIRMATION',
      blockReason: 'EVIDENCE_INCOMPLETE',
      riskLevel: 'HIGH',
      disputeStatus: 'NONE',
      publisherId: ID,
      rewardAmountMinor: 500,
      currency: 'CNY',
      createdAt: '2026-10-07T05:00:00Z',
      version: 1,
    },
  ]))
})

describe('运营概况页（V2）', () => {
  it('首屏并发拉取指标与六个待办队列，查询参数逐一对齐契约', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.statsOverview).toHaveBeenCalledWith({ rangeDays: 30 })
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({ reviewOnly: true, limit: 5 })
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledWith({ limit: 20 })
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledWith({ status: 'PENDING', limit: 5 })
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledWith({ state: 'REVIEWING', limit: 5 })
    expect(mockAdminApi.listFeedback).toHaveBeenCalledWith({ state: 'OPEN', limit: 5 })
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledWith({ limit: 5 })
    expect(wrapper.vm.queues.length).toBe(6)
    wrapper.unmount()
  })

  it('KPI 卡渲染 totals 七项；缺省指标按未下发口径显示，不补造数字', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.kpiCards.map((c: { key: string }) => c.key))
      .toEqual(['activeUsers', 'newContent', 'publishedContent', 'newVerifications', 'orders', 'gmv', 'refund'])
    expect(wrapper.vm.kpiCards[0].value).toBe('456')
    expect(wrapper.vm.kpiCards[6].value).toBe('admin.v2.common.notIssued')
    wrapper.unmount()
  })

  it('举报待裁决是本地筛选：只留 PENDING 行，note 必须说明', async () => {
    const wrapper = await mountPage()
    const reports = wrapper.vm.queues.find((q: { key: string }) => q.key === 'reports')
    expect(reports.items.length).toBe(1)
    expect(reports.items[0].tagText).toBe('PENDING')
    expect(reports.note).toContain('admin.v2.overview.reportsLocalNote')
    wrapper.unmount()
  })

  it('单个队列失败不拖垮整页：失败卡进 error 相位，其余照常', async () => {
    mockAdminApi.listAdminVerifications.mockRejectedValueOnce(new Error('403'))
    const wrapper = await mountPage()
    const verifications = wrapper.vm.queues.find((q: { key: string }) => q.key === 'verifications')
    const contents = wrapper.vm.queues.find((q: { key: string }) => q.key === 'contents')
    expect(verifications.phase).toBe('error')
    expect(verifications.errorText).not.toBe('')
    expect(contents.phase).toBe('success')
    expect(wrapper.vm.statsPhase).toBe('success')
    wrapper.unmount()
  })

  it('待办条目超过一屏宽度时截到 5 条，完整队列去对应页处理', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(
      page(Array.from({ length: 9 }, (_, i) => contentRow({ contentId: `${ID}${i}` }))))
    const wrapper = await mountPage()
    const contents = wrapper.vm.queues.find((q: { key: string }) => q.key === 'contents')
    expect(contents.items.length).toBe(5)
    wrapper.unmount()
  })

  it('刷新按钮重打指标与全部队列；切统计窗口只重打指标', async () => {
    const wrapper = await mountPage()
    mockAdminApi.statsOverview.mockClear()
    mockAdminApi.listAdminContents.mockClear()
    await wrapper.vm.reloadAll()
    expect(mockAdminApi.statsOverview).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledTimes(1)

    mockAdminApi.statsOverview.mockClear()
    mockAdminApi.listAdminContents.mockClear()
    wrapper.vm.rangeDays = 7
    await flushPromises()
    expect(mockAdminApi.statsOverview).toHaveBeenCalledWith({ rangeDays: 7 })
    expect(mockAdminApi.listAdminContents).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
