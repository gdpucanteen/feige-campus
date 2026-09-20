/**
 * V2 账号安全页用例（VC-169）：改密链路只提交契约允许的两个字段、结果如实回报会话影响、
 * 失败文案沿用服务端事实且提示"计入登录失败预算"。
 *
 * 这一页的存在意义不在表单，而在三条容易写错的口径：
 *  1. 服务端 `currentSessionKept` 为 false 时必须真的把用户送回登录页，而不是留在原地显示成功；
 *  2. 改密时的错口令会**计入登录失败预算**（IdentityApplicationService.changePassword 里显式 recordFailure），
 *     所以失败文案必须带锁定风险，否则用户连点几次就把自己的号锁了；
 *  3. 任何一处都不许把密码明文渲染出来（包括失败回填）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { identityApi, taro } = vi.hoisted(() => ({
  identityApi: {
    changePassword: vi.fn(),
  },
  taro: {
    getCurrentInstance: vi.fn(() => ({ router: { params: {} } })),
    redirectTo: vi.fn(),
    showToast: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

vi.mock('../../services/api/identity', () => identityApi)
vi.mock('@tarojs/taro', () => ({ default: taro }))

function apiError(code: string, httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_001,
    httpStatus,
    message,
    traceId: 'trace-security-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

function expose(wrapper: VueWrapper<unknown>): Record<string, any> {
  return (wrapper.vm as unknown) as Record<string, any>
}

async function fill(wrapper: VueWrapper<unknown>, current: string, next: string): Promise<void> {
  const vm = expose(wrapper)
  vm.form.currentPassword = current
  vm.form.newPassword = next
  await flushPromises()
}

beforeEach(() => {
  identityApi.changePassword.mockReset()
  taro.redirectTo.mockReset()
})

describe('提交内容', () => {
  it('只提交 currentPassword / newPassword 两个字段，不带任何额外键', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 2, revokedOtherSessions: 0, currentSessionKept: true })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(identityApi.changePassword).toHaveBeenCalledTimes(1)
    expect(identityApi.changePassword.mock.calls[0][0]).toEqual({ currentPassword: 'old-pass-123', newPassword: 'new-pass-456' })
  })

  it('两个字段齐了才允许提交；任意为空都不发请求', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    await fill(wrapper, '', 'new-pass-456')
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()

    await fill(wrapper, 'old-pass-123', '')
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()
  })

  it('超过契约硬上限（72，BCrypt 边界：服务端拒绝而不是静默截断）时挡在本地', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    await fill(wrapper, 'old-pass-123', 'x'.repeat(73))
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()
    expect(String(vm.formError)).toContain('72')
  })
})

describe('成功后的会话口径', () => {
  it('revokedOtherSessions > 0 时如实报出被退出的设备数', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 5, revokedOtherSessions: 3, currentSessionKept: true })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(expose(wrapper).outcomeText).toContain('3')
    expect(taro.redirectTo).not.toHaveBeenCalled()
  })

  it('一台其它设备都没有时不谎称"已退出设备"', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 2, revokedOtherSessions: 0, currentSessionKept: true })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(expose(wrapper).outcomeText).not.toMatch(/已退出/)
  })

  it('currentSessionKept=false 时必须把用户送去重新登录，而不是留在本页显示成功', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 4, revokedOtherSessions: 2, currentSessionKept: false })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(taro.redirectTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining('pages/auth/index') }))
  })
})

describe('失败口径', () => {
  it('当前密码不正确：沿用服务端文案，并提示会计入登录失败预算', async () => {
    identityApi.changePassword.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', 401, '当前密码不正确'))
    const wrapper = await mountPage()
    await fill(wrapper, 'wrong-pass', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    const vm = expose(wrapper)
    expect(String(vm.errorText)).toContain('当前密码不正确')
    expect(String(vm.lockRiskText)).toContain('锁定')
  })

  it('网络类失败不谎称"密码未修改"之外的结论，也不清空用户已输入的内容', async () => {
    identityApi.changePassword.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    const vm = expose(wrapper)
    expect(String(vm.errorText).length).toBeGreaterThan(0)
    expect(vm.form.newPassword).toBe('new-pass-456')
  })

  it('任何分支都不把密码明文渲染进视图', async () => {
    identityApi.changePassword.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', 401, '当前密码不正确'))
    const wrapper = await mountPage()
    await fill(wrapper, 'super-secret-current', 'super-secret-new')
    await expose(wrapper).submit()
    await flushPromises()
    expect(wrapper.text()).not.toContain('super-secret-current')
    expect(wrapper.text()).not.toContain('super-secret-new')
  })
})
