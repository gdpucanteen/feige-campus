/**
 * V2 登录/认证页用例：五态流转 + 认证错误分支 + 学生认证家族错误码文案。
 */
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, identity } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  identity: {
    IDENTITY_PATHS: { me: '/api/v2/auth/me' },
    login: vi.fn(),
    logout: vi.fn(),
    me: vi.fn(),
    myVerification: vi.fn(),
    submitVerification: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identity)

const TOKENS = {
  accessToken: 'access-1',
  refreshToken: 'refresh-1',
  tokenType: 'Bearer',
  expiresInSeconds: 900,
  tenantId: 't-1',
}

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 403,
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

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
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
    taro.getStorageSync.mockReturnValue('access-1')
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
    identity.myVerification.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '未认证'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      identifier: string
      credential: string
      handleLogin: () => Promise<void>
    }
    vm.identifier = '13800000000'
    vm.credential = 'secret'
    await vm.handleLogin()
    await flushPromises()
    expect(identity.login).toHaveBeenCalledWith(
      { identifier: '13800000000', credential: 'secret', trustDevice: false },
      expect.anything(),
    )
    expect(taro.setStorageSync).toHaveBeenCalledWith('v2_access_token', 'access-1')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('重复提交认证（STUDENT_VERIFICATION_DUPLICATE）→ 专属文案，不落入通用错误分支', async () => {
    identity.submitVerification.mockRejectedValue(apiError('STUDENT_VERIFICATION_DUPLICATE', '重复提交'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      verifyForm: { schoolCode: string; studentNumber: string; proofMediaId: string }
      verifyFeedback: string
      verifyOk: boolean
      handleVerify: () => Promise<void>
    }
    vm.verifyForm.schoolCode = 'FG'
    vm.verifyForm.studentNumber = '20260001'
    vm.verifyForm.proofMediaId = 'm-0001'
    await vm.handleVerify()
    await flushPromises()
    expect(vm.verifyOk).toBe(false)
    expect(vm.verifyFeedback).toBe('已存在待审核/已通过的认证，请勿重复提交')
    wrapper.unmount()
  })
})
