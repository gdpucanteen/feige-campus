import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const { records, error } = vi.hoisted(() => ({
  records: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api', () => ({ walletApi: { records } }))
vi.mock('element-plus', () => ({ ElMessage: { error } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('@element-plus/icons-vue', () => ({ Refresh: { name: 'Refresh' } }))

describe('wallet management behavior', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    records.mockResolvedValue({
      list: [
        { userId: 'user-1', changeType: 'income', amount: 10 },
        { userId: 'user-2', changeType: 'expense', amount: 4 },
      ],
      total: 2,
    })
  })

  async function mountWallet() {
    const mod = await import('./wallet.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('passes trimmed user filter and keeps income records', async () => {
    const wrapper = await mountWallet()
    wrapper.vm.searchUserId = '  user-1  '
    wrapper.vm.searchChangeType = 'income'

    expect(wrapper.vm.filteredData).toHaveLength(1)
    expect(wrapper.vm.filteredData[0].userId).toBe('user-1')
    wrapper.vm.handleFilter()
    await flushPromises()

    expect(records).toHaveBeenLastCalledWith(1, 20, 'user-1')
    wrapper.unmount()
  })

  it('recognizes numeric and localized change types for filtering', async () => {
    const wrapper = await mountWallet()
    wrapper.vm.tableData = [
      { userId: 'n0', changeType: 0 },
      { userId: 'n1', changeType: 1 },
      { userId: 'n6', changeType: 6 },
      { userId: 'n2', changeType: 2 },
      { userId: 'localized', changeType: '收入' },
      { userId: 'unknown', changeType: null },
    ]
    // BUG-12修复: 对齐后端 WalletServiceImpl changeType 语义 —
    // 1=接单收入/6=提现失败退回 为收入；0/2/3/4/未知 为支出侧
    wrapper.vm.searchChangeType = 'expense'
    expect(wrapper.vm.filteredData.map((row: { userId: string }) => row.userId)).toEqual(['n0', 'n2', 'unknown'])

    wrapper.vm.searchChangeType = 'income'
    expect(wrapper.vm.filteredData.map((row: { userId: string }) => row.userId)).toEqual(['n1', 'n6', 'localized'])

    wrapper.vm.searchChangeType = ''
    expect(wrapper.vm.filteredData).toHaveLength(6)
    wrapper.unmount()
  })

  it('handles malformed response by clearing table without throwing', async () => {
    records.mockResolvedValueOnce(null)
    const wrapper = await mountWallet()

    expect(wrapper.vm.tableData).toEqual([])
    expect(wrapper.vm.total).toBe(0)
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('reports request failure and resets loading state', async () => {
    records.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountWallet()

    expect(error).toHaveBeenCalledWith('加载失败')
    expect(wrapper.vm.tableData).toEqual([])
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })
})
