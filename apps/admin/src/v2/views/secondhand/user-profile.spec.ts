import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h, inject, provide, useAttrs, type InjectionKey } from 'vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import Profile from './user-profile.vue'


vi.mock('../../api/admin', () => ({
  getSecondhandUserProfile: vi.fn(),
  lookupSecondhandUserByPhone: vi.fn(),
  // 视图在 Promise.allSettled 里并行拉信用合计（getUserRating），缺省导出会让 vitest
  // 抛「No export」串进 allSettled 结果与页面文本断言；这里补齐空成功体。
  getUserRating: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const USER_ID = '018f0000-0000-7000-8000-00000000d1a1'
const profileView = {
  userId: USER_ID,
  verification: 'VERIFIED',
  listingStats: { total: 3, onSale: 1, reviewing: 1, rejected: 0, sold: 1 },
  orderStats: { buyerTotal: 2, buyerCompleted: 2, sellerTotal: 1, sellerCompleted: 0 },
  // TODO(backend): 契约从 credit(score/sufficientData) 切到 rating(positiveCount/totalCount/rate)；
  // 单测先用新形状，旧 credit 字段保留以兼容防御性读取。
  rating: { positiveRate: 92, positiveCount: 12, totalCount: 13, rate: 92 },
  recentListings: [
    { id: '018f0000-0000-7000-8000-00000000e1e1', title: 'Graduate exam papers', state: 'ON_SALE', createdAt: '2026-09-30T02:00:00Z' },
  ],
  auditedAt: '2026-09-30T04:00:00Z',
  identity: { displayName: 'Student A', phone: '13800138000', userId: USER_ID },
  listings: [{ id: 'listing-full-1', title: 'Mechanical Keyboard', state: 'ON_SALE', createdAt: '2026-09-30T02:00:00Z' }],
  orders: [
    {
      id: 'order-full-1',
      orderNo: 'SH-1001',
      role: 'BUYER',
      state: 'COMPLETED',
      amountMinor: 9900,
      createdAt: '2026-09-29T02:00:00Z',
      arbitrationCaseId: '018f0000-0000-7000-8000-00000000a1b2',
    },
    { id: 'order-quiet-1', orderNo: 'SH-1002', role: 'SELLER', state: 'COMPLETED', amountMinor: 500, createdAt: '2026-09-28T02:00:00Z' },
  ],
  errandOrders: [{ id: 'errand-1', role: 'PUBLISHER', state: 'COMPLETED_AUTO', createdAt: '2026-09-28T02:00:00Z' }],
  conversations: [{ conversationId: 'conversation-1', listingId: 'listing-full-1', messages: [{ id: 'message-1', body: 'Hello', sentAt: '2026-09-30T03:00:00Z', readStatus: 'READ', readAt: '2026-09-30T03:01:00Z', contentState: 'DESTROYED', attachmentPresent: false }] }],
  creditEvents: [{ delta: 2, reasonCode: 'TRADE_COMPLETED', sourceRef: 'order-full-1', occurredAt: '2026-09-29T04:00:00Z' }],
  ratings: { available: false, items: [] },
}

const ROW: InjectionKey<Record<string, unknown>> = Symbol('el-table-row')

/**
 * 通用 stub 里的 {@code ElTableColumn} 用一份硬编码假行渲染插槽，列插槽根本拿不到真实 row，
 * 单元格内容的断言会变成同义反复。这里换成"逐行渲染 + 按 prop 取格"的最小替身，
 * 才能真的验证案号落进了单元格、无争议行显示占位符。
 */
function rowAwareTableStubs() {
  const RowScope = defineComponent({
    props: { row: { type: Object, required: true } },
    setup(props, { slots }) {
      provide(ROW, props.row as Record<string, unknown>)
      return () => slots.default?.()
    },
  })
  return {
    ElTable: defineComponent({
      props: { data: { type: Array, default: () => [] } },
      setup(props, { slots }) {
        return () =>
          h(
            'table',
            { class: 'el-table' },
            (props.data as Record<string, unknown>[]).map((row) =>
              h(RowScope, { row }, { default: () => slots.default?.({ row }) }),
            ),
          )
      },
    }),
    ElTableColumn: defineComponent({
      setup(_, { slots }) {
        const row = inject(ROW, {})
        const prop = (useAttrs().prop as string | undefined) ?? ''
        return () =>
          h('td', { 'data-prop': prop }, slots.default ? slots.default({ row }) : String(row[prop] ?? ''))
      },
    }),
  }
}

async function mountPage() {
  const wrapper = mount(Profile, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getSecondhandUserProfile.mockResolvedValue(profileView as never)
  mockAdminApi.getUserRating.mockResolvedValue({ totalCount: 0, rate: 0 } as never)
})

describe('V2 secondhand user 360 profile', () => {
  it('starts ready without a profile and makes no request', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.profile).toBeNull()
    expect(mockAdminApi.getSecondhandUserProfile).not.toHaveBeenCalled()
  })

  it('loads a profile after user ID and reason are provided', async () => {
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(mockAdminApi.getSecondhandUserProfile).toHaveBeenCalledWith(USER_ID, 'complaint review audit')
    expect(wrapper.vm.profile?.listingStats.total).toBe(3)
    expect((wrapper.vm.profile as unknown as { rating: { rate: number } }).rating.rate).toBe(92)
    expect(wrapper.vm.profile?.recentListings).toHaveLength(1)
  })

  it('supports exact phone lookup and fills the profile ID', async () => {
    mockAdminApi.lookupSecondhandUserByPhone.mockResolvedValue({
      userId: USER_ID,
      displayName: 'Student A',
      phone: '13800138000',
      auditedAt: '2026-09-30T04:00:00Z',
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.phone = '13800138000'
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.lookupByPhone()
    expect(mockAdminApi.lookupSecondhandUserByPhone).toHaveBeenCalledWith('13800138000', 'complaint review audit')
    expect(wrapper.vm.userId).toBe(USER_ID)
  })

  it('phone lookup switches user: the previous profile is cleared, not left on screen', async () => {
    mockAdminApi.lookupSecondhandUserByPhone.mockResolvedValue({
      userId: '018f9999-9999-7999-8999-99999999b2b2',
      displayName: 'Student B',
      phone: '13900139000',
      auditedAt: '2026-10-01T04:00:00Z',
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(wrapper.vm.profile?.identity.userId).toBe(USER_ID)

    wrapper.vm.phone = '13900139000'
    await wrapper.vm.lookupByPhone()
    expect(wrapper.vm.userId).toBe('018f9999-9999-7999-8999-99999999b2b2')
    // 回归：换人查询后上一份档案必须清空——表单已是新用户，屏上不能再挂着 Student A 的画像
    expect(wrapper.vm.profile).toBeNull()
  })

  it('enters the error phase without pretending the load succeeded', async () => {
    mockAdminApi.getSecondhandUserProfile.mockRejectedValue(new Error('forbidden'))
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('forbidden')
    expect(wrapper.vm.profile).toBeNull()
  })

  it('exposes the admin identity and full history data', async () => {
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(wrapper.text()).toContain('13800138000')
    // auditedAt 走 formatRfc3339 本地化展示，不直出原始 UTC ISO 串
    expect(wrapper.text()).not.toContain('2026-09-30T04:00:00Z')
    expect(wrapper.vm.profile?.identity.displayName).toBe('Student A')
    expect(wrapper.vm.profile?.listings[0]?.title).toBe('Mechanical Keyboard')
    expect(wrapper.vm.profile?.orders[0]?.orderNo).toBe('SH-1001')
    expect(wrapper.vm.profile?.errandOrders[0]?.state).toBe('COMPLETED_AUTO')
    expect(wrapper.vm.profile?.conversations[0]?.messages[0]?.contentState).toBe('DESTROYED')
    expect(wrapper.vm.profile?.conversations[0]?.messages[0]?.attachmentPresent).toBe(false)
    expect(wrapper.vm.profile?.creditEvents[0]?.reasonCode).toBe('TRADE_COMPLETED')
  })

  it('renders the arbitration case id so the operator can copy it for ruling, and dashes the quiet rows', async () => {
    const wrapper = mount(Profile, createGlobalConfig({ stubs: rowAwareTableStubs() }))
    await flushPromises()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()

    expect(wrapper.vm.profile?.orders[0]?.arbitrationCaseId).toBe('018f0000-0000-7000-8000-00000000a1b2')
    expect(wrapper.vm.profile?.orders[1]?.arbitrationCaseId).toBeUndefined()

    // 案号是"订单处置"里裁决/执行的寻址键；案卷是密文列，订单列表下不了它——
    // 这一格是它在页面内唯一的可发现来源，必须真的渲染出来。
    const cells = wrapper.findAll('td[data-prop="arbitrationCaseId"]')
    expect(cells).toHaveLength(2)
    expect(cells[0]?.text()).toBe('018f0000-0000-7000-8000-00000000a1b2')
    // 无争议行如实显示占位符，不拿别的案号顶上（拿错了会把裁决打在别人的案子上）。
    expect(cells[1]?.text()).toBe('—')
  })
})
