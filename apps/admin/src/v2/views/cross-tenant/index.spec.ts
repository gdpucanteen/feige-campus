/**
 * 跨校报表页测试——钉子钉在"空表不是业务为 0"这条缺陷上：
 * 1. 挂载即拉指标字典 + 校区列表（allSettled 各自独立，字典失败也要能解释为什么没得选）；
 * 2. 未选学校/指标不发请求（服务端空白名单 400，前端不制造这种请求）；
 * 3. 空行时上屏"还没重算"的提示，而不是把 0 当结论；
 * 4. 「重算派生」先二次确认（回显学校与窗口），确认后按同一窗口重读；
 * 5. 403 按平台管理员专属上屏，不伪装成暂无数据。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'

const api = {
  crossTenantMetrics: vi.fn(),
  crossTenantStats: vi.fn(),
  refreshCrossTenantStats: vi.fn(),
  listCampuses: vi.fn(),
}
vi.mock('../../api/admin', () => api)

const messageBox = { confirm: vi.fn() }
const message = { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
vi.mock('element-plus', () => ({ ElMessageBox: messageBox, ElMessage: message }))

async function mountPage() {
  const mod = (await import('./index.vue')).default
  // createGlobalConfig() 直接返回 MountingOptions（不是 {global: ...} 包一层）
  return mount(mod, createGlobalConfig())
}

/** 页面内部状态直接驱动，避免依赖 el-select 的交互细节（那些由 Element Plus 自己保证）。 */
type PageVm = {
  schools: number[]
  metric: string
  range: [string, string]
  query: () => Promise<void>
  confirmRefresh: () => Promise<void>
  phase: string
  errorText: string
  stats: { items: unknown[] } | null
  metrics: string[]
  campuses: Array<{ tenantId: string; name: string; code: string }>
  rows: Array<{ metricDate: string; tenantId: string; metric: string; value: number }>
  totalValue: number
}

describe('跨校报表页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.crossTenantMetrics.mockResolvedValue([
      'content_created', 'comment_created', 'errand_order_created', 'secondhand_order_created',
    ])
    api.listCampuses.mockResolvedValue({
      items: [
        { tenantId: '999901', code: 'S999901', name: '中山校区', status: 'ACTIVE' },
        { tenantId: '999902', code: 'S999902', name: '珠海校区', status: 'ACTIVE' },
      ],
    })
    api.crossTenantStats.mockResolvedValue({
      scopeTenantId: '0',
      metric: 'content_created',
      from: '2026-11-01T00:00:00Z',
      to: '2026-11-07T23:59:59Z',
      items: [
        { metricDate: '2026-11-01', tenantId: '999901', metric: 'content_created', value: 3 },
        { metricDate: '2026-11-02', tenantId: '999902', metric: 'content_created', value: 5 },
      ],
      rowCount: 2,
    })
    api.refreshCrossTenantStats.mockResolvedValue({
      from: '2026-11-01', to: '2026-11-07', schoolCount: 2, rowsWritten: 2,
    })
    messageBox.confirm.mockResolvedValue('confirm')
  })

  it('挂载拉字典与校区：默认选中第一枚指标，未选学校前不发查询', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.crossTenantMetrics).toHaveBeenCalledTimes(1)
    expect(api.listCampuses).toHaveBeenCalledTimes(1)
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.metric).toBe('content_created')
    expect(vm.campuses).toHaveLength(2)
    // 页面挂载不自动查询：跨校读取会落审计，不能因为"进页面"就产生一条
    expect(api.crossTenantStats).not.toHaveBeenCalled()
  })

  it('未选学校时点击查询只提示，不发请求（服务端空白名单必 400）', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    await vm.query()
    expect(message.warning).toHaveBeenCalled()
    expect(api.crossTenantStats).not.toHaveBeenCalled()
  })

  it('选学校后查询：按窗口把 schools/指标/UTC 边界传给服务端，表格按行渲染且合计正确', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    vm.schools = [999901, 999902]
    vm.range = ['2026-11-01', '2026-11-07']
    await vm.query()

    expect(api.crossTenantStats).toHaveBeenCalledWith(
      [999901, 999902], 'content_created', '2026-11-01T00:00:00Z', '2026-11-07T23:59:59Z',
    )
    expect(vm.stats?.items).toHaveLength(2)
    expect(vm.totalValue).toBe(8)
  })

  it('空表上屏「还没重算」提示，而不是把 0 当业务结论', async () => {
    api.crossTenantStats.mockResolvedValue({
      scopeTenantId: '0', metric: 'content_created',
      from: '2026-11-01T00:00:00Z', to: '2026-11-07T23:59:59Z',
      items: [], rowCount: 0,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    vm.schools = [999901]
    await vm.query()
    expect(vm.stats?.items).toHaveLength(0)
    // 文案是这条缺陷的修复本体：空态必须说"还没重算"，而不是把 0 当结论
    expect(wrapper.text()).toContain('还没重算')
  })

  it('重算派生：二次确认回显学校与窗口，确认后先写再按同窗重读', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    vm.schools = [999901, 999902]
    vm.range = ['2026-11-01', '2026-11-07']
    await vm.confirmRefresh()

    expect(messageBox.confirm).toHaveBeenCalledTimes(1)
    const body = api.refreshCrossTenantStats.mock.calls[0][0]
    expect(body).toEqual({ schools: [999901, 999902], from: '2026-11-01', to: '2026-11-07' })
    expect(message.success).toHaveBeenCalled()
    expect(api.crossTenantStats).toHaveBeenCalledTimes(1)
    expect(api.crossTenantStats.mock.calls[0][2]).toBe('2026-11-01T00:00:00Z')
  })

  it('取消确认则不写库、不重读', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    vm.schools = [999901]
    vm.range = ['2026-11-01', '2026-11-07']
    messageBox.confirm.mockRejectedValueOnce('cancel')
    await vm.confirmRefresh()
    expect(api.refreshCrossTenantStats).not.toHaveBeenCalled()
    expect(api.crossTenantStats).not.toHaveBeenCalled()
  })

  it('403 按平台管理员专属上屏，不伪装成暂无数据', async () => {
    api.crossTenantStats.mockRejectedValue(
      new V2ApiError({
        code: 'FORBIDDEN', number: 403, httpStatus: 403, message: 'forbidden',
        traceId: 't-1', retryable: false, details: {}, envelope: true,
      }),
    )
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    vm.schools = [999901]
    await vm.query()
    expect(vm.phase).toBe('error')
    // vitest 装的是真 zh-CN 文案（不 mock i18n），断言落到用户实际看到的话
    expect(vm.errorText).toContain('平台管理员')
  })
})
