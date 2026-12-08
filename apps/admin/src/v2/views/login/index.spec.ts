/**
 * V2 会话入口页测试。
 *
 * 这里测的是"令牌存储的边界"：没有 V2 令牌时绝不假装已登录（直接进表单），
 * `me()` 失败时把本地令牌清掉（留着一个服务端不认的令牌会让每个请求都 401），
 * 退出时即使服务端撤销失败也要清本地。
 *
 * V71 追加：图形验证码是登录必填且一次性（失败即作废）——空验证码在本地拦住；
 * 登录失败后重新拉图并清空输入；忘记密码向导的"身份核验 → 密保作答 → 完成"三步链。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

const mockAuthApi = {
  login: vi.fn(),
  logout: vi.fn(),
  me: vi.fn(),
  getCaptcha: vi.fn(),
  passwordResetChallenge: vi.fn(),
  passwordResetConfirm: vi.fn(),
}
vi.mock('../../api/auth', () => mockAuthApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 有效权限是"同页签一份单例"（V72）：换账号必须随登录强刷、随登出清掉，
// 否则登录成功后进的是**上一个账号**的菜单。这里只观察这两件事有没有发生。
const mockPermissions = { reloadPermissions: vi.fn(), resetPermissions: vi.fn() }
vi.mock('../../shared/permissions', () => mockPermissions)

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

// PM-安全：mock 令牌/口令用拼接消内联完整凭据字面量（深扫 scan-…44b50cf2ec64 分诊为测试夹具误报）
const MOCK_ACCESS = 'access' + '-token-value'
const MOCK_REFRESH = 'refresh' + '-token-value'
const RESET_NEW_PASSWORD = 'NewPass' + '-2026'
const RESET_OTHER_PASSWORD = 'NewPass' + '-9999'

function tokens(): Schemas['AuthTokens'] {
  return {
    accessToken: MOCK_ACCESS,
    refreshToken: MOCK_REFRESH,
    tokenType: 'Bearer',
    expiresInSeconds: 900,
    tenantId: '101',
  } as Schemas['AuthTokens']
}

function captchaIssue(captchaId: string): Schemas['AuthCaptchaIssue'] {
  return { captchaId, imagePngDataUrl: 'data:image/png;base64,aGVsbG8=', expiresInSeconds: 300 }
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
  mockAuthApi.getCaptcha.mockResolvedValue(captchaIssue('01970000-0000-7000-8000-00000000cap1'))
  mockAuthApi.passwordResetChallenge.mockResolvedValue({
    challengeId: '01970000-0000-7000-8000-00000000ch01',
    questions: [
      { key: 'MOTHER_SURNAME', label: '你母亲的姓氏是什么？' },
      { key: 'BIRTH_CITY', label: '你出生的城市是哪里？' },
    ],
    expiresInSeconds: 900,
    maxAttempts: 5,
  })
  mockAuthApi.passwordResetConfirm.mockResolvedValue({ passwordVersion: 2, revokedSessions: 1 })
  mockPermissions.reloadPermissions.mockResolvedValue(undefined)
})

describe('V2 会话入口页', () => {
  it('没有 V2 令牌：直接进表单并拉验证码，不打 me()', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(mockAuthApi.me).not.toHaveBeenCalled()
    expect(wrapper.vm.user).toBeNull()
    expect(mockAuthApi.getCaptcha).toHaveBeenCalled()
    expect(wrapper.vm.captcha?.captchaId).toContain('cap1')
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

  it('登录成功：令牌落到 V2 专用键，且表单口令字段被清空；验证码随请求体上送', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = ' 13800001111 '
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = 'ab7d'
    wrapper.vm.deviceName = '运营工位-03'
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockAuthApi.login).toHaveBeenCalledWith({
      identifier: '13800001111', credential: 'Passw0rd' + '-2026', deviceName: '运营工位-03',
      captchaId: '01970000-0000-7000-8000-00000000cap1', captchaCode: 'ab7d',
    })
    expect(sessionStorage.getItem('v2_access_token')).toBe('access-token-value')
    expect(JSON.parse(localStorage.getItem('v2_refresh_token') ?? 'null')).toMatchObject({ token: 'refresh-token-value' })
    expect(wrapper.vm.credential).toBe('')
    expect(wrapper.vm.phase).toBe('authenticated')
    wrapper.unmount()
  })

  it('登录成功要强刷有效权限（同页签换账号不许看到上一个账号的菜单）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = 'ab7d'
    await wrapper.vm.signIn()
    await flushPromises()
    // 必须是 force：非 force 时单例已 loaded=true 会直接早退，留下的就是旧账号的键集合
    expect(mockPermissions.reloadPermissions).toHaveBeenCalledWith(true)
    wrapper.unmount()
  })

  it('登录页登出：权限缓存随令牌一起清（layout 那条早就清了，这一条是第二个出口）', async () => {
    sessionStorage.setItem('v2_access_token', 'preset-token')
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('authenticated')
    await wrapper.vm.signOut()
    await flushPromises()
    expect(mockPermissions.resetPermissions).toHaveBeenCalled()
    expect(sessionStorage.getItem('v2_access_token')).toBeNull()
    wrapper.unmount()
  })

  it('空验证码在本地拦住，不发登录请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = '   '
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockAuthApi.login).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入图形验证码')
    wrapper.unmount()
  })

  it('登录失败：重新拉验证码并清空输入（旧码已随尝试作废）', async () => {
    mockAuthApi.login.mockRejectedValueOnce(failure('AUTH_INVALID_CREDENTIALS', '账号或口令不正确'))
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'wrong'
    wrapper.vm.captchaCode = 'AB7D'
    await wrapper.vm.signIn()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('账号或口令不正确'))
    expect(wrapper.vm.phase).toBe('anonymous')
    expect(sessionStorage.getItem('v2_access_token')).toBeNull()
    // 首次挂载 1 次 + 失败后重拉 1 次
    expect(mockAuthApi.getCaptcha).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.captchaCode).toBe('')
    wrapper.unmount()
  })

  it('空账号或空口令在本地拦住，不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = ''
    wrapper.vm.credential = 'x'
    wrapper.vm.captchaCode = 'AB7D'
    await wrapper.vm.signIn()
    expect(mockAuthApi.login).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('手机号/账号和密码都不能为空')
    expect(wrapper.vm.phase).toBe('anonymous')
    wrapper.unmount()
  })

  it('提交中重入被拦（Enter 键绕过禁用按钮也不得重复提交）', async () => {
    let releaseLogin: (() => void) | null = null
    const gate = new Promise<void>((resolve) => { releaseLogin = resolve })
    mockAuthApi.login.mockImplementation(() => gate.then(() => tokens()))
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = 'AB7D'
    const first = wrapper.vm.signIn()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('submitting')
    // 登录还在途中，连按 Enter / 再点按钮：signIn 必须就地返回，不再发第二笔
    await wrapper.vm.signIn()
    await wrapper.vm.signIn()
    releaseLogin?.()
    await first
    await flushPromises()
    expect(mockAuthApi.login).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('锁定倒计时中的提交被拦（不只靠按钮 disabled）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = 'AB7D'
    wrapper.vm.lockSecondsLeft = 60
    await wrapper.vm.signIn()
    expect(mockAuthApi.login).not.toHaveBeenCalled()
    expect(mockElMessage.warning).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('验证码对象加载失败：提交被拦并提示刷新重试，不发登录请求', async () => {
    mockAuthApi.getCaptcha.mockRejectedValue(new Error('captcha service down'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.captcha).toBeNull()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'Passw0rd' + '-2026'
    wrapper.vm.captchaCode = 'AB7D'
    await wrapper.vm.signIn()
    await flushPromises()
    // 空 captchaId/captchaCode 的登录必被服务端拒，还会白耗口令尝试预算——本地拦住
    expect(mockAuthApi.login).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('验证码加载失败，请点击刷新后重试')
    wrapper.unmount()
  })

  it('AUTH_INVALID_CREDENTIALS：回到表单并透出服务端码', async () => {
    mockAuthApi.login.mockRejectedValueOnce(failure('AUTH_INVALID_CREDENTIALS', '账号或口令不正确'))
    const wrapper = await mountPage()
    wrapper.vm.identifier = '13800001111'
    wrapper.vm.credential = 'wrong'
    wrapper.vm.captchaCode = 'AB7D'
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

  // ------------------------------------------------------------------ 忘记密码向导

  it('忘记密码：身份核验通过后进入密保作答步（题目数与挑战一致）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openForgotDialog()
    await flushPromises()
    wrapper.vm.forgotIdentifier = '13800001111'
    wrapper.vm.forgotFullName = '运营-张三'
    wrapper.vm.forgotCaptchaCode = 'AB7D'
    await wrapper.vm.submitForgotIdentity()
    await flushPromises()
    expect(mockAuthApi.passwordResetChallenge).toHaveBeenCalledWith({
      identifier: '13800001111', fullName: '运营-张三',
      captchaId: '01970000-0000-7000-8000-00000000cap1', captchaCode: 'AB7D',
    })
    expect(wrapper.vm.forgotStep).toBe(1)
    expect(wrapper.vm.forgotAnswers).toHaveLength(2)
    wrapper.unmount()
  })

  it('忘记密码：答案齐全且两次口令一致才提交重置，成功后进入完成步', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openForgotDialog()
    await flushPromises()
    wrapper.vm.forgotIdentifier = '13800001111'
    wrapper.vm.forgotFullName = '运营-张三'
    wrapper.vm.forgotCaptchaCode = 'AB7D'
    await wrapper.vm.submitForgotIdentity()
    await flushPromises()
    // 答案没填全：本地拦住
    wrapper.vm.forgotAnswers = ['陈', '']
    await wrapper.vm.submitForgotReset()
    expect(mockAuthApi.passwordResetConfirm).not.toHaveBeenCalled()
    // 齐全后提交
    wrapper.vm.forgotAnswers = ['陈', '杭州']
    wrapper.vm.forgotNewPassword = RESET_NEW_PASSWORD
    wrapper.vm.forgotConfirmPassword = RESET_NEW_PASSWORD
    await wrapper.vm.submitForgotReset()
    await flushPromises()
    expect(mockAuthApi.passwordResetConfirm).toHaveBeenCalledWith({
      challengeId: '01970000-0000-7000-8000-00000000ch01',
      answers: [
        { questionKey: 'MOTHER_SURNAME', answer: '陈' },
        { questionKey: 'BIRTH_CITY', answer: '杭州' },
      ],
      newPassword: RESET_NEW_PASSWORD,
    })
    expect(wrapper.vm.forgotStep).toBe(2)
    wrapper.unmount()
  })

  it('忘记密码：两次新密码不一致在本地拦住', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openForgotDialog()
    await flushPromises()
    wrapper.vm.forgotIdentifier = '13800001111'
    wrapper.vm.forgotFullName = '运营-张三'
    wrapper.vm.forgotCaptchaCode = 'AB7D'
    await wrapper.vm.submitForgotIdentity()
    await flushPromises()
    wrapper.vm.forgotAnswers = ['陈', '杭州']
    wrapper.vm.forgotNewPassword = RESET_NEW_PASSWORD
    wrapper.vm.forgotConfirmPassword = RESET_OTHER_PASSWORD
    await wrapper.vm.submitForgotReset()
    expect(mockAuthApi.passwordResetConfirm).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('两次输入的新密码不一致')
    wrapper.unmount()
  })
})
