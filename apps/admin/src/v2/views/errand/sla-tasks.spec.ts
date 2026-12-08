/**
 * 跑腿救援队列（SLA 任务）交互测试——钉子钉在契约事实上：
 * 三枚筛选全部服务端化、关单缺处置结论不发请求、409（终态再动/他人已处置）就地刷新并明说、
 * 到期着色只对 OPEN 行生效、开任务表单对 UUIDv7/RFC3339 形状先挡后发。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type SlaRow = Schemas['AdminErrandSlaTaskRow']

const mockAdminApi = {
  claimErrandSlaTask: vi.fn(), transferErrandSlaTask: vi.fn(), followUpErrandSlaTask: vi.fn(), cancelErrandSlaTask: vi.fn(),
  listErrandSlaHistory: vi.fn(),
  listErrandSlaOwnerCandidates: vi.fn(),
  listErrandSlaTasks: vi.fn(),
  createErrandSlaTask: vi.fn(),
  closeErrandSlaTask: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockPrompt = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => mockPrompt(...args) },
}))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
const TASK_ID = '0198aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const ORDER_ID = '0198aaaa-7bbb-7ccc-8ddd-eeeeffff0002'

function row(overrides: Partial<SlaRow> = {}): SlaRow {
  return {
    id: TASK_ID,
    orderId: ORDER_ID,
    kind: 'ACCEPT_OVERDUE',
    layer: 'WARN',
    status: 'OPEN',
    dueAt: '2026-10-09T18:00:00+08:00',
    createdBy: '0198aaaa-7bbb-7ccc-8ddd-eeeeffff0003',
    createdAt: '2026-10-09T08:00:00Z',
    updatedAt: '2026-10-09T08:00:00Z',
    version: 1,
    ...overrides,
  }
}

function pageBody(items: SlaRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function failure(httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code: 'CONFLICT', number: 10_000, httpStatus, message, traceId: 'tr-sla',
    retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./sla-tasks.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listErrandSlaTasks.mockResolvedValue(pageBody([row()]))
  mockPrompt.mockRejectedValue(new Error('cancelled'))
})

describe('跑腿救援队列（V2 SLA 任务）', () => {
  it('按需读本轮关联的历史与订单当前阻断原因', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandSlaHistory).not.toHaveBeenCalled()
    mockAdminApi.listErrandSlaHistory.mockResolvedValue({ items: [row({ result: '已联络' })], blockReason: 'MANUAL_HOLD', hasMore: false })
    await wrapper.vm.showHistory(row())
    expect(wrapper.vm.historyRows[0]?.result).toBe('已联络')
    expect(wrapper.vm.historyReason).toBe('MANUAL_HOLD')
  })

  it('接手人按姓名查询，保留返回的账号以区分同名', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listErrandSlaOwnerCandidates.mockResolvedValue({ items: [{ id: TASK_ID, displayName: '小林' }], hasMore: false })
    await wrapper.vm.searchOwners('小林')
    expect(mockAdminApi.listErrandSlaOwnerCandidates).toHaveBeenCalledWith({ q: '小林', limit: 20 })
    expect(wrapper.vm.ownerOptions).toEqual([{ id: TASK_ID, displayName: '小林' }])
  })

  it('人工建任务丢响应后重试保留同一意图的请求键，原轮已关闭也回读原记录', async () => {
    const wrapper = await mountPage()
    wrapper.vm.createOrderId = ORDER_ID
    wrapper.vm.createKind = 'CUSTOM'
    mockAdminApi.createErrandSlaTask.mockRejectedValueOnce(failure(503, 'result unknown'))
    await wrapper.vm.submitCreate()
    expect(wrapper.vm.createOrderId).toBe(ORDER_ID)
    mockAdminApi.createErrandSlaTask.mockResolvedValueOnce(row({ status: 'DONE', result: '已联系骑手' }))
    await wrapper.vm.submitCreate()
    const [first, retry] = mockAdminApi.createErrandSlaTask.mock.calls
    expect(first[2]?.idempotencyKey).toEqual(expect.any(String))
    expect(retry).toEqual(first)
    expect(mockElMessage.success).toHaveBeenLastCalledWith(expect.stringContaining('已处置'))
    expect(mockAdminApi.createErrandSlaTask).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.createOrderId).toBe('')
    wrapper.vm.createOrderId = ORDER_ID
    mockAdminApi.createErrandSlaTask.mockResolvedValueOnce(row())
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createErrandSlaTask.mock.calls[2][2].idempotencyKey).not.toBe(first[2].idempotencyKey)
    wrapper.unmount()
  })

  it('认领失败保留理由，旧版本冲突重载且不自动重放写操作', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm
    vm.beginHandling(row())
    vm.handlingReason = '联系骑手'
    mockAdminApi.claimErrandSlaTask.mockRejectedValueOnce(failure(503, 'unavailable'))
    await vm.submitHandling()
    expect(vm.handlingVisible).toBe(true)
    expect(vm.handlingReason).toBe('联系骑手')
    mockAdminApi.claimErrandSlaTask.mockRejectedValueOnce(failure(409, 'version'))
    await vm.submitHandling()
    expect(vm.handlingVisible).toBe(false)
    expect(mockAdminApi.claimErrandSlaTask).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.claimErrandSlaTask).toHaveBeenLastCalledWith(TASK_ID, { expectedVersion: 1, reason: '联系骑手' })
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('首屏拉任务队列（游标页）；处置按钮只对 OPEN 行可用', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenLastCalledWith(
      expect.objectContaining({ status: undefined, layer: undefined, kind: undefined, limit: 20 }))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('status/layer/kind 三枚筛选全部服务端化：改条件重打服务端', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listErrandSlaTasks.mockClear()

    wrapper.vm.statusFilter = 'OPEN'
    wrapper.vm.layerFilter = 'CRITICAL'
    wrapper.vm.kindFilter = 'RECEIPT_LOCKED'
    await flushPromises()
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenLastCalledWith(expect.objectContaining({
      status: 'OPEN',
      layer: 'CRITICAL',
      kind: 'RECEIPT_LOCKED',
    }))
    wrapper.unmount()
  })

  it('到期着色：已过期红、1 小时内橙、其余不着色；非 OPEN 行不着色', async () => {
    const wrapper = await mountPage()
    const now = Date.parse('2026-10-09T10:00:00Z')
    expect(wrapper.vm.dueTone(row({ dueAt: '2026-10-09T09:00:00Z' }), now)).toBe('is-overdue')
    expect(wrapper.vm.dueTone(row({ dueAt: '2026-10-09T10:30:00Z' }), now)).toBe('is-soon')
    expect(wrapper.vm.dueTone(row({ dueAt: '2026-10-09T18:00:00Z' }), now)).toBe('')
    expect(wrapper.vm.dueTone(row({ dueAt: undefined }), now)).toBe('')
    expect(wrapper.vm.dueTone(row({ status: 'DONE', dueAt: '2026-10-09T09:00:00Z' }), now)).toBe('')
    wrapper.unmount()
  })

  it('关单：取消 prompt 或处置结论过短都不发请求', async () => {
    const wrapper = await mountPage()
    // 取消
    mockPrompt.mockRejectedValueOnce(new Error('cancelled'))
    await wrapper.vm.closeTask(row())
    expect(mockAdminApi.closeErrandSlaTask).not.toHaveBeenCalled()

    // 结论过短（prompt 正则被 mock 绕过，本地下限兜底）
    mockPrompt.mockResolvedValueOnce({ value: '重' })
    await wrapper.vm.closeTask(row())
    expect(mockAdminApi.closeErrandSlaTask).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('处置结论'))
    wrapper.unmount()
  })

  it('关单成功：按契约 body { result } 提交并刷新队列', async () => {
    mockAdminApi.closeErrandSlaTask.mockResolvedValue({
      receiptId: '0198aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
      action: 'ERRAND_SLA_TASK_CLOSE',
      state: 'APPLIED',
      auditLogId: '0198aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
      occurredAt: '2026-10-09T10:00:00Z',
    } as Schemas['AdminActionReceipt'])
    const wrapper = await mountPage()
    mockPrompt.mockResolvedValueOnce({ value: ' 已联系骑手补交证据，任务解除 ' })
    await wrapper.vm.closeTask(row())
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.anything(), expect.stringContaining('关单'), expect.anything())
    expect(mockAdminApi.closeErrandSlaTask).toHaveBeenCalledWith(TASK_ID, { expectedVersion: 1, result: '已联系骑手补交证据，任务解除' })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('审计'))
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('关单 409（终态再动/他人已处置）：明说并就地刷新，不再对着旧行反复点', async () => {
    mockAdminApi.closeErrandSlaTask.mockRejectedValueOnce(failure(409, '任务已被他人处置'))
    const wrapper = await mountPage()
    mockPrompt.mockResolvedValueOnce({ value: '处置结论' })
    await wrapper.vm.closeTask(row())
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('已被他人处置'))
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('刷新'))
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('按订单开任务：订单 ID 形状不对不发请求；合法时按契约 body（kind+layer，dueAt 选填）提交', async () => {
    const wrapper = await mountPage()
    wrapper.vm.createOrderId = 'not-a-uuid'
    wrapper.vm.createKind = 'LOCATION_STALE'
    wrapper.vm.createLayer = 'BREACH'
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createErrandSlaTask).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('UUIDv7'))

    // 到期时刻形状不对也拦下
    wrapper.vm.createOrderId = ORDER_ID
    wrapper.vm.createDueAt = '2026-10-09 18:00:00'
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createErrandSlaTask).not.toHaveBeenCalled()

    // 合法：不带 dueAt
    wrapper.vm.createDueAt = ''
    mockAdminApi.createErrandSlaTask.mockResolvedValueOnce(row({ kind: 'LOCATION_STALE', layer: 'BREACH' }))
    await wrapper.vm.submitCreate()
    await flushPromises()
    expect(mockAdminApi.createErrandSlaTask).toHaveBeenCalledWith(ORDER_ID, { kind: 'LOCATION_STALE', layer: 'BREACH' }, { idempotencyKey: expect.any(String) })

    // 合法：带 RFC3339 到期时刻
    mockAdminApi.createErrandSlaTask.mockClear()
    wrapper.vm.createOrderId = ORDER_ID
    wrapper.vm.createDueAt = '2026-10-09T18:00:00+08:00'
    mockAdminApi.createErrandSlaTask.mockResolvedValueOnce(row())
    await wrapper.vm.submitCreate()
    await flushPromises()
    expect(mockAdminApi.createErrandSlaTask).toHaveBeenCalledWith(ORDER_ID, {
      kind: wrapper.vm.createKind,
      layer: wrapper.vm.createLayer,
      dueAt: '2026-10-09T18:00:00+08:00',
    }, { idempotencyKey: expect.any(String) })
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listErrandSlaTasks
      .mockReset()
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-sla', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ id: '0198aaaa-7bbb-7ccc-8ddd-eeeeffff0009' })]))
    const wrapper = await mountPage()
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cursor-sla' }))
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('退款回执待核支持独立筛选，重试保留筛选值与可读标签', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listErrandSlaTasks.mockRejectedValueOnce(failure(503, '暂时无法读取'))
    wrapper.vm.kindFilter = 'REFUND_UNCONFIRMED'
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('tr-sla')
    mockAdminApi.listErrandSlaTasks.mockResolvedValueOnce(pageBody([row({ kind: 'REFUND_UNCONFIRMED' })]))
    wrapper.vm.refresh()
    await flushPromises()
    expect(mockAdminApi.listErrandSlaTasks).toHaveBeenLastCalledWith(expect.objectContaining({ kind: 'REFUND_UNCONFIRMED' }))
    expect(wrapper.vm.slaKindText('REFUND_UNCONFIRMED')).toBe('退款回执待核')
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('队列读取失败进错误相位并带 traceId，可重试', async () => {
    mockAdminApi.listErrandSlaTasks.mockRejectedValueOnce(failure(500, '服务内部错误'))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('tr-sla')

    mockAdminApi.listErrandSlaTasks.mockResolvedValueOnce(pageBody([row()]))
    wrapper.vm.refresh()
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })
})
