/**
 * 登录入口按端分叉的闸面用例：weapp 只有微信（静默登录 + 手机号授权），H5 才有账号+口令+图形验证码。
 *
 * 为什么单独成文件并且要断 DOM：
 * - `feigeWeappRuntime` 在模块作用域读 `process.env.TARO_ENV`，是**导入期**定值；同一文件里
 *   要跑两端就必须 `resetModules()` 后重新 import，否则第二例拿到的是上一例的分支。
 * - 只断 `wrapper.vm` 的状态会给"模板没跟着条件走"打掩护（本仓为此红过一次：视图模型有值、
 *   DOM 恒"加载中"），所以这里数的是真实渲染出来的 input 与按钮。
 * - 两端断言成对写：weapp 断"没有账密入口"，H5 必须断"入口仍在"——单边否定句证不了闸装对了。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, identity, client, mediaApi, campusApi, V2ApiErrorStub } = vi.hoisted(() => {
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
    },
    identity: {
      IDENTITY_PATHS: { wechatSession: '/api/v2/auth/wechat/session' },
      login: vi.fn(),
      wechatSession: vi.fn(),
      getCaptcha: vi.fn(),
      logout: vi.fn(),
      me: vi.fn(),
      register: vi.fn(),
      submitVerification: vi.fn(),
      reissueVerificationEvidenceUploadUrl: vi.fn(),
      myVerification: vi.fn(),
      myEffectiveActions: vi.fn().mockResolvedValue({studentVerificationEnabled:true}),
    },
    client: {
      V2ApiError,
      apiClient: { clearCache: vi.fn() },
      // R-15 收尾：auth 页 onMounted 登录态只读自 session store（底层读既有 token 封装）
      currentAccessToken: vi.fn(() => ''),
      onTokensLifecycle: vi.fn(() => () => undefined),
      createTaroTokenStore: vi.fn(() => ({
        getAccessToken: vi.fn(() => ''),
        saveTokens: vi.fn(),
        clear: vi.fn(),
      })),
    },
    mediaApi: { readFileBytes: vi.fn(), putBytesToUploadUrl: vi.fn(), guessMimeType: vi.fn() },
    campusApi: { listPublicCampuses: vi.fn() },
    V2ApiErrorStub: V2ApiError,
  }
})

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/client', () => client)
vi.mock('../../services/api/media', () => mediaApi)
vi.mock('../../services/api/campus', () => campusApi)

async function mountAs(target: 'weapp' | 'h5'): Promise<VueWrapper<unknown>> {
  vi.resetModules()
  vi.stubEnv('TARO_ENV', target)
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('登录入口按端分叉（weapp 只微信 / H5 才账密）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taro.getStorageSync.mockReturnValue('')
    taro.login.mockResolvedValue({ code: 'wx-code' })
  })

  afterEach(() => {
    vi.unstubAllEnvs()
  })

  it('weapp：一个账号/口令/验证码输入框都不渲染，微信按钮就是唯一入口', async () => {
    identity.wechatSession.mockRejectedValue(new V2ApiErrorStub({
      code: 'AUTH_WECHAT_NEED_PHONE', httpStatus: 409, message: '微信新客需授权手机号完成注册',
    }))
    const wrapper = await mountAs('weapp')

    expect(wrapper.findAll('input')).toHaveLength(0)
    expect(wrapper.find('.v2-auth__captcha').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('登录口令')
    expect(wrapper.text()).not.toContain('忘记密码')
    expect(wrapper.findAll('.v2-auth__mode-tab')).toHaveLength(0)

    const button = wrapper.find('.v2-auth__wechat-btn')
    // 新客必须点得动授权按钮：weapp 上没有第二条路
    expect(button.exists()).toBe(true)
    expect(button.attributes('open-type')).toBe('getPhoneNumber')
    expect(button.text()).toContain('手机号')
    wrapper.unmount()
  })

  it('weapp：渠道未配置 503 不再被静默吞掉，且面板留在可重试态', async () => {
    identity.wechatSession.mockRejectedValue(new V2ApiErrorStub({
      code: 'CAPABILITY_NOT_CONFIGURED', httpStatus: 503, message: '微信登陆渠道未配置（appid/secret 缺失）',
    }))
    const wrapper = await mountAs('weapp')
    const vm = wrapper.vm as unknown as { state: string }

    // 不能落进 error 面板：那一面的 retry 只提供 loadSession，没有令牌时是死路
    expect(vm.state).toBe('empty')
    const error = wrapper.find('.v2-auth__error')
    expect(error.exists()).toBe(true)
    expect(error.text().trim().length).toBeGreaterThan(0)
    expect(wrapper.find('.v2-auth__wechat-btn').exists()).toBe(true)
    wrapper.unmount()
  })

  it('H5 对照：账号 + 口令 + 图形验证码仍在，且不出现微信按钮', async () => {
    identity.getCaptcha.mockResolvedValue({ captchaId: 'c-1', imagePngDataUrl: 'data:,', expiresInSeconds: 120 })
    const wrapper = await mountAs('h5')

    expect(identity.getCaptcha).toHaveBeenCalledTimes(1)
    const inputs = wrapper.findAll('input')
    expect(inputs).toHaveLength(3)
    expect(inputs.map((node) => node.attributes('placeholder'))).toEqual(
      expect.arrayContaining(['手机号 / 账号', '登录口令', '图中 4 位字符']))
    expect(wrapper.find('.v2-auth__wechat-btn').exists()).toBe(false)
    expect(wrapper.findAll('.v2-auth__mode-tab')).toHaveLength(2)
    wrapper.unmount()
  })
})
