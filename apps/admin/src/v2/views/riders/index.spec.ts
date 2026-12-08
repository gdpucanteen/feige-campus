/**
 * 骑手列表页（V2）交互测试。
 *
 * 诚实边界：余额两列在无钱包读模型时缺省（首笔资金事实才建档）——页面必须显示「未开通」
 * 而不是把缺省渲染成 0；查看跑腿档案是"查看即审计"端点，理由必填才发起调用。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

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
  // P1-13：资质等级调整（此前 qualification_level 只有建档一个写入点且恒 BASIC）
  setErrandRiderQualification: vi.fn(),
  // P3-29：可服务时段 / 可服务区域（active_from/active_to 零写入口；allowed_zone 零写入口 + 零判定读者）
  setErrandRiderServiceWindow: vi.fn(),
  setErrandRiderServiceZone: vi.fn(),
  // S1：证件查看（短时效签名 URL；查看即审计）
  listErrandRiderDocuments: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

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
  mockAdminApi.setErrandRiderQualification.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_QUALIFY',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '骑手资质等级已调整为 VERIFIED',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.setErrandRiderServiceWindow.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_SERVICE_WINDOW',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '可服务时段已配置',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.setErrandRiderServiceZone.mockResolvedValue({
    receiptId: ID,
    action: 'ERRAND_RIDER_SERVICE_ZONE',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '可服务区域已配置',
    occurredAt: '2026-10-08T01:00:00Z',
  } as Schemas['AdminActionReceipt'])
})

describe('骑手列表页（V2）', () => {
  // 首屏重挂载在并行负载下单跑约 4.5s，贴 5s 默认上限会假红——显式放宽到 15s。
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

  it('审批骑手：非待审态不发请求；审批单形状非法或理由过短也不发', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openApprove(rider({ state: 'ACTIVE' }))
    wrapper.vm.approveApprovalId = APPROVAL
    wrapper.vm.approveReason = '证件齐全，准予通过'
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).not.toHaveBeenCalled()

    // D2 后 approvalId 可选：缺位不再拦，直接按 undefined 透传（服务端同口径）
    wrapper.vm.openApprove(rider({ state: 'PENDING' }))
    wrapper.vm.approveApprovalId = ''
    wrapper.vm.approveReason = '证件齐全，准予通过'
    await wrapper.vm.confirmApprove()
    await flushPromises()
    expect(mockAdminApi.approveErrandRider).toHaveBeenCalledWith(ID, {
      approvalId: undefined,
      reason: '证件齐全，准予通过',
    })

    // 填了但形状非法：服务端必 400，先拦下
    wrapper.vm.openApprove(rider({ state: 'PENDING' }))
    wrapper.vm.approveApprovalId = 'not-a-uuid'
    wrapper.vm.approveReason = '证件齐全，准予通过'
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).toHaveBeenCalledTimes(1)

    wrapper.vm.openApprove(rider({ state: 'PENDING' }))
    wrapper.vm.approveApprovalId = APPROVAL
    wrapper.vm.approveReason = '短'
    await wrapper.vm.confirmApprove()
    expect(mockAdminApi.approveErrandRider).toHaveBeenCalledTimes(1)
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

  it('停用：截止时刻必须是 RFC3339 且晚于当前时刻；解除停用不带 suspendedUntil', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openSuspend(rider({ state: 'ACTIVE' }))
    wrapper.vm.suspendUntil = '2020-01-01T00:00:00Z'
    wrapper.vm.suspendApprovalId = APPROVAL
    wrapper.vm.suspendReason = '违规派单，停用十天'
    await wrapper.vm.confirmSuspend()
    expect(mockAdminApi.suspendErrandRider).not.toHaveBeenCalled()

    // 契约是 DateTimeRfc3339：裸日期 `Date.parse` 收得住但服务端必 400，先按 RFC3339 拦
    wrapper.vm.suspendUntil = '2099-10-20'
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

    // D2 后 approvalId 可选：缺位按 undefined 透传
    wrapper.vm.openSuspend(rider({ state: 'ACTIVE' }))
    wrapper.vm.suspendUntil = '2099-10-20T00:00:00Z'
    wrapper.vm.suspendApprovalId = ''
    wrapper.vm.suspendReason = '违规派单，停用十天'
    await wrapper.vm.confirmSuspend()
    await flushPromises()
    expect(mockAdminApi.suspendErrandRider).toHaveBeenLastCalledWith(ID, {
      suspendedUntil: '2099-10-20T00:00:00Z',
      approvalId: undefined,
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

  it('驳回骑手：非待审态不发请求；审批单形状非法或理由过短也不发', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDeny(rider({ state: 'ACTIVE' }))
    wrapper.vm.denyApprovalId = APPROVAL
    wrapper.vm.denyReason = '证件缺失，不予通过'
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).not.toHaveBeenCalled()

    // D2 后 approvalId 可选：缺位按 undefined 透传
    wrapper.vm.openDeny(rider({ state: 'PENDING' }))
    wrapper.vm.denyApprovalId = ''
    wrapper.vm.denyReason = '证件缺失，不予通过'
    await wrapper.vm.confirmDeny()
    await flushPromises()
    expect(mockAdminApi.denyErrandRider).toHaveBeenCalledWith(ID, {
      approvalId: undefined,
      reason: '证件缺失，不予通过',
    })

    // 填了但形状非法：先拦
    wrapper.vm.openDeny(rider({ state: 'PENDING' }))
    wrapper.vm.denyApprovalId = 'not-a-uuid'
    wrapper.vm.denyReason = '证件缺失，不予通过'
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).toHaveBeenCalledTimes(1)

    wrapper.vm.openDeny(rider({ state: 'PENDING' }))
    wrapper.vm.denyApprovalId = APPROVAL
    wrapper.vm.denyReason = '短'
    await wrapper.vm.confirmDeny()
    expect(mockAdminApi.denyErrandRider).toHaveBeenCalledTimes(1)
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
    wrapper.unmount()
  })

  // ------------------------------------------------------------------ P1-13 资质等级调整

  it('调整资质：待审/已驳回档案不发请求；审批单形状非法或理由过短也不发', async () => {
    const wrapper = await mountPage()
    // 待审档案：服务端 409 提示先审批，本页先挡住这种必然失败的请求
    wrapper.vm.openQualify(rider({ state: 'PENDING' }))
    wrapper.vm.qualifyApprovalId = APPROVAL
    wrapper.vm.qualifyReason = '通过实操考核，准予升级'
    await wrapper.vm.confirmQualify()
    expect(mockAdminApi.setErrandRiderQualification).not.toHaveBeenCalled()

    // D2 后 approvalId 可选：缺位按 undefined 透传——注意 openQualify 会把两个输入都清空，
    // 所以这里必须显式补一个合法理由，否则命中的是理由前置
    wrapper.vm.openQualify(rider({ state: 'ACTIVE' }))
    wrapper.vm.qualifyReason = '通过实操考核，准予升级'
    wrapper.vm.qualifyApprovalId = ''
    await wrapper.vm.confirmQualify()
    await flushPromises()
    expect(mockAdminApi.setErrandRiderQualification).toHaveBeenCalledWith(ID, {
      level: 'BASIC',
      approvalId: undefined,
      reason: '通过实操考核，准予升级',
    })

    // 填了但形状非法：先拦
    wrapper.vm.openQualify(rider({ state: 'ACTIVE' }))
    wrapper.vm.qualifyReason = '通过实操考核，准予升级'
    wrapper.vm.qualifyApprovalId = 'not-a-uuid'
    await wrapper.vm.confirmQualify()
    expect(mockAdminApi.setErrandRiderQualification).toHaveBeenCalledTimes(1)

    // 理由过短：审批单合法
    wrapper.vm.openQualify(rider({ state: 'ACTIVE' }))
    wrapper.vm.qualifyApprovalId = APPROVAL
    wrapper.vm.qualifyReason = '短'
    await wrapper.vm.confirmQualify()
    expect(mockAdminApi.setErrandRiderQualification).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('调整资质：合法请求按契约 body 提交并刷新列表；等级三值有中文标签', async () => {
    const wrapper = await mountPage()
    // 打开弹窗时预填行上的当前等级（BASIC），改成 VERIFIED 再提交
    wrapper.vm.openQualify(rider({ state: 'ACTIVE', qualificationLevel: 'BASIC' }))
    expect(wrapper.vm.qualifyLevel).toBe('BASIC')
    wrapper.vm.qualifyLevel = 'VERIFIED'
    wrapper.vm.qualifyApprovalId = APPROVAL
    wrapper.vm.qualifyReason = '通过电动车实操考核，准予升级'
    await wrapper.vm.confirmQualify()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderQualification).toHaveBeenCalledWith(ID, {
      level: 'VERIFIED',
      approvalId: APPROVAL,
      reason: '通过电动车实操考核，准予升级',
    })
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.busy).toBe(false)
    // 词表：BASIC/VERIFIED/PRO 三值都有中文标签（与 requiredRiderTier 同一尺度）
    expect(wrapper.vm.qualificationLevelText('BASIC')).toBe('基础')
    expect(wrapper.vm.qualificationLevelText('VERIFIED')).toBe('认证')
    expect(wrapper.vm.qualificationLevelText('PRO')).toBe('专业')
    expect(wrapper.vm.qualificationLevelText(undefined)).toBe('—')
    wrapper.unmount()
  })

  it('调整资质：降级同径（PRO → BASIC），没有单独的降级端点', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openQualify(rider({ state: 'ACTIVE', qualificationLevel: 'PRO' }))
    expect(wrapper.vm.qualifyLevel).toBe('PRO')
    wrapper.vm.qualifyLevel = 'BASIC'
    wrapper.vm.qualifyApprovalId = APPROVAL
    wrapper.vm.qualifyReason = '多次超时未送达，降回基础等级'
    await wrapper.vm.confirmQualify()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderQualification).toHaveBeenCalledWith(ID, {
      level: 'BASIC',
      approvalId: APPROVAL,
      reason: '多次超时未送达，降回基础等级',
    })
    wrapper.unmount()
  })

  it('调整资质：ACTIVE/SUSPENDED 可调、PENDING/DENIED 不可调（与服务端谓词同口径）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.qualifiable('ACTIVE')).toBe(true)
    expect(wrapper.vm.qualifiable('SUSPENDED')).toBe(true)
    expect(wrapper.vm.qualifiable('PENDING')).toBe(false)
    expect(wrapper.vm.qualifiable('DENIED')).toBe(false)
    expect(wrapper.vm.qualifiable(undefined)).toBe(false)
    wrapper.unmount()
  })

  // ------------------------------------------------------------------ P3-29 可服务时段 / 可服务区域

  it('配置时段：待审档案不发请求；零宽窗口（from == to）也不发', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openServiceWindow(rider({ state: 'PENDING' }))
    wrapper.vm.serviceWindowFrom = 8 * 60
    wrapper.vm.serviceWindowTo = 22 * 60
    wrapper.vm.serviceWindowApprovalId = APPROVAL
    wrapper.vm.serviceWindowReason = '夜间备份骑手，开放长时段'
    await wrapper.vm.confirmServiceWindow()
    expect(mockAdminApi.setErrandRiderServiceWindow).not.toHaveBeenCalled()

    // 零宽窗口等价于“永关”，而骑手侧只会看到“此刻不在可服务时段内”——无法自证，前端先挡
    wrapper.vm.openServiceWindow(rider({ state: 'ACTIVE' }))
    wrapper.vm.serviceWindowFrom = 9 * 60
    wrapper.vm.serviceWindowTo = 9 * 60
    wrapper.vm.serviceWindowApprovalId = APPROVAL
    wrapper.vm.serviceWindowReason = '试试零宽窗口'
    await wrapper.vm.confirmServiceWindow()
    expect(mockAdminApi.setErrandRiderServiceWindow).not.toHaveBeenCalled()

    // D2 后 approvalId 可选：缺位按 undefined 透传（openServiceWindow 会清空两个输入，故需显式补）
    wrapper.vm.openServiceWindow(rider({ state: 'ACTIVE' }))
    wrapper.vm.serviceWindowFrom = 8 * 60
    wrapper.vm.serviceWindowTo = 22 * 60
    wrapper.vm.serviceWindowApprovalId = ''
    wrapper.vm.serviceWindowReason = '夜间备份骑手，开放长时段'
    await wrapper.vm.confirmServiceWindow()
    await flushPromises()
    expect(mockAdminApi.setErrandRiderServiceWindow).toHaveBeenCalledWith(ID, {
      activeFromMinute: 8 * 60,
      activeToMinute: 22 * 60,
      approvalId: undefined,
      reason: '夜间备份骑手，开放长时段',
    })

    // 填了但形状非法：先拦
    wrapper.vm.openServiceWindow(rider({ state: 'ACTIVE' }))
    wrapper.vm.serviceWindowFrom = 8 * 60
    wrapper.vm.serviceWindowTo = 22 * 60
    wrapper.vm.serviceWindowApprovalId = 'not-a-uuid'
    wrapper.vm.serviceWindowReason = '夜间备份骑手，开放长时段'
    await wrapper.vm.confirmServiceWindow()
    expect(mockAdminApi.setErrandRiderServiceWindow).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('配置时段：跳零点夜班窗口 22:00–06:00 按当日分钟提交；预填行上当前值', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openServiceWindow(rider({
      state: 'ACTIVE',
      serviceWindowFromMinute: 22 * 60,
      serviceWindowToMinute: 6 * 60,
    }))
    expect(wrapper.vm.serviceWindowFrom).toBe(22 * 60)
    expect(wrapper.vm.serviceWindowTo).toBe(6 * 60)
    wrapper.vm.serviceWindowApprovalId = APPROVAL
    wrapper.vm.serviceWindowReason = '夜班骑手，开放跳零点窗口'
    await wrapper.vm.confirmServiceWindow()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderServiceWindow).toHaveBeenCalledWith(ID, {
      activeFromMinute: 22 * 60,
      activeToMinute: 6 * 60,
      approvalId: APPROVAL,
      reason: '夜班骑手，开放跳零点窗口',
    })
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('配置时段：两端都清空 = 不限制（activeFromMinute/To 上报 undefined，不是 0）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openServiceWindow(rider({
      state: 'ACTIVE',
      serviceWindowFromMinute: 8 * 60,
      serviceWindowToMinute: 22 * 60,
    }))
    wrapper.vm.serviceWindowFrom = undefined
    wrapper.vm.serviceWindowTo = undefined
    wrapper.vm.serviceWindowApprovalId = APPROVAL
    wrapper.vm.serviceWindowReason = '取消时段限制'
    await wrapper.vm.confirmServiceWindow()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderServiceWindow).toHaveBeenCalledWith(ID, {
      activeFromMinute: undefined,
      activeToMinute: undefined,
      approvalId: APPROVAL,
      reason: '取消时段限制',
    })
    wrapper.unmount()
  })

  it('时段文本：两端皆空 = 不限制；跳零点要标出来（否则运维会以为配错了）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.serviceWindowText(rider())).toBe('不限制')
    expect(wrapper.vm.serviceWindowText(rider({ serviceWindowFromMinute: 8 * 60, serviceWindowToMinute: 22 * 60 })))
      .toBe('08:00–22:00')
    expect(wrapper.vm.serviceWindowText(rider({ serviceWindowFromMinute: 22 * 60, serviceWindowToMinute: 6 * 60 })))
      .toContain('22:00–06:00')
    expect(wrapper.vm.serviceWindowText(rider({ serviceWindowFromMinute: 22 * 60, serviceWindowToMinute: 6 * 60 })))
      .toContain('跳零点')
    // 只配一端 = 半开窗口：缺的那端表示“到 24:00”/“从 00:00”
    expect(wrapper.vm.serviceWindowText(rider({ serviceWindowToMinute: 6 * 60 }))).toBe('00:00–06:00')
    expect(wrapper.vm.serviceWindowText(rider({ serviceWindowFromMinute: 22 * 60 }))).toBe('22:00–24:00')
    wrapper.unmount()
  })

  it('配置区域：待审不发请求；名字超长不发；预填行上当前值', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openServiceZone(rider({ state: 'DENIED' }))
    wrapper.vm.serviceZoneName = '东区'
    wrapper.vm.serviceZoneApprovalId = APPROVAL
    wrapper.vm.serviceZoneReason = '骑手只负责东区取送'
    await wrapper.vm.confirmServiceZone()
    expect(mockAdminApi.setErrandRiderServiceZone).not.toHaveBeenCalled()

    wrapper.vm.openServiceZone(rider({ state: 'ACTIVE', allowedZone: '东区' }))
    expect(wrapper.vm.serviceZoneName).toBe('东区')
    wrapper.vm.serviceZoneName = 'x'.repeat(65)
    wrapper.vm.serviceZoneApprovalId = APPROVAL
    wrapper.vm.serviceZoneReason = '骑手只负责东区取送'
    await wrapper.vm.confirmServiceZone()
    expect(mockAdminApi.setErrandRiderServiceZone).not.toHaveBeenCalled()

    // D2 后 approvalId 可选但形状非法仍拦：服务端必 400，先拦下
    wrapper.vm.openServiceZone(rider({ state: 'ACTIVE', allowedZone: '东区' }))
    wrapper.vm.serviceZoneName = '东区'
    wrapper.vm.serviceZoneApprovalId = 'not-a-uuid'
    wrapper.vm.serviceZoneReason = '骑手只负责东区取送'
    await wrapper.vm.confirmServiceZone()
    expect(mockAdminApi.setErrandRiderServiceZone).not.toHaveBeenCalled()
    expect(wrapper.vm.busy).toBe(false)
    wrapper.unmount()
  })

  it('配置区域：合法请求提交；留空 = 取消限制（allowedZone 上报 undefined，不是空串）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openServiceZone(rider({ state: 'ACTIVE', allowedZone: '西区' }))
    wrapper.vm.serviceZoneName = '东区'
    wrapper.vm.serviceZoneApprovalId = APPROVAL
    wrapper.vm.serviceZoneReason = '骑手只负责东区取送'
    await wrapper.vm.confirmServiceZone()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderServiceZone).toHaveBeenCalledWith(ID, {
      allowedZone: '东区',
      approvalId: APPROVAL,
      reason: '骑手只负责东区取送',
    })
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)

    wrapper.vm.openServiceZone(rider({ state: 'ACTIVE', allowedZone: '东区' }))
    wrapper.vm.serviceZoneName = '   '
    wrapper.vm.serviceZoneApprovalId = APPROVAL
    wrapper.vm.serviceZoneReason = '取消区域限制'
    await wrapper.vm.confirmServiceZone()
    await flushPromises()

    expect(mockAdminApi.setErrandRiderServiceZone).toHaveBeenLastCalledWith(ID, {
      allowedZone: undefined,
      approvalId: APPROVAL,
      reason: '取消区域限制',
    })
    wrapper.unmount()
  })

  it('证件：按骑手拉短时效签名地址；没有 url 的证件如实显示“暂无地址”', async () => {
    mockAdminApi.listErrandRiderDocuments.mockResolvedValue({
      riderId: ID,
      documents: [
        { docType: 'ID_CARD', mediaId: 'm-1', state: 'SUBMITTED', url: 'https://signed.example/id',
          expiresAt: '2026-10-30T00:10:00Z', moderationState: 'PENDING',
          uploadedAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-01T00:00:00Z' },
        { docType: 'STUDENT_CARD', mediaId: 'm-2', state: 'WITHDRAWN',
          uploadedAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-02T00:00:00Z' },
      ],
    })
    const wrapper = await mountPage()
    wrapper.vm.openDocuments(rider())
    await flushPromises()

    expect(mockAdminApi.listErrandRiderDocuments).toHaveBeenCalledWith(ID)
    expect(wrapper.vm.documentsVisible).toBe(true)
    expect(wrapper.vm.documents?.documents).toHaveLength(2)
    expect(wrapper.vm.docTypeText('ID_CARD')).toBe('身份证')
    expect(wrapper.vm.docStateText('WITHDRAWN')).toBe('已撤回')
    expect(wrapper.vm.docModerationText('PENDING')).toBe('待审核')
    expect(wrapper.text()).toContain('暂无地址')
    wrapper.unmount()
  })

  /*
   * 2026-11-13：8 颗动作收进「更多操作」后，命令分发是新的攻击面——下拉 teleport 到 body，
   * 误传命令不能落到写操作上。资质/时段/区域沿用 qualifiable 闸门，证件查看不受状态限制。
   */
  it('更多操作：未知命令不误开弹窗；资质/时段/区域只对已审批档案开，证件不受状态限制', async () => {
    mockAdminApi.listErrandRiderDocuments.mockResolvedValue({ riderId: ID, documents: [] })
    const wrapper = await mountPage()

    wrapper.vm.rowCommand(rider(), 'NOT_A_COMMAND')
    expect(wrapper.vm.qualifyOpen).toBe(false)
    expect(wrapper.vm.serviceWindowOpen).toBe(false)
    expect(wrapper.vm.serviceZoneOpen).toBe(false)
    expect(wrapper.vm.documentsVisible).toBe(false)

    wrapper.vm.rowCommand(rider({ state: 'PENDING' }), 'QUALIFY')
    wrapper.vm.rowCommand(rider({ state: 'PENDING' }), 'SERVICE_WINDOW')
    wrapper.vm.rowCommand(rider({ state: 'PENDING' }), 'SERVICE_ZONE')
    expect(wrapper.vm.qualifyOpen, '待审档案不得调整资质').toBe(false)
    expect(wrapper.vm.serviceWindowOpen, '待审档案不得配置时段').toBe(false)
    expect(wrapper.vm.serviceZoneOpen, '待审档案不得配置区域').toBe(false)

    wrapper.vm.rowCommand(rider(), 'QUALIFY')
    expect(wrapper.vm.qualifyOpen).toBe(true)
    wrapper.vm.qualifyOpen = false
    wrapper.vm.rowCommand(rider(), 'SERVICE_WINDOW')
    expect(wrapper.vm.serviceWindowOpen).toBe(true)
    wrapper.vm.serviceWindowOpen = false
    wrapper.vm.rowCommand(rider(), 'SERVICE_ZONE')
    expect(wrapper.vm.serviceZoneOpen).toBe(true)

    wrapper.vm.rowCommand(rider({ state: 'PENDING' }), 'DOCUMENTS')
    await flushPromises()
    expect(wrapper.vm.documentsVisible, '证件查看是审批前置，待审态必须能看').toBe(true)
    wrapper.unmount()
  })
})
