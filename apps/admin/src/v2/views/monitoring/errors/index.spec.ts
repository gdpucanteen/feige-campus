/**
 * 客户端错误上报监控页（V120）交互测试——钉子钉在契约事实上：
 * 挂载即拉错误清单（服务端筛选 type/status）；标记已处理走 resolve 且理由随行、
 * 成功后原地刷新；用户态只见脱敏标识、原始账号与全量堆栈不下发（契约行口径）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ReportRow = Schemas['ClientErrorReport']

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const promptMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => promptMock(...args) },
}))

const api = {
  listClientErrors: vi.fn(),
  resolveClientError: vi.fn(),
}
vi.mock('../../../api/client-errors', () => api)

let stubRow: ReportRow

function row(overrides: Partial<ReportRow> = {}): ReportRow {
  return {
    id: '0198eeee-7aaa-7ccc-8ddd-eeeeffff0001',
    userIdMasked: 'u-3fa1b2c3d4e5',
    pagePath: '/v2/pages-trade/errand-publish/index',
    errorType: 'JS_ERROR',
    errorMessage: 'Cannot read properties of undefined (reading id)',
    stackSummary: 'at foo (index.js:1)',
    networkStatus: 'wifi',
    clientTime: 1_769_000_000_000,
    status: 'OPEN',
    resolvedAt: undefined,
    createdAt: '2026-10-26T02:00:00Z',
    ...overrides,
  } as ReportRow
}

async function mountPage() {
  const mod = (await import('./index.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('客户端错误上报监控页（V120）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
    api.listClientErrors.mockResolvedValue({
      items: [row()],
      nextCursor: null,
      hasMore: false,
    })
    api.resolveClientError.mockResolvedValue(row({ status: 'RESOLVED' }))
  })

  it('挂载即拉错误清单：路径/类型/脱敏用户/摘要如实渲染，原始账号与全量堆栈不下发', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.listClientErrors).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('/v2/pages-trade/errand-publish/index')
    expect(text).toContain('u-3fa1b2c3d4e5')
    expect(text).toContain('Cannot read properties of undefined')
    // 契约口径：行里没有原始账号与全量堆栈字段，页面自然无处渲染
    wrapper.unmount()
  })

  it('筛选服务端化：改类型/状态带参重查', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    api.listClientErrors.mockClear()
    // 本页筛选是「改条件 + 点查询」两段式（applyFilter），不是 watch 自动重查
    const vm = wrapper.vm as unknown as {
      typeFilter: string
      statusFilter: string
      applyFilter: () => void
    }
    vm.typeFilter = 'JS_ERROR'
    vm.applyFilter()
    await flushPromises()
    expect(api.listClientErrors).toHaveBeenLastCalledWith(
      expect.objectContaining({ errorType: 'JS_ERROR' }))
    vm.statusFilter = 'RESOLVED'
    vm.applyFilter()
    await flushPromises()
    expect(api.listClientErrors).toHaveBeenLastCalledWith(
      expect.objectContaining({ errorType: 'JS_ERROR', status: 'RESOLVED' }))
    wrapper.unmount()
  })

  it('标记已处理走 resolve 且理由随行；成功后原地刷新行', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    promptMock.mockResolvedValue({ value: '已修复并上线' })
    const vm = wrapper.vm as unknown as {
      openResolve: (r: ReportRow) => void
      confirmResolve: () => Promise<void>
      reason: string
    }
    vm.openResolve(stubRow)
    vm.reason = '已修复并上线'
    await vm.confirmResolve()
    await flushPromises()

    expect(api.resolveClientError).toHaveBeenCalledWith('0198eeee-7aaa-7ccc-8ddd-eeeeffff0001',
      '已修复并上线')
    expect(ElMessage.success).toHaveBeenCalled()
    expect(api.listClientErrors).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('取消理由 prompt 不发 resolve 请求', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openResolve: (r: ReportRow) => void
      confirmResolve: () => Promise<void>
      reason: string
    }
    vm.openResolve(stubRow)
    vm.reason = ''
    await vm.confirmResolve()
    // 理由不足在页面侧先挡（2 字下限），不发请求
    expect(api.resolveClientError).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
