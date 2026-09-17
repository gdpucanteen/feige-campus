import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const { list, audit, toggleBan, records, message, confirm } = vi.hoisted(() => ({
  list: vi.fn(),
  audit: vi.fn(),
  toggleBan: vi.fn(),
  records: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), info: vi.fn() },
  confirm: vi.fn(),
}))

vi.mock('@/api', () => ({ riderApi: { list, audit, toggleBan }, walletApi: { records } }))
vi.mock('@/stores', () => ({ useAuthStore: () => ({ schoolId: 7 }) }))
vi.mock('element-plus', () => ({ ElMessage: message, ElMessageBox: { confirm } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('@element-plus/icons-vue', () => ({ Refresh: { name: 'Refresh' } }))

describe('rider management behavior', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    list.mockResolvedValue({ list: [{ id: 'rider-1', userId: 'user-1', isBanned: 0, auditState: 0 }], total: 1 })
    audit.mockResolvedValue(undefined)
    toggleBan.mockResolvedValue(undefined)
    records.mockResolvedValue({ list: [{ id: 'wallet-1', amount: 12 }] })
    confirm.mockResolvedValue('confirm')
  })

  async function mountRider() {
    const mod = await import('./rider.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('loads riders with school and filter parameters', async () => {
    const wrapper = await mountRider()

    expect(list).toHaveBeenCalledWith({ page: 1, pageSize: 10, schoolId: 7, auditState: undefined, isBanned: undefined })
    expect(wrapper.vm.tableData).toHaveLength(1)
    expect(wrapper.vm.total).toBe(1)
    wrapper.unmount()
  })

  it('reports API error message when rider loading fails', async () => {
    list.mockRejectedValueOnce(new Error('backend unavailable'))
    const wrapper = await mountRider()

    expect(message.error).toHaveBeenCalledWith('backend unavailable')
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('audits rider and refreshes list for approve and reject states', async () => {
    const wrapper = await mountRider()
    list.mockClear()

    await wrapper.vm.handleAudit({ id: 'rider-1' }, 1)
    await flushPromises()
    expect(audit).toHaveBeenCalledWith('rider-1', 1)
    expect(message.success).toHaveBeenCalledWith('已通过')

    await wrapper.vm.handleAudit({ id: 'rider-1' }, 2)
    await flushPromises()
    expect(audit).toHaveBeenCalledWith('rider-1', 2)
    expect(message.success).toHaveBeenCalledWith('已拒绝')
    expect(list).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('reports audit failures using server error text', async () => {
    audit.mockRejectedValueOnce(new Error('audit denied'))
    const wrapper = await mountRider()

    await wrapper.vm.handleAudit({ id: 'rider-1' }, 1)

    expect(message.error).toHaveBeenCalledWith('audit denied')
    wrapper.unmount()
  })

  it('confirms ban toggle and refreshes riders', async () => {
    const wrapper = await mountRider()
    list.mockClear()

    await wrapper.vm.handleBan({ id: 'rider-1', isBanned: 0 })
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(toggleBan).toHaveBeenCalledWith('rider-1')
    expect(message.success).toHaveBeenCalledWith('操作成功')
    expect(list).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('silently handles a cancelled ban dialog', async () => {
    confirm.mockRejectedValueOnce('cancel')
    const wrapper = await mountRider()

    await wrapper.vm.handleBan({ id: 'rider-1', isBanned: 1 })

    expect(toggleBan).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('loads rider wallet records by user id and opens records panel', async () => {
    const wrapper = await mountRider()

    await wrapper.vm.viewRecords({ id: 'rider-1', userId: 'user-1' })

    expect(records).toHaveBeenCalledWith(1, 50, 'user-1')
    expect(wrapper.vm.records).toHaveLength(1)
    expect(wrapper.vm.showRecords).toBe(true)
    wrapper.unmount()
  })

  it('falls back to rider id and reports wallet lookup failure', async () => {
    records.mockRejectedValueOnce(new Error('wallet unavailable'))
    const wrapper = await mountRider()

    await wrapper.vm.viewRecords({ id: 'rider-1' })

    expect(records).toHaveBeenCalledWith(1, 50, 'rider-1')
    expect(message.info).toHaveBeenCalledWith('暂无流水数据')
    expect(wrapper.vm.showRecords).toBe(false)
    wrapper.unmount()
  })
})
