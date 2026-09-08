import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const { stats, usage, users, error } = vi.hoisted(() => ({
  stats: vi.fn(),
  usage: vi.fn(),
  users: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api', () => ({ adminApi: { getAITokenStats: stats, getAITokenUsage: usage, getUsers: users } }))
vi.mock('element-plus', () => ({ ElMessage: { error } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

// 接线同步: 页面移除"待后端补充接口"降级提示，
// 改调管理端 GET /v1/admin/ai-token/usage 渲染按用户用量明细表
describe('AI token page behavior', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stats.mockResolvedValue({ totalTokens: 100, usedTokens: 25 })
    usage.mockResolvedValue({
      list: [
        { userId: 'user-1', nickname: '张三', balance: 88, totalRecharge: 100, totalConsume: 12, updateTime: '2026-01-01' },
      ],
      total: 1,
    })
    users.mockResolvedValue({ list: [{ userId: 'user-1', usedTokens: 10 }], total: 1 })
  })

  async function mountAi() {
    const mod = await import('./ai.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('loads token statistics and per-user usage from admin endpoint', async () => {
    const wrapper = await mountAi()

    expect(stats).toHaveBeenCalledOnce()
    expect(usage).toHaveBeenCalledWith({ page: 1, pageSize: 20, keyword: undefined })
    // 借用 /v1/admin/users 冒充用量明细的旧逻辑不再存在
    expect(users).not.toHaveBeenCalled()
    expect(wrapper.vm.stats.totalTokens).toBe(100)
    expect(wrapper.vm.usageData.length).toBe(1)
    expect(wrapper.vm.usageData[0].nickname).toBe('张三')
    expect(wrapper.vm.total).toBe(1)
    expect(wrapper.element.childNodes.length).toBeGreaterThan(0)
    wrapper.unmount()
  })

  it('reports statistics request failure and resets loading state', async () => {
    stats.mockRejectedValueOnce(new Error('stats unavailable'))
    const wrapper = await mountAi()

    expect(error).toHaveBeenCalledWith('加载失败')
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('reports usage request failure and clears the usage table', async () => {
    usage.mockRejectedValueOnce(new Error('usage unavailable'))
    const wrapper = await mountAi()

    expect(error).toHaveBeenCalledWith('加载失败')
    expect(wrapper.vm.usageData.length).toBe(0)
    expect(wrapper.vm.usageLoading).toBe(false)
    wrapper.unmount()
  })

  it('handleFilter resets to first page and passes keyword to the usage endpoint', async () => {
    const wrapper = await mountAi()
    vi.clearAllMocks()
    usage.mockResolvedValue({ list: [], total: 0 })
    wrapper.vm.page = 5
    wrapper.vm.keyword = '李四'
    await wrapper.vm.handleFilter()
    await flushPromises()

    expect(wrapper.vm.page).toBe(1)
    expect(usage).toHaveBeenCalledWith({ page: 1, pageSize: 20, keyword: '李四' })
    wrapper.unmount()
  })
})
