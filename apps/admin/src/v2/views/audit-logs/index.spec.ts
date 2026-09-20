/**
 * 审计日志页（V2）交互测试。
 *
 * 两条安全相关的口径必须被钉住：
 *  1) actorId 留空 ≠ 查全平台，服务端会解释成"当前管理员本人"，页面必须把这句话显示出来；
 *  2) 导出任务必须带列清单（PII 门禁的静态校验前提），空列清单不发请求。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type Row = Schemas['AuditLog']

const mockAdminApi = {
  listAuditLogs: vi.fn(),
  createExport: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function row(overrides: Partial<Row> = {}): Row {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
    actorRole: 'SCHOOL_ADMIN',
    tenantId: '101',
    action: 'BAN_ACCOUNT',
    state: 'APPLIED',
    occurredAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: Row[]): Schemas['AuditLogListResponse'] {
  return { items, nextCursor: null, hasMore: false }
}

function job(overrides: Partial<Schemas['ExportJob']> = {}): Schemas['ExportJob'] {
  return {
    jobId: '0197bbbb-7bbb-7ccc-8ddd-eeeeffff00b2',
    resource: 'AUDIT_LOGS',
    state: 'QUEUED',
    ...overrides,
  } as Schemas['ExportJob']
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAuditLogs.mockResolvedValue(pageBody([row()]))
  mockAdminApi.createExport.mockResolvedValue(job())
})

describe('审计日志页（V2）', () => {
  it('缺省不带 actorId，并把"只查本人"的口径显示出来', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({ actorId: undefined, limit: 20 })
    expect(wrapper.text()).toContain('当前登录管理员本人')
    wrapper.unmount()
  })

  it('填了 actorId 才把它作为服务端唯一参与的过滤维度发出去', async () => {
    const wrapper = await mountPage()
    wrapper.vm.actorId = '  0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1  '
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.list.reload()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', limit: 20,
    })
    wrapper.unmount()
  })

  it('action 本地筛选只作用于已加载行，且大小写不敏感', async () => {
    mockAdminApi.listAuditLogs.mockResolvedValue(pageBody([
      row(),
      row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', action: 'UNBAN_ACCOUNT' }),
    ]))
    const wrapper = await mountPage()
    wrapper.vm.actionFilter = 'unban'
    await flushPromises()
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    expect(wrapper.vm.list.localNote.value).toContain('本地筛选')
    wrapper.unmount()
  })

  it('时间窗本地筛选：按 RFC3339 时刻比较，不猜时区', async () => {
    mockAdminApi.listAuditLogs.mockResolvedValue(pageBody([
      row({ occurredAt: '2026-09-01T00:00:00Z' }),
      row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', occurredAt: '2026-09-18T00:00:00Z' }),
    ]))
    const wrapper = await mountPage()
    wrapper.vm.timeFrom = '2026-09-10T00:00:00Z'
    await flushPromises()
    expect(wrapper.vm.list.rows.value.map((item: Row) => item.occurredAt)).toEqual(['2026-09-18T00:00:00Z'])
    wrapper.unmount()
  })

  it('导出：列清单拆成数组并带上资源/格式/PII 口径', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.columns = 'occurredAt, action ,,reason'
    wrapper.vm.exportForm.resource = 'USERS'
    await wrapper.vm.submitExport()
    await flushPromises()
    expect(mockAdminApi.createExport).toHaveBeenCalledWith({
      resource: 'USERS',
      format: 'CSV',
      piiMode: 'MASKED',
      columns: ['occurredAt', 'action', 'reason'],
    })
    expect(wrapper.vm.jobVisible).toBe(true)
    expect(wrapper.vm.exportState).toBe('排队中')
    wrapper.unmount()
  })

  it('导出：空列清单不发请求（服务端 400 之前先把住）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.columns = '  ,  , '
    await wrapper.vm.submitExport()
    expect(mockAdminApi.createExport).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('列清单'))
    wrapper.unmount()
  })

  it('导出：非法时间窗不发请求，合法时进入请求体', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.from = '2026-09-01'
    await wrapper.vm.submitExport()
    expect(mockAdminApi.createExport).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('RFC3339'))

    wrapper.vm.exportForm.from = '2026-09-01T00:00:00Z'
    wrapper.vm.exportForm.to = '2026-09-30T00:00:00Z'
    await wrapper.vm.submitExport()
    await flushPromises()
    expect(mockAdminApi.createExport).toHaveBeenLastCalledWith(expect.objectContaining({
      from: '2026-09-01T00:00:00Z', to: '2026-09-30T00:00:00Z',
    }))
    wrapper.unmount()
  })

  it('受理响应不含 downloadUrl 时如实说明，而不是显示空白', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    await wrapper.vm.submitExport()
    await flushPromises()
    expect(wrapper.text()).toContain('受理时不下发')
    wrapper.unmount()
  })

  it('VALIDATION_FAILED 的错误按码呈现并带回可重试判定', async () => {
    mockAdminApi.createExport.mockRejectedValueOnce(new V2ApiError({
      code: 'VALIDATION_FAILED', number: 40_000, httpStatus: 400, message: '列清单含未登记列',
      traceId: 'tr-2', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    await wrapper.vm.submitExport()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('列清单含未登记列'))
    expect(wrapper.vm.exportBusy).toBe(false)
    wrapper.unmount()
  })

  it('读审计失败进 error 态：安全排查不能把"查不到"读成"没发生"', async () => {
    mockAdminApi.listAuditLogs.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 40_300, httpStatus: 403, message: '需要管理端角色',
      traceId: 'tr-3', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('ACCESS_DENIED')
    wrapper.unmount()
  })
})
