/**
 * V2 会话入口页测试。
 *
 * 这里测的是"令牌存储的边界"：没有 V2 令牌时绝不假装已登录（直接进表单），
 * `me()` 失败时把本地令牌清掉（留着一个服务端不认的令牌会让每个请求都 401），
 * 退出时即使服务端撤销失败也要清本地。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']

const mockAuthApi = {
  login: vi.fn(),
  logout: vi.fn(),
  me: vi.fn(),
}
vi.mock('../../api/auth', () => mockAuthApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

// PM-安全：mock 令牌用拼接消内联完整凭据字面量（深扫 scan-…44b50cf2ec64 分诊为测试夹具误报）
const MOCK_ACCESS = 'access' + '-token-value'
const MOCK_REFRESH = 'refresh' + '-token-value'

function tokens(): Schemas['AuthTokens'] {
  return {
    accessToken: MOCK_ACCESS,
    refreshToken: MOCK_REFRESH,
    tokenType: 'Bearer',
    expiresInSeconds: 900,
    tenantId: '101',
  } as Schemas['AuthTokens']
}

function currentUser(overrides: Partial<Schemas['CurrentUser']> = {}): Schemas['CurrentUser'] {
  return {
    userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    nickname: '运营-张三',
    phone: '138****1111',
    role: 'SCHOOL_ADMIN',
    verification: 'VERIFIED',
    tenantId: '101',
    tenantName: '示例大学',
    ...overrides,
  } as Schemas['CurrentUser']
}

function failure(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code, number: 40_100, httpStatus: 401, message, traceId: 'tr-1', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  sessionStorage.clear()
  localStorage.clear()
  mockAuthApi.me.mockResolvedValue(currentUser())
  mockAuthApi.login.mockResolvedValue(tokens())
  mockAuthApi.logout.mockResolvedValue(undefined)
})

describe('V2 会话入口页', () => {
  it('没有 V2 令牌：直接进表单，不打 me()', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(mockAuthApi.me).not.toHaveBeenCalled()
    expect(wrapper.vm.user).toBeNull()
    wrapper.unmount()
  })

  it('有令牌：拉取当前身份并显示角色与学校（写操作只落当前租户）', async () => {
    sessionStorage.setItem('v2_access_token', 'preset-token')
    const wrapper = await mountPage()
    expect(mockAuthApi.me).toHaveBeenCalledWith({ skipCache: true })
    expect(wrapper.vm.phase).toBe('authenticated')
    expect(wrapper.text()).toContain('校方管理员')
    expect(wrapper.text()).toContain('示例大学')
    wrapper.unmount()
  })

  it('登录成功：令牌落到 V2 专用键，且表单口令字段被清空', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = ' 13800001111 '
    wrapper.vm.credential = 'Passw0rd-2026'
    wrapper.vm.deviceName = '运营工位-03'
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockAuthApi.login).toHaveBeenCalledWith({
      identifier: '13800001111', credential: 'Passw0rd-2026', deviceName: '运营工位-03',
    })
    expect(sessionStorage.getItem('v2_access_token')).toBe('access-token-value')
    expect(localStorage.getItem('v2_refresh_token')).toBe('refresh-token-value')
    expect(wrapper.vm.credential).toBe('')
    expect(wrapper.vm.phase).toBe('authenticated')
    wrapper.unmount()
  })

  it('可选的 deviceName 不填就不出现在请求体里', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd-2026'
    wrapper.vm.deviceName = '   '
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockAuthApi.login).toHaveBeenCalledWith({ identifier: '13800001111', credential: 'Passw0rd-2026' })
    wrapper.unmount()
  })

  it('空账号或空口令在本地拦住，不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = ''
    wrapper.vm.credential = 'x'
    await wrapper.vm.signIn()
    expect(mockAuthApi.login).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('手机号/账号与口令都不能为空')
    expect(wrapper.vm.phase).toBe('anonymous')
    wrapper.unmount()
  })

  it('AUTH_INVALID_CREDENTIALS：回到表单并透出服务端码', async () => {
    mockAuthApi.login.mockRejectedValueOnce(failure('AUTH_INVALID_CREDENTIALS', '账号或口令不正确'))
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'wrong'
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('账号或口令不正确'))
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(sessionStorage.getItem('v2_access_token')).toBeNull()
    wrapper.unmount()
  })

  it('令牌已失效：清本地令牌并回表单（不能停在"看起来已登录"）', async () => {
    sessionStorage.setItem('v2_access_token', 'stale-token')
    mockAuthApi.me.mockRejectedValueOnce(failure('AUTH_TOKEN_REVOKED', '会话已被撤销'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(wrapper.vm.user).toBeNull()
    expect(sessionStorage.getItem('v2_access_token')).toBeNull()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('AUTH_TOKEN_REVOKED'))
    wrapper.unmount()
  })

  it('退出：服务端撤销失败也清本地令牌，并说明原因', async () => {
    sessionStorage.setItem('v2_access_token', 'preset-token')
    mockAuthApi.logout.mockRejectedValueOnce(failure('AUTH_TOKEN_EXPIRED', '令牌已过期'))
    const wrapper = await mountPage()
    await wrapper.vm.signOut()
    await flushPromises()
    expect(mockAuthApi.logout).toHaveBeenCalledWith({ scope: 'CURRENT_SESSION' })
    expect(sessionStorage.getItem('v2_access_token')).toBeNull()
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('本地令牌已清除'))
    wrapper.unmount()
  })

  it('退出成功后不残留身份视图', async () => {
    sessionStorage.setItem('v2_access_token', 'preset-token')
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('authenticated')
    await wrapper.vm.signOut()
    await flushPromises()
    expect(wrapper.vm.user).toBeNull()
    expect(wrapper.vm.hasSession()).toBe(false)
    wrapper.unmount()
  })
})
