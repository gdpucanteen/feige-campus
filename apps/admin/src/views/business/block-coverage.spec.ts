import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const { list, unblock, message, confirm } = vi.hoisted(() => ({
  list: vi.fn(),
  unblock: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  confirm: vi.fn(),
}))

vi.mock('@/api', () => ({ blockApi: { list, unblock } }))
vi.mock('element-plus', () => ({ ElMessage: message, ElMessageBox: { confirm } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('@element-plus/icons-vue', () => ({ Refresh: { name: 'Refresh' } }))

describe('block management behavior', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    list.mockResolvedValue({ list: [{ id: 'record-1', userId: 'user-1', targetId: 'user-2', targetState: 1 }], total: 1 })
    unblock.mockResolvedValue(undefined)
    confirm.mockResolvedValue('confirm')
  })

  async function mountBlock() {
    const mod = await import('./block.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('loads records with current pagination and updates table state', async () => {
    const wrapper = await mountBlock()

    expect(list).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(wrapper.vm.tableData).toHaveLength(1)
    expect(wrapper.vm.total).toBe(1)
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('uses row count when API omits total', async () => {
    list.mockResolvedValueOnce({ list: [{ id: 'record-1' }, { id: 'record-2' }] })
    const wrapper = await mountBlock()

    expect(wrapper.vm.total).toBe(2)
    wrapper.unmount()
  })

  it('clears records and reports load failures', async () => {
    list.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountBlock()

    expect(wrapper.vm.tableData).toEqual([])
    expect(wrapper.vm.loading).toBe(false)
    expect(message.error).toHaveBeenCalledWith('加载失败')
    wrapper.unmount()
  })

  it('resets page before loading when page size changes', async () => {
    const wrapper = await mountBlock()
    list.mockClear()
    wrapper.vm.page = 4
    wrapper.vm.pageSize = 50

    wrapper.vm.handleFilter()
    await flushPromises()

    expect(wrapper.vm.page).toBe(1)
    expect(list).toHaveBeenCalledWith({ page: 1, pageSize: 50 })
    wrapper.unmount()
  })

  it('warns and skips API call when record id is missing', async () => {
    const wrapper = await mountBlock()
    unblock.mockClear()

    await wrapper.vm.handleUnblock('')

    expect(message.warning).toHaveBeenCalledWith('缺少拉黑记录ID')
    expect(unblock).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('confirms and unblocks a record, then refreshes data', async () => {
    const wrapper = await mountBlock()
    list.mockClear()

    await wrapper.vm.handleUnblock('record-1')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(unblock).toHaveBeenCalledWith('record-1')
    expect(message.success).toHaveBeenCalledWith('已解除拉黑')
    expect(list).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    wrapper.unmount()
  })

  it('does not report an error when confirmation is cancelled', async () => {
    confirm.mockRejectedValueOnce('cancel')
    const wrapper = await mountBlock()
    message.error.mockClear()

    await wrapper.vm.handleUnblock('record-1')

    expect(unblock).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('reports non-cancel errors while unblocking', async () => {
    confirm.mockRejectedValueOnce(new Error('dialog failed'))
    const wrapper = await mountBlock()

    await wrapper.vm.handleUnblock('record-1')

    expect(message.error).toHaveBeenCalledWith('操作失败')
    wrapper.unmount()
  })
})
