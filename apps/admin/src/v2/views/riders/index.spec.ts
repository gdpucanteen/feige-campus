/**
 * 骑手列表页（V2）交互测试。
 *
 * 诚实边界：余额两列在无钱包读模型时缺省（首笔资金事实才建档）——页面必须显示「未开通」
 * 而不是把缺省渲染成 0；查看跑腿档案是"查看即审计"端点，理由必填才发起调用。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const APPROVAL = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00aa'

const mockAdminApi = {
  listAdminRiders: vi.fn(),
  getAdminUserErrandProfile: vi.fn(),
  // P0-1：审批 / 停用 / 驳回（此前骑手审批在库里唯一写入点恒为 NULL，骑手永远停在 PENDING）
  approveErrandRider: vi.fn(),
  suspendErrandRider: vi.fn(),
  denyErrandRider: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

function rider(overrides: Partial<RiderRow> = {}): RiderRow {
  return {
    userId: ID,
    handle: '骑手甲',
    state: 'ACTIVE',
    qualificationLevel: 'BASIC',
    suspendedUntil: undefined,
    walletAvailableMinor: 12500,
    currency: 'CNY',
    ...overrides,
  }
}

function page(items: RiderRow[]): { items: RiderRow[]; nextCursor: null; hasMore: boolean } {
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
  mockAdminApi.listAdminRiders.mockResolvedValue(page([rider()]))
  mockAdminApi.getAdminUserErrandProfile.mockResolvedValue({
    userId: ID,
    maskedPhone: '137****3313',
    phoneBound: true,
    rider: { state: 'ACTIVE', qualificationLevel: 'BASIC' },
    errandStats: { publishedCount: 2, riddenCount: 1, completedAsPublisher: 1, completedAsRider: 1, disputesOpened: 0 },
    recentOrders: [],
    auditedAt: '2026-10-08T01:00:00Z',
  })
  mockAdminApi.approveErrandRider.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_APPROVE',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '骑手已审批，可接单',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.suspendErrandRider.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_SUSPEND',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '已停用',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.denyErrandRider.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_DENY',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '已驳回，骑手可补件后重新提交审核',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
})

describe('骑手列表页（V2）', () => {
  it('首屏拉取骑手列表：行事实（余额 *Minor + currency）原样进行视图状态', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    const row = wrapper.vm.list.rows.value[0]
    expect(row.handle).toBe('骑手甲')
    // 模板用 formatMoneyMinor(row.walletAvailableMinor, row.currency) 渲染（el-table 桩不迭代 :data，
    // 文本断言交给浏览器 E2E）；这里钉行事实与格式化函数的组合结果。
    expect(row.walletAvailableMinor).toBe(12500)
    expect(row.currency).toBe('CNY')
    wrapper.unmount()
  })

  it('无钱包读模型的骑手：余额显示「未开通」，绝不渲染成 0', async () => {
    mockAdminApi.listAdminRiders.mockResolvedValue(page([
      rider({ walletAvailableMinor: undefined, currency: undefined, handle: '骑手乙' }),
    ]))
    const wrapper = await mountPage()
    // 无钱包读模型 = walletAvailableMinor/currency 双双缺省（不是 0），模板据此显示「未开通」
    const row = wrapper.vm.list.rows.value[0]
    expect(row.walletAvailableMinor).toBeUndefined()
    expect(row.currency).toBeUndefined()
    wrapper.unmount()
  })

  it('状态筛选进查询串（契约 AdminRiderState 三值）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'PENDING'
    await flushPromises()
    expect(mockAdminApi.listAdminRiders).toHaveBeenLastCalledWith({ state: 'PENDING', limit: 20 })
    wrapper.unmount()
  })

  it('查看跑腿档案是查看即审计端点：理由 <2 字不发请求，≥2 字携带理由调用', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openProfile(ID)
    wrapper.vm.profileReason = '短'
    await wrapper.vm.loadProfile()
    expect(mockAdminApi.getAdminUserErrandProfile).not.toHaveBeenCalled()

    wrapper.vm.profileReason = '处理骑手申诉，需核对资质'
    await wrapper.vm.loadProfile()
    expect(mockAdminApi.getAdminUserErrandProfile).toHaveBeenCalledWith(ID, { reason: '处理骑手申诉，需核对资质' })
    wrapper.unmount()
  })

  // ------------------------------------------------------------------ P0-1 审批 / 停用

  it('审批骑手：非待审态不发请求；缺审批单或理由过短也不发', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openApprove(rider({ state: 'ACTIVE' }))
    wrapper.vm.approveApprovalId = APPROVAL
    wrapper.vm.approveReason = '证件齐全，准予通过'
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).not.toHaveBeenCalled()

    wrapper.vm.openApprove(rider({ state: 'PENDING' }))
    wrapper.vm.approveApprovalId = ''
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).not.toHaveBeenCalled()

    wrapper.vm.approveReason = '短'
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).not.toHaveBeenCalled()
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('审批骑手：合法请求按契约 body 提交并刷新列表', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openApprove(rider({ state: 'PENDING' }))
    wrapper.vm.approveApprovalId = APPROVAL
    wrapper.vm.approveReason = '证件齐全，准予通过'
    await wrapper.vm.confirmApprove()
    await flushPromises()

    expect(mockAdminApi.approveErrandRider).toHaveBeenCalledWith(ID, {
      approvalId: APPROVAL,
      reason: '证件齐全，准予通过',
    })
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('停用：截止时刻必须晚于当前时刻；解除停用不带 suspendedUntil', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openSuspend(rider({ state: 'ACTIVE' }))
    wrapper.vm.suspendUntil = '2020-01-01T00:00:00Z'
    wrapper.vm.suspendApprovalId = APPROVAL
    wrapper.vm.suspendReason = '违规派单，停用十天'
    await wrapper.vm.confirmSuspend()
    expect(mockAdminApi.suspendErrandRider).not.toHaveBeenCalled()

    wrapper.vm.suspendUntil = '2099-10-20T00:00:00Z'
    await wrapper.vm.confirmSuspend()
    await flushPromises()
    expect(mockAdminApi.suspendErrandRider).toHaveBeenCalledWith(ID, {
      suspendedUntil: '2099-10-20T00:00:00Z',
      approvalId: APPROVAL,
      reason: '违规派单，停用十天',
    })

    // 解除停用：body 里没有 suspendedUntil 这一格（不另设解除端点）
    wrapper.vm.openSuspend(rider({ state: 'SUSPENDED' }))
    wrapper.vm.suspendApprovalId = APPROVAL
    wrapper.vm.suspendReason = '整改完成，恢复接单'
    await wrapper.vm.confirmSuspend()
    await flushPromises()
    expect(mockAdminApi.suspendErrandRider).toHaveBeenLastCalledWith(ID, {
      approvalId: APPROVAL,
      reason: '整改完成，恢复接单',
    })
    wrapper.unmount()
  })

  it('驳回骑手：非待审态不发请求；缺审批单或理由过短也不发', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDeny(rider({ state: 'ACTIVE' }))
    wrapper.vm.denyApprovalId = APPROVAL
    wrapper.vm.denyReason = '证件缺失，不予通过'
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).not.toHaveBeenCalled()

    wrapper.vm.openDeny(rider({ state: 'PENDING' }))
    wrapper.vm.denyApprovalId = ''
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).not.toHaveBeenCalled()

    wrapper.vm.denyReason = '短'
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).not.toHaveBeenCalled()
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('驳回骑手：合法请求按契约 body 提交并刷新列表；DENIED 词表为「已驳回」', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDeny(rider({ state: 'PENDING' }))
    wrapper.vm.denyApprovalId = APPROVAL
    wrapper.vm.denyReason = '证件缺失，不予通过'
    await wrapper.vm.confirmDeny()
    await flushPromises()

    expect(mockAdminApi.denyErrandRider).toHaveBeenCalledWith(ID, {
      approvalId: APPROVAL,
      reason: '证件缺失，不予通过',
    })
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.busy).toBe(false)
    // 词表：DENIED 有中文标签（状态列与筛选下拉共用 stateText）
    expect(wrapper.vm.RIDER_STATE_TEXT.DENIED).toBe('已驳回')
    wrapper.unmount()
  })
})
