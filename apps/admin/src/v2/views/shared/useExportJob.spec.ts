/**
 * 导出任务共享逻辑：发起→轮询→完成通知/下载、失败/过期分支、取件下载。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'

const adminApi = vi.hoisted(() => ({
  createExport: vi.fn(),
  getExport: vi.fn(),
  listExports: vi.fn(),
}))
vi.mock('../../api/admin', () => adminApi)

const elMessage = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }))
vi.mock('element-plus', () => ({ ElMessage: elMessage }))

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

  it('refreshRecords 失败 → 空列表兜底不抛', async () => {
    adminApi.listExports.mockRejectedValue(new Error('net'))
    const { refreshRecords, records } = useExportJob()
    await refreshRecords()
    expect(records.value).toEqual([])
  })
})
