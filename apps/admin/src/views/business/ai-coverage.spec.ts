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

// BUG-24修复同步: 页面移除了借用 admin users 接口的假用量表格，
// 仅保留 AI Token 汇总卡片 + 待后端补充按用户用量接口的提示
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

  it('loads token statistics without fake user usage table', async () => {
    const wrapper = await mountAi()

    expect(stats).toHaveBeenCalledOnce()
    // BUG-24修复: 不再借用 /v1/admin/users 冒充 AI 用量明细
    expect(users).not.toHaveBeenCalled()
    expect(wrapper.vm.stats.totalTokens).toBe(100)
    expect(wrapper.vm.stats.usedTokens).toBe(25)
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
})
