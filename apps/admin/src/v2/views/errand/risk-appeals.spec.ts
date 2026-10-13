/**
 * 风险误判申诉交互测试——钉子钉在契约事实上：
 * 列表是有界非游标读取（status 服务端筛选）、裁决 body 是 { uphold, resolution }（UPHELD=true），
 * 结论 2~500 同源校验、非 PENDING 不发裁决、409 并发单胜就地刷新并明说。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AppealRow = Schemas['AdminErrandRiskAppealRow']

const mockAdminApi = {
  listErrandRiskAppeals: vi.fn(),
  resolveErrandRiskAppeal: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { confirm: vi.fn(), prompt: vi.fn() } }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const APPEAL_ID = '0198bbbb-7bbb-7ccc-8ddd-eeeeffff0001'
const ORDER_ID = '0198bbbb-7bbb-7ccc-8ddd-eeeeffff0002'

function row(overrides: Partial<AppealRow> = {}): AppealRow {
  return {
    id: APPEAL_ID,
    orderId: ORDER_ID,
    appealedBy: '0198bbbb-7bbb-7ccc-8ddd-eeeeffff0003',
    reason: '订单是正常交易，风险标注有误',
    status: 'PENDING',
    createdAt: '2026-10-09T08:00:00Z',
    updatedAt: '2026-10-09T08:00:00Z',
    version: 1,
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./risk-appeals.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listErrandRiskAppeals.mockResolvedValue({ items: [row()] })
})

describe('风险误判申诉（V2）', () => {
  it('首屏拉申诉清单（有界非游标，一次读取）；状态文案按契约枚举呈现', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenLastCalledWith({ status: undefined })
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.appealStatusText('PENDING')).toBe('待裁决')
    expect(wrapper.vm.appealStatusText('UPHELD')).toBe('维持原判')
    expect(wrapper.vm.appealStatusText('OVERTURNED')).toBe('误判翻案')
    wrapper.unmount()
  })

  it('状态筛选服务端化：改条件重打服务端', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listErrandRiskAppeals.mockClear()

    wrapper.vm.statusFilter = 'PENDING'
    await flushPromises()
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenLastCalledWith({ status: 'PENDING' })
    wrapper.unmount()
  })

  it('裁决：非 PENDING 行不发请求；结论过短不发请求', async () => {
    const wrapper = await mountPage()
    // 已裁决行
    wrapper.vm.openResolve(row({ status: 'UPHELD' }))
    expect(mockAdminApi.resolveErrandRiskAppeal).not.toHaveBeenCalled()
    expect(wrapper.vm.resolveVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('待裁决'))

    // PENDING 行但结论过短
    wrapper.vm.openResolve(row())
    expect(wrapper.vm.resolveVisible).toBe(true)
    wrapper.vm.resolveVerdict = 'OVERTURNED'
    wrapper.vm.resolveConclusion = '翻'
    await wrapper.vm.confirmResolve()
    expect(mockAdminApi.resolveErrandRiskAppeal).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('裁决结论'))
    wrapper.unmount()
  })

  it('裁决成功：OVERTURNED → uphold=false、UPHELD → uphold=true，结论去空格，成功后刷新', async () => {
    mockAdminApi.resolveErrandRiskAppeal.mockResolvedValue({
      receiptId: '0198bbbb-7bbb-7ccc-8ddd-eeeeffff00aa',
      action: 'ERRAND_RISK_APPEAL_RESOLVE',
      state: 'APPLIED',
      auditLogId: '0198bbbb-7bbb-7ccc-8ddd-eeeeffff00au',
      occurredAt: '2026-10-09T10:00:00Z',
    } as Schemas['AdminActionReceipt'])
    const wrapper = await mountPage()

    wrapper.vm.openResolve(row())
    wrapper.vm.resolveVerdict = 'OVERTURNED'
    wrapper.vm.resolveConclusion = ' 复核订单轨迹与证据，属于误判 '
    await wrapper.vm.confirmResolve()
    await flushPromises()

    expect(mockAdminApi.resolveErrandRiskAppeal).toHaveBeenCalledWith(APPEAL_ID, {
      uphold: false,
      resolution: '复核订单轨迹与证据，属于误判',
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('翻案'))
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.resolveVisible).toBe(false)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()

    // UPHELD → uphold=true
    const wrapper2 = await mountPage()
    wrapper2.vm.openResolve(row())
    wrapper2.vm.resolveVerdict = 'UPHELD'
    wrapper2.vm.resolveConclusion = '证据充分，维持风险标注'
    mockAdminApi.resolveErrandRiskAppeal.mockClear()
    await wrapper2.vm.confirmResolve()
    await flushPromises()
    expect(mockAdminApi.resolveErrandRiskAppeal).toHaveBeenCalledWith(APPEAL_ID, {
      uphold: true,
      resolution: '证据充分，维持风险标注',
    })
    wrapper2.unmount()
  })

  it('裁决 409（并发单胜）：明说已被他人裁决并就地刷新', async () => {
    mockAdminApi.resolveErrandRiskAppeal.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_000, httpStatus: 409, message: '申诉已被他人裁决',
      traceId: 'tr-ap', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openResolve(row())
    wrapper.vm.resolveConclusion = '复核后维持风险标注'
    await wrapper.vm.confirmResolve()
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('已被他人裁决'))
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('刷新'))
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('筛选连改两次：后到的旧条件响应整批丢弃，表格只认最新条件（代次守卫）', async () => {
    // 首屏请求（status: undefined）挂在途中；改筛选触发第二次并立即返回新条件结果；
    // 旧条件的响应最后才到——没有代次守卫时它会覆盖新结果（筛选框是新值、表格是旧值）。
    let releaseFirst: (value: { items: AppealRow[] }) => void = () => undefined
    mockAdminApi.listErrandRiskAppeals
      .mockImplementationOnce(() => new Promise((resolve) => { releaseFirst = resolve }))
      .mockResolvedValueOnce({ items: [row({ status: 'UPHELD' })] })
    const wrapper = await mountPage()

    wrapper.vm.statusFilter = 'UPHELD'
    await flushPromises()
    expect(mockAdminApi.listErrandRiskAppeals).toHaveBeenLastCalledWith({ status: 'UPHELD' })

    // 旧条件的响应此刻才到：必须被丢弃
    releaseFirst({ items: [row({ status: 'PENDING' })] })
    await flushPromises()

    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.rows[0].status).toBe('UPHELD')
    // 旧代次的 finally 不许把新一代的加载态提前按掉
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('清单读取失败：错误原话透出，不伪装成空列表成功', async () => {
    mockAdminApi.listErrandRiskAppeals.mockRejectedValueOnce(new V2ApiError({
      code: 'RATE_LIMITED', number: 10_000, httpStatus: 429, message: '请求过快',
      traceId: 'tr-ap2', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('请求过快'))
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('tr-ap2'))
    wrapper.unmount()
  })
})
