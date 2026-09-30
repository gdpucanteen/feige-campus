/**
 * 举报裁决工作台用例（论坛 P1-7 治理闭环的管理端入口）。
 *
 * 钉子：
 *  - 队列渲染四要素（目标/举报人/理由/状态）与状态标签；
 *  - 驳回弹窗警示"将解封被折叠评论"（唯一解封通道必须让管理员知道后果）；
 *  - 理由 <2 字符不发请求（进审计的下限在页面先把住）；确认后发 DECIDE 请求并刷新；
 *  - 失败走 describeActionFailure 展示服务端文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type ReportRow = Schemas['AdminReport']

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const TARGET = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'

const mockAdminApi = {
  listAdminReports: vi.fn(),
  decideReport: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

function report(overrides: Partial<ReportRow> = {}): ReportRow {
  return {
    id: ID,
    targetType: 'COMMENT',
    targetId: TARGET,
    reporterId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003',
    reason: 'SPAM',
    detail: '刷屏广告',
    status: 'FOLDED',
    createdAt: '2026-09-30T02:00:00Z',
    ...overrides,
  } as ReportRow
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PageVm = {
  list: { rows: { value: ReportRow[] }; phase: { value: string }; busy: { value: boolean }; reload: () => Promise<void>; runAction: <T>(action: () => Promise<T>) => Promise<{ ok: boolean; value?: T; cause?: unknown }> }
  dialogVisible: boolean
  activeRow: ReportRow | null
  activeOutcome: string | null
  reason: string
  openDecision: (row: ReportRow, outcome: string) => void
  confirm: () => Promise<void>
  statusTag: (status: string) => string
  targetText: (row: ReportRow | null) => string
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listAdminReports.mockResolvedValue({
    items: [report()],
    nextCursor: null,
    hasMore: false,
  })
})

describe('v2 举报裁决工作台', () => {
  it('队列渲染：行数据进列表（stub 表格不透传行，按 vm 数据断言）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.list.phase.value).toBe('success')
    expect(vm.list.rows.value).toHaveLength(1)
    expect(vm.list.rows.value[0].targetType).toBe('COMMENT')
    expect(vm.list.rows.value[0].reason).toBe('SPAM')
    expect(vm.statusTag('FOLDED')).toBe('danger')
    expect(vm.statusTag('PENDING')).toBe('warning')
    expect(vm.targetText(vm.list.rows.value[0])).toContain('评论 0197aaaa…')
    // 页头与状态域渲染（stub 表格区之外的真实模板）
    expect(wrapper.text()).toContain('admin.v2.reportReview.title')
    wrapper.unmount()
  })

  it('驳回弹窗：警示"将解封被折叠评论"（唯一解封通道的后果必须可见）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    expect(vm.activeOutcome).toBe('REJECTED')
    expect(vm.dialogVisible).toBe(true)
    await wrapper.vm.$nextTick()
    // 恒等 t() 下中文文案不可见；断言警示键在场（zh-CN 词条在 i18n 包单测/文案评审把关）
    // 且弹窗事实行绑定到当前举报行（不是上一行的残留）
    expect(wrapper.text()).toContain('admin.v2.reportReview.rejectWarn')
    expect(wrapper.text()).toContain(ID)
    wrapper.unmount()
  })

  it('理由不足 2 字符：不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    vm.reason = '  '
    await vm.confirm()
    expect(mockAdminApi.decideReport).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('确认裁决：decideReport 收到 outcome+reason，成功后提示审计 ID 并刷新', async () => {
    mockAdminApi.decideReport.mockResolvedValue({
      receiptId: ID, action: 'REPORT_REJECTED', state: 'APPLIED',
      auditLogId: 'audit-1', tenantId: '101', message: null, occurredAt: '2026-09-30T03:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    vm.reason = '复核不构成违规'
    await vm.confirm()
    await flushPromises()
    expect(mockAdminApi.decideReport).toHaveBeenCalledWith(ID, { outcome: 'REJECTED', reason: '复核不构成违规' })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('audit-1'))
    expect(vm.dialogVisible).toBe(false)
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('裁决失败：ElMessage.error 展示服务端文案', async () => {
    mockAdminApi.decideReport.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 10_005, httpStatus: 409,
      message: '并发方已先行裁决', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'UPHELD')
    vm.reason = '确认违规内容'
    await vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('并发方已先行裁决'))
    wrapper.unmount()
  })
})
