/**
 * 角色与权限中心页测试：词表、权限矩阵与诚实边界必须如实呈现，
 * 且不允许出现"新建账号/新建角色"这类契约里不存在的能力入口。
 */
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAuthApi.me.mockResolvedValue({ nickname: 'QA管理员', role: 'SCHOOL_ADMIN' })
})

describe('角色与权限页（V2）', () => {
  it('呈现五格角色词表与权限矩阵（含版主/财务两类专项角色）', async () => {
    const wrapper = await mountPage()
    const roles = wrapper.vm.ROLE_CARDS.map((r: { value: string }) => r.value)
    expect(roles).toEqual(['PLATFORM_ADMIN', 'SCHOOL_ADMIN', 'MODERATOR', 'FINANCE_OPERATOR', 'STUDENT'])
    const matrix = wrapper.vm.MATRIX as Array<{ domain: string; roles: string[] }>
    expect(matrix.length).toBeGreaterThanOrEqual(10)
    const withModerator = matrix.filter(row => row.roles.includes('MODERATOR'))
    const withFinance = matrix.filter(row => row.roles.includes('FINANCE_OPERATOR'))
    expect(withModerator.length).toBeGreaterThan(0)
    expect(withFinance.length).toBeGreaterThan(0)
    wrapper.unmount()
  })

  it('展示当前角色（me 成功 → 校方管理员），失败不拦路', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.currentRoleText).toBe('校方管理员')
    wrapper.unmount()

    mockAuthApi.me.mockRejectedValueOnce(new Error('401'))
    const failed = await mountPage()
    expect(failed.vm.currentRoleText).toBe('—')
    failed.unmount()
  })

  it('不提供新建账号/新建角色按钮：角色动作深链到用户管理', async () => {
    const wrapper = await mountPage()
    // 页面会在「诚实边界」小节里用引号提到这两个词，因此只断言交互按钮，不断言全文
    const buttonTexts = wrapper.findAll('button').map(b => b.text())
    expect(buttonTexts.some(t => t.includes('新建账号') || t.includes('新增角色'))).toBe(false)
    await wrapper.vm.goUsers()
    expect(mockRouterPush).toHaveBeenCalledWith('/v2/users')
    wrapper.unmount()
  })
})
