import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const { stats, users, error } = vi.hoisted(() => ({
  stats: vi.fn(),
  users: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api', () => ({ adminApi: { getAITokenStats: stats, getUsers: users } }))
vi.mock('element-plus', () => ({ ElMessage: { error } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('@element-plus/icons-vue', () => ({ Refresh: { name: 'Refresh' } }))

describe('AI token page behavior', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stats.mockResolvedValue({ totalTokens: 100, usedTokens: 25 })
    users.mockResolvedValue({ list: [{ userId: 'user-1', usedTokens: 10 }], total: 1 })
  })

  async function mountAi() {
    const mod = await import('./ai.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('loads token statistics and user usage rows', async () => {
    const wrapper = await mountAi()

    expect(stats).toHaveBeenCalledOnce()
    expect(users).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(wrapper.vm.stats.totalTokens).toBe(100)
    expect(wrapper.vm.tableData).toHaveLength(1)
    expect(wrapper.vm.total).toBe(1)
    wrapper.unmount()
  })

  it('keeps statistics when user list request fails', async () => {
    users.mockRejectedValueOnce(new Error('users unavailable'))
    const wrapper = await mountAi()

    expect(wrapper.vm.stats.totalTokens).toBe(100)
    expect(wrapper.vm.tableData).toEqual([])
    expect(wrapper.vm.total).toBe(0)
    expect(error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('reports statistics request failure and resets page state', async () => {
    stats.mockRejectedValueOnce(new Error('stats unavailable'))
    const wrapper = await mountAi()

    expect(error).toHaveBeenCalledWith('加载失败')
    expect(wrapper.vm.tableData).toEqual([])
    expect(wrapper.vm.loading).toBe(false)
    expect(users).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('resets pagination before reloading', async () => {
    const wrapper = await mountAi()
    stats.mockClear()
    users.mockClear()
    wrapper.vm.page = 3

    wrapper.vm.handleFilter()
    await flushPromises()

    expect(wrapper.vm.page).toBe(1)
    expect(users).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    wrapper.unmount()
  })
})
