/**
 * 认证页微信无感登陆分支用例（V56）：NEED_PHONE → 亮出手机号授权按钮；
 * 授权回调携 phoneCode + fresh jsCode 重发 session 并落令牌；失败静默回落账密表单。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, identity, client, V2ApiErrorStub } = vi.hoisted(() => {
  class V2ApiError extends Error {
    code: string
    httpStatus: number
    constructor(init: { code: string; httpStatus: number; message: string }) {
      super(init.message)
      this.code = init.code
      this.httpStatus = init.httpStatus
    }
  }
  return {
    taro: {
      getCurrentInstance: vi.fn(() => ({ router: { params: {} } })),
      getStorageSync: vi.fn(() => ''),
      setStorageSync: vi.fn(),
      removeStorageSync: vi.fn(),
      showToast: vi.fn(),
      showModal: vi.fn(),
      navigateTo: vi.fn(),
      login: vi.fn(),
      // M17：登录成功后回来源页（栈深 >1 走 navigateBack，否则 switchTab 回首页）
      getCurrentPages: vi.fn(() => [{}, {}]),
      navigateBack: vi.fn(() => Promise.resolve()),
      switchTab: vi.fn(() => Promise.resolve()),
    },
    identity: {
      login: vi.fn(),
      wechatSession: vi.fn(),
      logout: vi.fn(),
      me: vi.fn(),
      register: vi.fn(),
      submitVerification: vi.fn(),
      reissueVerificationEvidenceUploadUrl: vi.fn(),
      myVerification: vi.fn(),
      myEffectiveActions: vi.fn().mockResolvedValue({studentVerificationEnabled:true}),
      listConsentsRequired: vi.fn(),
      IDENTITY_PATHS: { wechatSession: '/api/v2/auth/wechat/session' },
    },
    client: {
      V2ApiError,
      apiClient: { clearCache: vi.fn() },
      // R-15 第三刀：auth 页登录成功/登出会同步 session store（只读既有 token 封装）
      currentAccessToken: vi.fn(() => ''),
      onTokensLifecycle: vi.fn(() => () => undefined),
      createTaroTokenStore: vi.fn(() => ({
        getAccessToken: vi.fn(() => ''),
        saveTokens: vi.fn(),
        clear: vi.fn(),
      })),
    },
    V2ApiErrorStub: V2ApiError,
  }
})

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/client', () => client)

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

type AuthVm = {
  state: string
  wechatNeedPhone: boolean
  errorText: string
  silentWechatLogin: () => Promise<void>
  onWechatPhone: (event: { detail?: { code?: string } }) => Promise<void>
  toggleConsent: (docKey: string) => void
}

const CONSENT_DOCS = [
  { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
  { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
]

describe('认证页 · 微信无感登陆分支（V56）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taro.getStorageSync.mockReturnValue('')
    identity.listConsentsRequired.mockResolvedValue(CONSENT_DOCS)
  })

  it('NEED_PHONE：wechatNeedPhone 置位（亮手机号授权按钮），表单仍可用', async () => {
    identity.wechatSession.mockRejectedValue(new V2ApiErrorStub({
      code: 'AUTH_WECHAT_NEED_PHONE', httpStatus: 409,
      message: '微信新客需授权手机号完成注册',
    }))
    taro.login.mockResolvedValue({ code: 'wx-code-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AuthVm
    // 无感登录收口进 silent-login 服务：服务在调用时判 TARO_ENV，需按例 stub
    vi.stubEnv('TARO_ENV', 'weapp')
    await vm.silentWechatLogin()
    expect(identity.wechatSession).toHaveBeenCalledTimes(1)
    expect(vm.wechatNeedPhone).toBe(true)
    expect(vm.state).not.toBe('error')
    vi.unstubAllEnvs()
    wrapper.unmount()
  })

  it('手机号授权回调：fresh jsCode + phoneCode 重发，令牌落库进会话（携同意清单）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AuthVm
    identity.me.mockResolvedValue({ userId: 'u-9', displayName: '小澈' })
    identity.wechatSession
      .mockRejectedValueOnce(new V2ApiErrorStub({
        code: 'AUTH_WECHAT_NEED_PHONE', httpStatus: 409,
        message: '微信新客需授权手机号完成注册',
      }))
      .mockResolvedValue({
        accessToken: 'at', refreshToken: 'rt', tokenType: 'Bearer', expiresInSeconds: 900,
        tenantId: '1', tenantVersion: 1, session: { sessionId: 's-1', status: 'ACTIVE' }, state: 'REGISTER',
      })
    taro.login.mockResolvedValue({ code: 'wx-code-2' })
    // 新客分支：NEED_PHONE 拉起同意清单，勾选全部后授权手机号
    vi.stubEnv('TARO_ENV', 'weapp')
    await vm.silentWechatLogin()
    await flushPromises()
    vm.toggleConsent('USER_AGREEMENT')
    vm.toggleConsent('PRIVACY_POLICY')
    await vm.onWechatPhone({ detail: { code: 'phone-code-9' } })
    await flushPromises()
    expect(identity.wechatSession).toHaveBeenLastCalledWith('wx-code-2', 'phone-code-9', { skipRetry: true }, [
      { docKey: 'USER_AGREEMENT', version: 'v3.0' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1' },
    ])
    expect(vm.state).toBe('success')
    vi.unstubAllEnvs()
  })

  it('渠道未配置 503 等失败：静默回落账密表单，不阻塞登录', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AuthVm
    identity.wechatSession.mockRejectedValue(new V2ApiErrorStub({
      code: 'CAPABILITY_NOT_CONFIGURED', httpStatus: 503,
      message: '微信登陆渠道未配置',
    }))
    taro.login.mockResolvedValue({ code: 'wx-code-3' })
    vi.stubEnv('TARO_ENV', 'weapp')
    await vm.silentWechatLogin()
    expect(vm.wechatNeedPhone).toBe(false)
    expect(vm.state).not.toBe('error')
    vi.unstubAllEnvs()
    wrapper.unmount()
  })
})
