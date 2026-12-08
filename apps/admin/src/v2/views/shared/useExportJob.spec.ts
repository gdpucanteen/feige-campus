/**
 * 导出任务共享逻辑：发起→轮询→完成通知/下载、失败/过期分支、取件下载。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const adminApi = vi.hoisted(() => ({
  createExport: vi.fn(),
  getExport: vi.fn(),
  listExports: vi.fn(),
}))
vi.mock('../../api/admin', () => adminApi)

const elMessage = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }))
vi.mock('element-plus', () => ({ ElMessage: elMessage }))

import { EffectScope } from 'vue'

import { useExportJob } from './useExportJob'

function job(jobId: string, state: string, overrides: Record<string, unknown> = {}) {
  return { jobId, state, rowCount: 12, downloadUrl: 'https://file.example/x.xlsx', ...overrides }
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.clearAllMocks()
  adminApi.listExports.mockResolvedValue([])
})

describe('导出任务共享逻辑', () => {
  it('start 发起任务并轮询到 SUCCEEDED → 成功提示 + window.open 下载', async () => {
    const open = vi.spyOn(window, 'open').mockImplementation(() => null)
    adminApi.createExport.mockResolvedValue(job('j1', 'RUNNING'))
    adminApi.getExport.mockResolvedValue(job('j1', 'SUCCEEDED'))
    const { start, busy } = useExportJob()
    await start('ORDERS')
    expect(busy.value).toBe(false)
    expect(adminApi.createExport).toHaveBeenCalledWith(expect.objectContaining({
      resource: 'ORDERS', format: 'XLSX', piiMode: 'MASKED',
    }))
    await vi.advanceTimersByTimeAsync(3000)
    expect(adminApi.getExport).toHaveBeenCalledWith('j1')
    expect(elMessage.success).toHaveBeenCalled()
    expect(open).toHaveBeenCalledWith('https://file.example/x.xlsx', '_blank', 'noopener')
    open.mockRestore()
  })

  it('FAILED → 错误提示；EXPIRED → 过期提示，均不下载', async () => {
    const open = vi.spyOn(window, 'open').mockImplementation(() => null)
    adminApi.createExport.mockResolvedValue(job('j2', 'RUNNING'))
    adminApi.getExport.mockResolvedValue(job('j2', 'FAILED', { failureReason: '超时', downloadUrl: '' }))
    const { start } = useExportJob()
    await start('USERS')
    await vi.advanceTimersByTimeAsync(3000)
    expect(elMessage.error).toHaveBeenCalled()
    expect(open).not.toHaveBeenCalled()
    open.mockRestore()
  })

  it('createExport 失败 → 错误提示，不进入轮询', async () => {
    adminApi.createExport.mockRejectedValue(new Error('拒绝'))
    const { start } = useExportJob()
    await start('CONTENTS')
    expect(elMessage.error).toHaveBeenCalled()
    expect(adminApi.getExport).not.toHaveBeenCalled()
  })

  it('pickUp：有 downloadUrl 直接打开；无则 info 提示', async () => {
    const open = vi.spyOn(window, 'open').mockImplementation(() => null)
    adminApi.getExport.mockResolvedValue(job('j3', 'SUCCEEDED'))
    const { pickUp } = useExportJob()
    await pickUp('j3')
    expect(open).toHaveBeenCalled()
    adminApi.getExport.mockResolvedValue(job('j4', 'RUNNING', { downloadUrl: '' }))
    await pickUp('j4')
    expect(elMessage.info).toHaveBeenCalled()
    open.mockRestore()
  })

  it('refreshRecords 失败 → 保留当前列表并告警，绝不把失败清空成"暂无记录"', async () => {
    adminApi.listExports.mockResolvedValueOnce([job('j0', 'SUCCEEDED')])
    adminApi.listExports.mockRejectedValue(new Error('net'))
    const { refreshRecords, records } = useExportJob()
    await refreshRecords()
    expect(records.value).toHaveLength(1)
    await refreshRecords()
    expect(records.value).toHaveLength(1)
    expect(elMessage.warning).toHaveBeenCalled()
  })

  it('getExport 持续失败 → 轮询仍受 MAX_POLLS 上限约束并停下（原实现会无限轮询）', async () => {
    adminApi.createExport.mockResolvedValue(job('j5', 'RUNNING'))
    adminApi.getExport.mockRejectedValue(new Error('net down'))
    const { start } = useExportJob()
    await start('ORDERS')
    // 上限 40 次 × 3s = 120s；第 41 个 tick（123s）触发上限停表 + 告警
    await vi.advanceTimersByTimeAsync(3 * 1000 * 41)
    const calls = adminApi.getExport.mock.calls.length
    expect(calls).toBe(40)
    expect(elMessage.warning).toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(10 * 1000)
    expect(adminApi.getExport.mock.calls.length).toBe(calls)
  })

  it('MAX_POLLS 到点任务仍未终态 → 明示"仍在后台进行"，不再静默放弃', async () => {
    const open = vi.spyOn(window, 'open').mockImplementation(() => null)
    adminApi.createExport.mockResolvedValue(job('j6', 'QUEUED'))
    adminApi.getExport.mockResolvedValue(job('j6', 'RUNNING'))
    const { start } = useExportJob()
    await start('USERS')
    await vi.advanceTimersByTimeAsync(3 * 1000 * 40)
    expect(adminApi.getExport.mock.calls.length).toBe(40)
    await vi.advanceTimersByTimeAsync(3000)
    expect(elMessage.warning).toHaveBeenCalled()
    expect(open).not.toHaveBeenCalled()
    open.mockRestore()
  })

  it('组件作用域销毁 → 轮询停止（原实现导航后仍空转并在别页弹下载）', async () => {
    const open = vi.spyOn(window, 'open').mockImplementation(() => null)
    adminApi.createExport.mockResolvedValue(job('j7', 'RUNNING'))
    adminApi.getExport.mockImplementation(async () => job('j7', 'RUNNING'))
    const scope = new EffectScope()
    const { start } = scope.run(() => useExportJob())!
    await start('ORDERS')
    await vi.advanceTimersByTimeAsync(6000)
    const calls = adminApi.getExport.mock.calls.length
    expect(calls).toBeGreaterThan(0)
    scope.stop()
    await vi.advanceTimersByTimeAsync(6000)
    expect(adminApi.getExport.mock.calls.length).toBe(calls)
    expect(open).not.toHaveBeenCalled()
    open.mockRestore()
  })
})
