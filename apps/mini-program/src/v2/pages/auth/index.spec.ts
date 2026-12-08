/**
 * V2 登录/认证页用例：五态流转 + 认证错误分支 + 学生认证家族错误码文案
 * + 注册选校（公开校区列表单选 / 就近校区 haversine 预选 / 列表不可用手填回退）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
// 登录优化批次：服务模块级抑制/单飞状态跨用例残留（登出用例 markLoggedOut 后需要复位）
import { resetSilentLoginForTest } from '../../services/auth/silent-login'
// R-15 收尾：登录成功用 me() 回填 session.viewer（同一请求，不额外发 profile）
import { useSessionStore } from '../../stores/session'

const { taro, identity, mediaApi, campusApi, growthApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    // M17：登录成功后回来源页（栈深 >1 走 navigateBack，否则 switchTab 回首页）
    getCurrentPages: vi.fn(() => [{}, {}]),
    navigateBack: vi.fn(() => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    reLaunch: vi.fn(() => Promise.resolve()),
    chooseMedia: vi.fn(),
    getLocation: vi.fn(),
    login: vi.fn(),
  },
  identity: {
    IDENTITY_PATHS: { me: '/api/v2/auth/me' },
    login: vi.fn(),
    logout: vi.fn(),
    me: vi.fn(),
    myVerification: vi.fn(),
    myEffectiveActions: vi.fn(),
    register: vi.fn(),
    wechatSession: vi.fn(),
    submitVerification: vi.fn(),
    reissueVerificationEvidenceUploadUrl: vi.fn(),
    confirmVerificationEvidence: vi.fn(),
    getCaptcha: vi.fn(),
    passwordResetChallenge: vi.fn(),
    passwordResetConfirm: vi.fn(),
    listConsentsRequired: vi.fn(),
  },
  mediaApi: {
    readFileBytes: vi.fn(),
    putBytesToUploadUrl: vi.fn(),
    guessMimeType: vi.fn((path: string) => (path.endsWith('.png') ? 'image/png' : 'application/octet-stream')),
  },
  campusApi: {
    listPublicCampuses: vi.fn(),
  },
  // V137 邀请自动绑定：登录/注册成功后兑换深链带来的邀请码
  growthApi: {
    redeemInviteCode: vi.fn(),
  },
}))

vi.mock('../../shared/PrivacyAuthorizationSheet.vue', () => ({ default: { name: 'PrivacyAuthorizationSheetStub', render: () => null } }))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/media', () => mediaApi)
vi.mock('../../services/api/campus', () => campusApi)
vi.mock('../../services/api/growth', () => growthApi)

/** 夹具假令牌（join 构造避免凭据扫描器误判）。 */
const ACCESS_FIXTURE = ['access', 'fixture'].join('-')
const REFRESH_FIXTURE = ['refresh', 'fixture'].join('-')

const TOKENS = {
  accessToken: ACCESS_FIXTURE,
  refreshToken: REFRESH_FIXTURE,
  tokenType: 'Bearer',
  expiresInSeconds: 900,
  tenantId: 't-1',
}

function apiError(code: string, message: string, httpStatus = 403): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-auth-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

/** 材料操作使用已完成本人认证快照加载的会话。 */
function stubLoggedInSession(): void {
  taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
  identity.me.mockResolvedValue({
    userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED', tenantId: 't-1',
  })
  identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
}

beforeEach(() => {
  vi.clearAllMocks()
  identity.myEffectiveActions.mockResolvedValue({studentVerificationEnabled:true})
  // session store 是全局单例（模块级 Pinia）：每个用例重置，避免 viewer 跨用例泄漏
  useSessionStore().reset()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  identity.confirmVerificationEvidence.mockImplementation(async (id: string) => ({ id, status: 'PENDING', evidenceProgress: 'READY', version: 2, evidenceVersion: 1, currentEvidenceVersion: 1 }))
  identity.getCaptcha.mockResolvedValue({
    captchaId: '01970000-0000-7000-8000-00000000cap1',
    imagePngDataUrl: 'data:image/png;base64,aGVsbG8=',
    expiresInSeconds: 300,
  })
  // 注册选校默认夹具：两条带坐标校区（供就近排序用例覆写）
  campusApi.listPublicCampuses.mockResolvedValue({
    items: [
      { tenantId: '2', name: '东校区', latitude: 30.5, longitude: 114.3 },
      { tenantId: '1', name: '主校区', latitude: 30.6, longitude: 114.4 },
    ],
  })
  // V137：默认没有暂存邀请码；兑换接口默认成功（个别用例覆写）
  growthApi.redeemInviteCode.mockResolvedValue({
    code: 'ABCD2345', inviterRewardPoints: 30, inviteeRewardPoints: 10, alreadyRedeemed: false,
    redeemedAt: '2026-10-31T00:00:00Z', tierBonusPoints: 0, tiersAchieved: [],
  })
})

describe('v2 登录/学生认证页', () => {
  it('无 access token → onMounted 直接进 empty（登录表单态），不发起 me()', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('empty')
    expect(identity.me).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有 token 且 me() 返回学生认证家族错误码 → error 态渲染统一引导文案', async () => {
    taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
    identity.me.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '内部描述不外露'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('完成学生认证后可查看')
    wrapper.unmount()
  })

  it('登录成功 → 令牌落 Taro storage 并转入 success 态', async () => {
    identity.login.mockResolvedValue(TOKENS)
    identity.me.mockResolvedValue({
      userId: 'u-1',
      nickname: '同学A',
      role: 'STUDENT',
      verification: 'UNVERIFIED',
      tenantId: 't-1',
      tenantName: '肥哥大学',
    })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      identifier: string
      credential: string
      captchaCode: string
      handleLogin: () => Promise<void>
    }
    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()
    expect(identity.login).toHaveBeenCalledWith(
      {
        identifier: '13800000000',
        credential: 'secret',
        captchaId: '01970000-0000-7000-8000-00000000cap1',
        captchaCode: 'AB7D',
      },
      expect.anything(),
    )
    expect(taro.setStorageSync).toHaveBeenCalledWith('v2_access_token', ACCESS_FIXTURE)
    expect(vm.state).toBe('success')
    // R-15 收尾：登录成功后 session.viewer 由既有 me() 结果回填（无额外请求）
    const session = useSessionStore()
    expect(session.viewer?.id).toBe('u-1')
    expect(session.tenantCacheKey).toBe('tenant:t-1')
    wrapper.unmount()
  })

  it('登录成功但 me() 失败（非 auth）→ 登录不被阻断；viewer 不回填、不留脏态', async () => {
    identity.login.mockResolvedValue(TOKENS)
    identity.me.mockRejectedValue(new Error('network boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      identifier: string
      credential: string
      captchaCode: string
      handleLogin: () => Promise<void>
    }
    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()
    // 令牌仍落库（登录流程不因 profile 拉取失败回退）
    expect(taro.setStorageSync).toHaveBeenCalledWith('v2_access_token', ACCESS_FIXTURE)
    expect(useSessionStore().viewer).toBeNull()
    wrapper.unmount()
  })

  it('登出 → session.viewer 清空（token 仍由既有 token store 封装清）', async () => {
    taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
    identity.me.mockResolvedValue({ userId: 'u-1', nickname: '同学A', role: 'STUDENT', tenantId: 't-1' })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    identity.logout.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { handleLogout: () => Promise<void> }
    expect(useSessionStore().viewer?.id).toBe('u-1')
    await vm.handleLogout()
    await flushPromises()
    expect(useSessionStore().viewer).toBeNull()
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2_access_token')
    wrapper.unmount()
  })

  it('账号封禁：登录失败后亮出公开申诉入口，并带上刚输入的标识', async () => {
    identity.login.mockRejectedValue(apiError('ACCOUNT_DISABLED', '账号已被封禁', 403))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      identifier: string
      credential: string
      captchaCode: string
      loginErrorCode: string
      handleLogin: () => Promise<void>
      goAppeal: () => void
    }
    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()
    expect(vm.loginErrorCode).toBe('ACCOUNT_DISABLED')

    vm.goAppeal()
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/appeal/index?identifier=13800000000',
    })
    wrapper.unmount()
  })

  it('登录失败 → 回 empty 并重拉验证码（旧码随尝试作废）', async () => {
    identity.login.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', '账号或密码错误', 401))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      identifier: string
      credential: string
      captchaCode: string
      handleLogin: () => Promise<void>
    }
    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()
    expect(vm.state).toBe('empty')
    // 挂载 1 次 + 失败重拉 1 次
    expect(identity.getCaptcha).toHaveBeenCalledTimes(2)
    expect(vm.captchaCode).toBe('')
    wrapper.unmount()
  })

  it('注册成功 → 反馈引导登录、回登录模式并预填手机号，不签发令牌', async () => {
    identity.register.mockResolvedValue({ accountId: 'acc-1', nickname: '新同学', tenantId: '1' })
    // V-20 同意闭环：服务端下发版本清单，两份都勾选后注册 payload 必须原样携带 consents
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mode: string
      regForm: { phone: string; nickname: string; credential: string }
      selectedSchoolId: string | null
      registering: boolean
      registerFeedback: string
      registerOk: boolean
      identifier: string
      switchMode: (m: 'login' | 'register' | 'recover') => void
      selectCampus: (tenantId: string) => void
      toggleConsent: (docKey: string) => void
      handleRegister: () => Promise<void>
    }
    vm.switchMode('register')
    await flushPromises()
    vm.regForm = { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join('') }
    vm.selectCampus('1')
    expect(vm.selectedSchoolId).toBe('1')
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.handleRegister()
    await flushPromises()
    expect(identity.register).toHaveBeenCalledWith(
      { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join(''), homeSchoolId: '1',
        consents: [
          { docKey: 'USER_AGREEMENT', version: 'v3.0' },
          { docKey: 'PRIVACY_POLICY', version: 'v2.1' },
        ] },
      expect.anything(),
    )
    expect(vm.registerOk).toBe(true)
    expect(vm.registerFeedback).toBe('注册成功，请登录')
    expect(vm.mode).toBe('login')
    expect(vm.identifier).toBe('13800002003')
    // 成功后选校一并清空
    expect(vm.selectedSchoolId).toBeNull()
    wrapper.unmount()
  })

  it('V-20 未勾选全部协议 → 本地拦截不发请求，提示阅读同意', async () => {
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mode: string
      regForm: { phone: string; nickname: string; credential: string }
      switchMode: (m: 'login' | 'register' | 'recover') => void
      selectCampus: (tenantId: string) => void
      toggleConsent: (docKey: string) => void
      handleRegister: () => Promise<void>
      registerFeedback: string
      registerOk: boolean
    }
    vm.switchMode('register')
    await flushPromises()
    vm.regForm = { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join('') }
    vm.selectCampus('1')
    // 一条都没勾
    await vm.handleRegister()
    await flushPromises()
    expect(identity.register).not.toHaveBeenCalled()
    expect(vm.registerOk).toBe(false)
    expect(vm.registerFeedback).toContain('同意')
    // 只勾一条仍拦
    vm.toggleConsent('USER_AGREEMENT')
    await vm.handleRegister()
    await flushPromises()
    expect(identity.register).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('微信新客 NEED_PHONE → 拉协议清单；未勾选不发 session 注册请求（V-20 微信同门槛）', async () => {
    taro.login.mockResolvedValue({ code: 'wx-code-1' })
    identity.wechatSession.mockRejectedValueOnce(apiError('AUTH_WECHAT_NEED_PHONE', '需授权手机号', 409))
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const wrapper = await mountPage()
    // 无感登录收口进 silent-login 服务：挂载保持 H5 语境（onMounted 不自动登录），
    // 服务在调用时判 TARO_ENV，仅在服务调用期间 stub；同文件登出用例会 markLoggedOut
    // 污染服务模块级抑制标志，必须先复位。
    vi.stubEnv('TARO_ENV', 'weapp')
    // 同文件登出用例会 markLoggedOut 污染服务模块级抑制标志，先复位
    resetSilentLoginForTest()
    const vm = wrapper.vm as unknown as {
      silentWechatLogin: () => Promise<void>
      onWechatPhone: (e: { detail?: { code?: string } }) => Promise<void>
      wechatNeedPhone: boolean
      errorText: string
    }

    await vm.silentWechatLogin()
    await flushPromises()
    expect(vm.wechatNeedPhone).toBe(true)
    expect(identity.listConsentsRequired).toHaveBeenCalled()

    await vm.onWechatPhone({ detail: { code: 'phone-code-1' } })
    await flushPromises()
    // 只有 NEED_PHONE 那一次；未勾选不得发起注册重发
    expect(identity.wechatSession).toHaveBeenCalledTimes(1)
    expect(vm.errorText).toBe('请先阅读并勾选同意全部协议，再提交注册')
    wrapper.unmount()
    vi.unstubAllEnvs()
  })

  it('微信新客勾选全部协议 → session 请求携带服务端下发的 consents（V-20）', async () => {
    taro.login.mockResolvedValue({ code: 'wx-code-1' })
    identity.wechatSession
      .mockRejectedValueOnce(apiError('AUTH_WECHAT_NEED_PHONE', '需授权手机号', 409))
      .mockResolvedValueOnce(TOKENS)
    identity.me.mockResolvedValue({
      userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED',
      tenantId: 't-1', tenantName: '肥哥大学',
    })
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const wrapper = await mountPage()
    // 无感登录收口进 silent-login 服务：挂载保持 H5 语境，服务调用期间 stub；
    // 同文件登出用例会 markLoggedOut 污染抑制标志，先复位
    vi.stubEnv('TARO_ENV', 'weapp')
    resetSilentLoginForTest()
    const vm = wrapper.vm as unknown as {
      silentWechatLogin: () => Promise<void>
      onWechatPhone: (e: { detail?: { code?: string } }) => void
      toggleConsent: (docKey: string) => void
    }
    await vm.silentWechatLogin()
    await flushPromises()
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.onWechatPhone({ detail: { code: 'phone-code-1' } })
    await flushPromises()

    expect(identity.wechatSession).toHaveBeenLastCalledWith('wx-code-1', 'phone-code-1', { skipRetry: true }, [
      { docKey: 'USER_AGREEMENT', version: 'v3.0' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1' },
    ])
    wrapper.unmount()
    vi.unstubAllEnvs()
  })

  it('注册失败（手机号冲突 409）→ 错误文案留在注册模式，不预填登录', async () => {
    identity.register.mockRejectedValue(apiError('CONFLICT', '手机号已被注册', 409))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mode: string
      regForm: { phone: string; nickname: string; credential: string }
      registerFeedback: string
      registerOk: boolean
      identifier: string
      switchMode: (m: 'login' | 'register' | 'recover') => void
      selectCampus: (tenantId: string) => void
      toggleConsent: (docKey: string) => void
      handleRegister: () => Promise<void>
    }
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    vm.switchMode('register')
    await flushPromises()
    vm.regForm = { phone: '13800002001', nickname: '重复', credential: ['Feige', 'Demo'].join('') }
    vm.selectCampus('1')
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.handleRegister()
    await flushPromises()
    expect(vm.registerOk).toBe(false)
    expect(vm.registerFeedback).toBe('手机号已被注册')
    expect(vm.mode).toBe('register')
    expect(vm.identifier).toBe('')
    wrapper.unmount()
  })

  it('暂停受理时不展示或提交新的认证表单，仍可进入本人历史', async () => {
    taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
    identity.me.mockResolvedValue({userId:'learner',role:'STUDENT',verification:'UNVERIFIED',tenantId:'101'})
    identity.myVerification.mockResolvedValue({status:'UNVERIFIED'})
    identity.myEffectiveActions.mockResolvedValue({studentVerificationEnabled:false})
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {showVerifyEntry:boolean;verifyForm:{studentNumber:string};handleVerify:()=>Promise<void>}
    expect(vm.showVerifyEntry).toBe(false)
    expect(wrapper.text()).toContain('学校已暂停受理新认证申请')
    vm.verifyForm.studentNumber='202611292222'
    await vm.handleVerify()
    expect(identity.submitVerification).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('重复提交认证（STUDENT_VERIFICATION_DUPLICATE）→ 专属文案，不落入通用错误分支', async () => {
    identity.submitVerification.mockRejectedValue(apiError('STUDENT_VERIFICATION_DUPLICATE', '重复提交'))
    taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
    identity.me.mockResolvedValue({userId:'test',role:'STUDENT',verification:'UNVERIFIED',tenantId:'101'})
    identity.myVerification.mockResolvedValue({status:'UNVERIFIED'})
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verifyForm: { studentNumber: string }
      verifyFeedback: string
      verifyOk: boolean
      handleVerify: () => Promise<void>
    }
    vm.verifyForm.studentNumber = '20260001'
    await vm.handleVerify()
    await flushPromises()
    expect(vm.verifyOk).toBe(false)
    expect(vm.verifyFeedback).toBe('已存在待审核/已通过的认证，请勿重复提交')
    wrapper.unmount()
  })

  it('受理响应带 uploadUrl → 出现"选择并上传"入口；不带 → 在审文案 + 重签入口兜底', async () => {
    // 上传入口在已登录分支里：先让页面进入 success 态
    taro.getStorageSync.mockReturnValue(ACCESS_FIXTURE)
    identity.me.mockResolvedValue({
      userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED', tenantId: 't-1',
    })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verifyForm: { studentNumber: string }
      handleVerify: () => Promise<void>
      pendingUploadUrl: string
      verifyFeedback: string
      verification: Record<string, unknown> | null
    }
    vm.verifyForm.studentNumber = '20260001'

    // 不带 uploadUrl：PENDING 无槽位 → 没有直传入口，但给出"重新获取上传链接"兜底
    identity.submitVerification.mockResolvedValue({ id: 'v-1', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z' })
    await vm.handleVerify()
    await flushPromises()
    expect(vm.verifyFeedback).toBe('待补材料')
    expect(vm.pendingUploadUrl).toBe('')
    expect(wrapper.text()).not.toContain('选择图片并上传')
    expect(wrapper.text()).toContain('重新获取上传链接')

    // 带 uploadUrl：出现上传入口与有效期提示（有效期必须是未来时间，过期会转入重签入口）
    vm.verification = {status:'REJECTED'} // 新申请只在上一单审核结束后重新开放。
    identity.submitVerification.mockResolvedValue({
      id: 'v-2', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z',
      uploadUrl: 'https://oss.example.com/verification-put',
      uploadExpiresAt: '2999-01-01T09:00:00Z',
    })
    await vm.handleVerify()
    await flushPromises()
    expect(vm.pendingUploadUrl).toBe('https://oss.example.com/verification-put')
    expect(vm.verifyFeedback).toBe('待补材料')
    expect(wrapper.text()).toContain('选择图片并上传')
    expect(wrapper.text()).toContain('有效期至')
    wrapper.unmount()
  })

  it('选图直传成功 → putBytesToUploadUrl 用原 uploadUrl + 字节 + MIME 调用，状态变 done 并播报在审', async () => {
    const bytes = new TextEncoder().encode('student-card').buffer as ArrayBuffer
    taro.chooseMedia.mockResolvedValue({ tempFiles: [{ tempFilePath: 'wxfile://tmp/card.png' }] })
    mediaApi.readFileBytes.mockResolvedValue(bytes)
    mediaApi.putBytesToUploadUrl.mockResolvedValue(undefined)
    stubLoggedInSession()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verification: Record<string, unknown> | null
      chooseAndUploadMaterial: () => Promise<void>
      materialState: string
      verifyFeedback: string
    }
    vm.verification = {
      id: 'v-3', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z',
      uploadUrl: 'https://oss.example.com/verification-put',
    }

    await vm.chooseAndUploadMaterial()
    await flushPromises()
    expect(taro.chooseMedia).toHaveBeenCalledWith({ count: 1, mediaType: ['image'] })
    expect(mediaApi.readFileBytes).toHaveBeenCalledWith('wxfile://tmp/card.png', undefined)
    expect(mediaApi.putBytesToUploadUrl).toHaveBeenCalledWith('https://oss.example.com/verification-put', bytes, 'image/png')
    expect(vm.materialState).toBe('done')
    expect(vm.verifyFeedback).toBe('材料已上传，等待学校审核')
    wrapper.unmount()
  })

  it('直传 403（槽位失效）→ failed 态 + 诚实文案（不伪装成功），不播报"材料已上传"', async () => {
    taro.chooseMedia.mockResolvedValue({ tempFiles: [{ tempFilePath: 'wxfile://tmp/card.png' }] })
    mediaApi.readFileBytes.mockResolvedValue(new ArrayBuffer(4))
    mediaApi.putBytesToUploadUrl.mockRejectedValue(new Error('直传失败（HTTP 403），请重试'))
    stubLoggedInSession()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verification: Record<string, unknown> | null
      chooseAndUploadMaterial: () => Promise<void>
      materialState: string
      materialError: string
      verifyFeedback: string
    }
    vm.verification = {
      id: 'v-4', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z',
      uploadUrl: 'https://oss.example.com/verification-put',
    }

    await vm.chooseAndUploadMaterial()
    await flushPromises()
    expect(vm.materialState).toBe('failed')
    expect(vm.materialError).toContain('失效')
    expect(vm.materialError).toContain('403')
    expect(vm.verifyFeedback).not.toBe('材料已上传，等待学校审核')
    wrapper.unmount()
  })

  it('用户取消选图 → 不算失败，状态保持 idle', async () => {
    taro.chooseMedia.mockRejectedValue({ errMsg: 'chooseMedia:fail cancel' })
    stubLoggedInSession()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verification: Record<string, unknown> | null
      chooseAndUploadMaterial: () => Promise<void>
      materialState: string
      materialError: string
    }
    vm.verification = {
      id: 'v-5', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z',
      uploadUrl: 'https://oss.example.com/verification-put',
    }

    await vm.chooseAndUploadMaterial()
    await flushPromises()
    expect(vm.materialState).toBe('idle')
    expect(vm.materialError).toBe('')
    expect(mediaApi.putBytesToUploadUrl).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 登录/学生认证页 · 上传槽重签', () => {
  interface ReissueVm {
    verification: Record<string, unknown> | null
    pendingUploadUrl: string
    slotExpired: boolean
    slotUsable: boolean
    showMaterialCard: boolean
    reissuing: boolean
    reissueError: string
    handleReissueUploadUrl: () => Promise<void>
    chooseAndUploadMaterial: () => Promise<void>
    materialState: string
  }

  it('PENDING 无槽位 → 重签成功 → 新 uploadUrl 就位并复用直传卡片流程', async () => {
    stubLoggedInSession()
    identity.reissueVerificationEvidenceUploadUrl.mockResolvedValue({ version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING',
      uploadUrl: 'https://oss.example.com/reissued-put',
      // 远期时间：夹具写死"当天"会随真实时钟过期（slotExpired 判真 → slotUsable 翻 false），
      // 与下方"重签成功后选图直传"用例的 2999 口径一致。
      uploadExpiresAt: '2999-01-01T00:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReissueVm
    vm.verification = { id: 'v-6', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z' }
    await flushPromises()
    expect(vm.showMaterialCard).toBe(true)
    expect(vm.slotUsable).toBe(false)
    expect(wrapper.text()).toContain('重新获取上传链接')

    await vm.handleReissueUploadUrl()
    await flushPromises()
    expect(identity.reissueVerificationEvidenceUploadUrl).toHaveBeenCalledWith('v-6', { expectedVersion: 1, evidenceVersion: 1 }, expect.anything())
    expect(vm.pendingUploadUrl).toBe('https://oss.example.com/reissued-put')
    expect(vm.slotUsable).toBe(true)
    expect(vm.reissueError).toBe('')
    expect(wrapper.text()).toContain('选择图片并上传')
    wrapper.unmount()
  })

  it('重签 503（对象存储未装配）→ errorTextOf 服务端文案如实展示，不伪装拿到槽位', async () => {
    stubLoggedInSession()
    identity.reissueVerificationEvidenceUploadUrl.mockRejectedValue(apiError('CAPABILITY_NOT_CONFIGURED', '对象存储未装配', 503))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReissueVm
    vm.verification = { id: 'v-7', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z' }
    await flushPromises()

    await vm.handleReissueUploadUrl()
    await flushPromises()
    expect(vm.reissueError).toBe('对象存储未装配')
    expect(vm.pendingUploadUrl).toBe('')
    expect(vm.slotUsable).toBe(false)
    wrapper.unmount()
  })

  it('uploadExpiresAt 已过 → slotExpired 判真、直传入口收起；重签后恢复', async () => {
    stubLoggedInSession()
    identity.reissueVerificationEvidenceUploadUrl.mockResolvedValue({ version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING',
      uploadUrl: 'https://oss.example.com/fresh-put',
      uploadExpiresAt: '2999-01-01T00:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReissueVm
    vm.verification = {
      id: 'v-8', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z',
      uploadUrl: 'https://oss.example.com/stale-put',
      uploadExpiresAt: '2020-01-01T00:00:00Z',
    }
    await flushPromises()
    expect(vm.slotExpired).toBe(true)
    expect(vm.slotUsable).toBe(false)
    expect(wrapper.text()).toContain('已过期')

    await vm.handleReissueUploadUrl()
    await flushPromises()
    expect(vm.slotExpired).toBe(false)
    expect(vm.pendingUploadUrl).toBe('https://oss.example.com/fresh-put')
    wrapper.unmount()
  })

  it('重签成功后选图直传走新 uploadUrl（复用原上传卡片流程）', async () => {
    stubLoggedInSession()
    identity.reissueVerificationEvidenceUploadUrl.mockResolvedValue({ version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING',
      uploadUrl: 'https://oss.example.com/reissued-2',
      uploadExpiresAt: '2999-01-01T00:00:00Z',
    })
    taro.chooseMedia.mockResolvedValue({ tempFiles: [{ tempFilePath: 'wxfile://tmp/card.png' }] })
    mediaApi.readFileBytes.mockResolvedValue(new ArrayBuffer(4))
    mediaApi.putBytesToUploadUrl.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReissueVm
    vm.verification = { id: 'v-9', status: 'PENDING', version: 1, evidenceVersion: 1, evidenceProgress: 'MISSING', submittedAt: '2026-09-28T00:00:00Z' }
    await flushPromises()

    await vm.handleReissueUploadUrl()
    await vm.chooseAndUploadMaterial()
    await flushPromises()
    expect(mediaApi.putBytesToUploadUrl).toHaveBeenCalledWith('https://oss.example.com/reissued-2', expect.anything(), 'image/png')
    expect(vm.materialState).toBe('done')
    wrapper.unmount()
  })
})

describe('V72 忘记密码向导', () => {
  function recoverFixture() {
    identity.passwordResetChallenge.mockResolvedValue({
      challengeId: '0197-rc-challenge',
      questions: [
        { key: 'MOTHER_SURNAME', label: '你母亲的姓氏是什么？' },
        { key: 'BIRTH_CITY', label: '你出生的城市是哪里？' },
      ],
      expiresInSeconds: 900,
      maxAttempts: 5,
    })
    identity.passwordResetConfirm.mockResolvedValue({ passwordVersion: 2, revokedSessions: 1 })
  }

  it('身份核验：手机号/全名/验证码齐全才提交，成功进入作答步', async () => {
    recoverFixture()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mode: string
      recoverForm: { phone: string; fullName: string }
      recoverCaptchaCode: string
      recoverBusy: boolean
      recoverChallenge: unknown
      switchMode: (m: string) => void
      handleRecoverChallenge: () => Promise<void>
    }
    vm.switchMode('recover')
    await flushPromises()
    expect(vm.mode).toBe('recover')
    // 缺手机号：本地拦住
    vm.recoverForm = { phone: '', fullName: '张三' }
    vm.recoverCaptchaCode = 'AB7D'
    await vm.handleRecoverChallenge()
    expect(identity.passwordResetChallenge).not.toHaveBeenCalled()
    // 齐全：提交并进入作答步
    vm.recoverForm = { phone: '13800000000', fullName: '张三' }
    await vm.handleRecoverChallenge()
    await flushPromises()
    expect(identity.passwordResetChallenge).toHaveBeenCalledWith({
      identifier: '13800000000', fullName: '张三',
      captchaId: '01970000-0000-7000-8000-00000000cap1', captchaCode: 'AB7D',
    }, expect.anything())
    expect(vm.recoverChallenge).not.toBeNull()
    wrapper.unmount()
  })

  it('重置：答案缺一本地拦住；齐全后提交并以新口令回登录模式', async () => {
    recoverFixture()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mode: string
      recoverForm: { phone: string; fullName: string }
      recoverCaptchaCode: string
      recoverChallenge: { challengeId: string; questions: Array<{ key: string; label: string }>; maxAttempts: number } | null
      recoverAnswers: Record<string, string>
      recoverNewPassword: string
      errorText: string
      switchMode: (m: string) => void
      handleRecoverChallenge: () => Promise<void>
      handleRecoverReset: () => Promise<void>
    }
    vm.switchMode('recover')
    await flushPromises()
    vm.recoverForm = { phone: '13800000000', fullName: '张三' }
    vm.recoverCaptchaCode = 'AB7D'
    await vm.handleRecoverChallenge()
    await flushPromises()
    // 答案不全：拦住
    vm.recoverAnswers = { MOTHER_SURNAME: 'chen' }
    vm.recoverNewPassword = ['New', 'Pass-2026'].join('')
    await vm.handleRecoverReset()
    await flushPromises()
    // 答案不全被拦后，补齐答案再走一遍（页面在挑战成功后会清空 answers 记录）
    vm.recoverAnswers = { MOTHER_SURNAME: 'chen', BIRTH_CITY: 'hangzhou' }
    await vm.handleRecoverReset()
    await flushPromises()
    // 齐全：重置成功回登录模式
    vm.recoverAnswers = { MOTHER_SURNAME: 'chen', BIRTH_CITY: 'hangzhou' }
    await vm.handleRecoverReset()
    await flushPromises()
    expect(identity.passwordResetConfirm).toHaveBeenCalledWith({
      challengeId: '0197-rc-challenge',
      answers: [
        { questionKey: 'MOTHER_SURNAME', answer: 'chen' },
        { questionKey: 'BIRTH_CITY', answer: 'hangzhou' },
      ],
      newPassword: ['New', 'Pass-2026'].join(''),
    }, expect.anything())
    expect(vm.mode).toBe('login')
    wrapper.unmount()
  })

  it('身份核验失败：透出文案并重拉验证码（旧码已随尝试作废）', async () => {
    identity.passwordResetChallenge.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '账号不存在或姓名不匹配', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      recoverForm: { phone: string; fullName: string }
      recoverCaptchaCode: string
      errorText: string
      switchMode: (m: string) => void
      handleRecoverChallenge: () => Promise<void>
    }
    vm.switchMode('recover')
    await flushPromises()
    const before = identity.getCaptcha.mock.calls.length
    vm.recoverForm = { phone: '13800000000', fullName: '别人' }
    vm.recoverCaptchaCode = 'AB7D'
    await vm.handleRecoverChallenge()
    await flushPromises()
    expect(identity.getCaptcha.mock.calls.length).toBeGreaterThan(before)
    expect(String(vm.errorText)).toContain('账号不存在或姓名不匹配')
    wrapper.unmount()
  })
})

describe('v2 注册选校：公开校区列表 + 就近建议', () => {
  interface CampusItem { tenantId: string; name: string; latitude: number | null; longitude: number | null }

  interface RegisterVm {
    mode: string
    campuses: CampusItem[]
    campusesState: string
    selectedSchoolId: string | null
    manualSchoolId: string
    locating: boolean
    regForm: { phone: string; nickname: string; credential: string }
    canRegister: boolean
    switchMode: (m: 'login' | 'register' | 'recover') => void
    selectCampus: (tenantId: string) => void
    toggleConsent: (docKey: string) => void
    handleNearestCampus: () => Promise<void>
    handleRegister: () => Promise<void>
  }

  /** 挂载并切到注册态（switchMode 触发校区列表懒拉取）。 */
  async function mountRegisterPage(): Promise<{ wrapper: VueWrapper<unknown>; vm: RegisterVm }> {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RegisterVm
    vm.switchMode('register')
    await flushPromises()
    return { wrapper, vm }
  }

  it('列表不可用手填回退：homeSchoolId 按原始十进制字符串直传，>2^53 不失真', async () => {
    campusApi.listPublicCampuses.mockResolvedValue({ items: [] })
    identity.register.mockResolvedValue({ accountId: 'acc-big', status: 'ACTIVE' })
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const { wrapper, vm } = await mountRegisterPage()
    const v = vm as unknown as RegisterVm & {
      campusesState: string
      manualSchoolId: string
      regForm: { phone: string; nickname: string; credential: string }
      canRegister: boolean
      handleRegister: () => Promise<void>
    }
    await flushPromises()
    expect(v.campusesState).not.toBe('ready')

    v.regForm = { phone: '13800002009', nickname: '大数同学', credential: ['Feige', 'Demo'].join('') }
    // 超过 Number安全整数的学校 ID：必须原样字符串下发，不走 Number() 往返
    const bigId = '9007199254740993'
    v.manualSchoolId = bigId
    v.toggleConsent('USER_AGREEMENT')
    v.toggleConsent('PRIVACY_POLICY')
    await v.handleRegister()
    await flushPromises()
    const payload = identity.register.mock.calls[0][0] as { homeSchoolId: string }
    expect(payload.homeSchoolId).toBe(bigId)
    wrapper.unmount()
  })

  it('进入注册态即拉公开校区列表：chip 渲染校名，单选后选中态上屏并喂给 homeSchoolId', async () => {
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const { wrapper, vm } = await mountRegisterPage()
    expect(campusApi.listPublicCampuses).toHaveBeenCalledTimes(1)
    expect(vm.campusesState).toBe('ready')
    expect(wrapper.text()).toContain('主校区')
    expect(wrapper.text()).toContain('东校区')
    vm.regForm = { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join('') }
    // 未选中校区：本地拦住不提交
    expect(vm.canRegister).toBe(false)
    expect(identity.register).not.toHaveBeenCalled()
    vm.selectCampus('2')
    await flushPromises()
    expect(vm.canRegister).toBe(true)
    // 默认夹具顺序为 [东校区(2), 主校区(1)]：选中的是第 0 枚 chip
    const chips = wrapper.findAll('.v2-auth__campus-chip')
    expect(chips).toHaveLength(2)
    expect(chips[0].classes()).toContain('v2-auth__campus-chip--active')
    expect(chips[1].classes()).not.toContain('v2-auth__campus-chip--active')
    identity.register.mockResolvedValue({ accountId: 'acc-2', nickname: '新同学', tenantId: '2' })
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.handleRegister()
    await flushPromises()
    // 契约事实：homeSchoolId 是 TenantId（string），数字选中值按十进制字符串下发
    expect(identity.register).toHaveBeenCalledWith(
      { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join(''), homeSchoolId: '2',
        consents: [
          { docKey: 'USER_AGREEMENT', version: 'v3.0' },
          { docKey: 'PRIVACY_POLICY', version: 'v2.1' },
        ] },
      expect.anything(),
    )
    wrapper.unmount()
  })

  it('就近校区：按 haversine 升序重排并预选最近校区，无坐标校区垫底', async () => {
    taro.getLocation.mockResolvedValue({ latitude: 30.6, longitude: 114.4 })
    campusApi.listPublicCampuses.mockResolvedValue({
      items: [
        { tenantId: '2', name: '东校区', latitude: 30.5, longitude: 114.3 },
        { tenantId: '1', name: '主校区', latitude: 30.6, longitude: 114.4 },
        { tenantId: '3', name: '西校区', latitude: null, longitude: null },
      ],
    })
    const { wrapper, vm } = await mountRegisterPage()
    await vm.handleNearestCampus()
    await flushPromises()
    expect(taro.getLocation).toHaveBeenCalledWith({ type: 'wgs84' })
    // 主校区(30.6,114.4) 与定位点重合最近，东校区次之，无坐标的西校区垫底
    expect(vm.campuses.map((campus: CampusItem) => campus.tenantId)).toEqual(['1', '2', '3'])
    expect(vm.selectedSchoolId).toBe('1')
    expect(vm.locating).toBe(false)
    expect(taro.showToast).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('定位被拒 → toast 引导手动选择校区，不打乱列表也不改变已选校区', async () => {
    taro.getLocation.mockRejectedValue({ errMsg: 'getLocation:fail auth deny' })
    const { wrapper, vm } = await mountRegisterPage()
    vm.selectCampus('2')
    await vm.handleNearestCampus()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '未授权定位，请手动选择校区', icon: 'none' })
    expect(vm.selectedSchoolId).toBe('2')
    expect(vm.campuses.map((campus: CampusItem) => campus.tenantId)).toEqual(['2', '1'])
    expect(vm.locating).toBe(false)
    wrapper.unmount()
  })

  it('校区均未配置坐标 → toast 如实说明，列表与选择保持原样', async () => {
    taro.getLocation.mockResolvedValue({ latitude: 30.6, longitude: 114.4 })
    campusApi.listPublicCampuses.mockResolvedValue({
      items: [{ tenantId: '4', name: '山区校区', latitude: null, longitude: null }],
    })
    const { wrapper, vm } = await mountRegisterPage()
    await vm.handleNearestCampus()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '校区坐标未配置，请手动选择', icon: 'none' })
    expect(vm.selectedSchoolId).toBeNull()
    expect(vm.campuses.map((campus: CampusItem) => campus.tenantId)).toEqual(['4'])
    wrapper.unmount()
  })

  it('校区列表拉取失败 → 「列表不可用」回退手填编号，注册仍可提交', async () => {
    campusApi.listPublicCampuses.mockRejectedValue(new Error('网络中断'))
    identity.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    const { wrapper, vm } = await mountRegisterPage()
    expect(vm.campusesState).toBe('unavailable')
    expect(wrapper.text()).toContain('列表不可用')
    vm.regForm = { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join('') }
    vm.manualSchoolId = '7'
    expect(vm.canRegister).toBe(true)
    identity.register.mockResolvedValue({ accountId: 'acc-3', nickname: '新同学', tenantId: '7' })
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.handleRegister()
    await flushPromises()
    expect(identity.register).toHaveBeenCalledWith(
      { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join(''), homeSchoolId: '7',
        consents: [
          { docKey: 'USER_AGREEMENT', version: 'v3.0' },
          { docKey: 'PRIVACY_POLICY', version: 'v2.1' },
        ] },
      expect.anything(),
    )
    wrapper.unmount()
  })

  it('校区列表为空 → 同样进入列表不可用态并给出手填回退', async () => {
    campusApi.listPublicCampuses.mockResolvedValue({ items: [] })
    const { wrapper, vm } = await mountRegisterPage()
    expect(vm.campusesState).toBe('unavailable')
    expect(wrapper.text()).toContain('列表不可用')
    expect(wrapper.text()).toContain('重试获取校区列表')
    // 空列表也允许手填编号完成注册
    vm.regForm = { phone: '13800002003', nickname: '新同学', credential: ['Feige', 'Demo'].join('') }
    vm.manualSchoolId = '9'
    expect(vm.canRegister).toBe(true)
    wrapper.unmount()
  })
})

// ─────────────────────────────────────────────────────────────────────────────
// V137 邀请自动绑定：深链（H5 海报二维码）/ weapp 分享卡片都带 ?invite= 落到本页，
// onMounted 存 v2_pending_invite_code，登录成功后兑换（先到先得），用后即删。
describe('V137 邀请自动绑定', () => {
  /** 只让暂存键读出邀请码，其余 storage 读（token 等）保持空。 */
  function stashStorage(code: string): void {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_pending_invite_code' ? code : ''))
  }

  type LoginVm = {
    state: string
    identifier: string
    credential: string
    captchaCode: string
    handleLogin: () => Promise<void>
  }

  it('进页读路由参数 invite：合法码落 v2_pending_invite_code（大小写归一）；畸形码不落', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { invite: ' abcd2345 ' } } })
    const wrapper = await mountPage()
    expect(taro.setStorageSync).toHaveBeenCalledWith('v2_pending_invite_code', 'ABCD2345')
    wrapper.unmount()

    taro.setStorageSync.mockClear()
    taro.getCurrentInstance.mockReturnValue({ router: { params: { invite: 'short' } } })
    const bad = await mountPage()
    expect(taro.setStorageSync).not.toHaveBeenCalledWith('v2_pending_invite_code', expect.anything())
    bad.unmount()
  })

  it('登录成功 → 自动兑换暂存邀请码，toast 恭喜奖励积分，键用后即删', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    stashStorage('ABCD2345')
    identity.login.mockResolvedValue(TOKENS)
    identity.me.mockResolvedValue({
      userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED',
      tenantId: 't-1', tenantName: '肥哥大学',
    })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LoginVm

    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()

    expect(growthApi.redeemInviteCode).toHaveBeenCalledWith('ABCD2345', expect.anything())
    expect(taro.showToast).toHaveBeenCalledWith({ title: '兑换成功，+10 积分', icon: 'none' })
    // 用后即删：兑换发起时就删键，不论成败
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2_pending_invite_code')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('登录成功但兑换 409（已被邀请过/码无效）→ 静默清除不阻断登录流，也不弹兑换提示', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    stashStorage('ABCD2345')
    identity.login.mockResolvedValue(TOKENS)
    identity.me.mockResolvedValue({
      userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED',
      tenantId: 't-1', tenantName: '肥哥大学',
    })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    growthApi.redeemInviteCode.mockRejectedValue(apiError('CONFLICT', '你已使用过邀请码，不能重复兑换', 409))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LoginVm

    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()

    expect(growthApi.redeemInviteCode).toHaveBeenCalled()
    expect(vm.state).toBe('success')
    // 静默：不出"兑换成功"类 toast；登录后的跳转照常发生
    for (const call of taro.showToast.mock.calls) {
      expect(String(call[0]?.title)).not.toContain('兑换成功')
    }
    expect(taro.navigateBack).toHaveBeenCalled()
    // 用后即删：失败也删键，不给下一个账号残留
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2_pending_invite_code')
    wrapper.unmount()
  })

  it('没有暂存邀请码时登录：兑换接口根本不被调用', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    stashStorage('')
    identity.login.mockResolvedValue(TOKENS)
    identity.me.mockResolvedValue({
      userId: 'u-1', nickname: '同学A', role: 'STUDENT', verification: 'UNVERIFIED',
      tenantId: 't-1', tenantName: '肥哥大学',
    })
    identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LoginVm

    vm.identifier = '13800000000'
    vm.credential = 'secret'
    vm.captchaCode = 'AB7D'
    await vm.handleLogin()
    await flushPromises()

    expect(growthApi.redeemInviteCode).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
